# Architecture

What a contributor needs while reading the code: the module boundaries, the safety
invariants, the engine's phases, and how the Android layer wraps them.

## Modules and the one rule between them

```
app ──▶ platform-android ──▶ core-engine ──▶ algorithms
         (Android)            (pure JVM)      (pure JVM)
```

`core-engine` and `algorithms` never import `android.*`. `NoAndroidImportsTest` scans both
source trees and fails the build if they do. The engine reaches storage only through
`FileSystemPort`, a deliberately small interface: create, open, pwrite, pread, fsync, fadvise,
fallocate, truncate, delete, rmdir, list, realpath, statvfs. There is no rename and no way to
open arbitrary files for reading. `platform-android` implements it over `android.system.Os`
so every failure keeps its errno; the tests implement it as an in-memory block device.

## Safety invariants

1. **Single write root.** A job receives one base directory (the app's private files dir on the
   target volume) and creates `.ashes-ws-<jobId>/` inside it. Every path it touches is derived
   from that root.
2. **No enumeration outside the root.** The engine lists exactly two directories: the workspace
   and its `names/` subdirectory. Recovery lists the base directory only to find `.ashes-ws-*`.
3. **Three-factor ownership before delete.** `WorkspaceGuard.assertOwned` requires the canonical
   parent to be the workspace (or `names/`), the name to match ours, and for fill and crumb
   files a valid `FillHeader` with this job's id. A header-less fill file shorter than 64 bytes
   is accepted as an empty stub (the device was full before the header could be written).
4. **One deletion path.** `WorkspaceSweeper` is the only code that deletes, and it deletes only
   through the guard. The engine's Release phase and `WorkspaceRecovery` both call it.
5. **Crash safety.** The journal is preallocated before the fill, so recording progress never
   needs an allocation on a full disk. Recovery runs at every launch, after boot and after an
   app update, and needs only the directory listing and the headers.

## Engine phases

| Phase | What happens | Stops when |
|---|---|---|
| Prepare | mkdir workspace, `.nomedia`, preallocate `journal.bin`, write header | |
| Fill (pass 1) | `fill-NNNNNN.shred` files of ~1 GiB with the pass-1 pattern; fsync + `fadvise(DONTNEED)` per file | `ENOSPC`, or the developer cap |
| Crumbs | files of 1 MiB, 64 KiB, 4 KiB, 512 B, 64 B until each size fails | header no longer fits |
| Settle | if a whole block became free while the device sat full (Android trims caches under storage pressure), fill and crumb again; then record `f_bfree - f_bavail`, the reserve no app can reach | 3 rounds, or nothing freed |
| Name scrub | up to 50 000 zero-length files with 200-char random names in `names/`, then deleted. On a volume too full to create an entry (F2FS needs a free block per inode), one fill file is deleted first and the room is filled again afterwards | count, or `ENOSPC` on entries |
| Overwrite (passes 2..n) | rewrite every owned file in place, header included; then top up newly freed space | |
| Verify | drop cache, read back, compare with the regenerated stream (full or 2 % sampled) | |
| Release | sweep the workspace through the guard, fsync, rmdir | always runs, also on cancel and failure |

Random passes: `key_p = HKDF-SHA256(masterSeed, salt = jobId, info = "ashes/v1/pass/p")`,
stream = AES-256-CTR over zeros with counter block `nonce(kind, fileIndex) || blockIndex`.
The master seed is 32 bytes from `SecureRandom`, zeroed at release.

## File shredder

`FileShredder` in `core-engine` acts only on `ShredTarget`s it is handed: open read-write,
overwrite every pass with the same keyed streams (file kind `SHRED`, one nonce per file),
verify the final pass (rewriting and re-verifying it once on a mismatch), truncate to zero,
rename twice if the target keeps access across a rename, delete. It has no way to list or open
anything else. `platform-android` implements the target over `DocumentsContract`
(`DocumentShredTarget`). Documents are not renamed: on Android 17 the Downloads and
device-storage providers give a renamed document a new URI without extending the app's grant
to it, so the following delete fails with "Permission Denial" and leaves an emptied file under
a random name (found on a Pixel 9). The delete matters more than the name; on F2FS a rename
does not reliably erase the old name from the directory block anyway. Files come from
`ACTION_OPEN_DOCUMENT` with persistable grants, taken when picked, released as soon as a file
leaves the selection or the job ends, and swept at every launch. The overwrite and the delete
decide success; truncate is best effort and reported.

## Testing

`InMemoryFileSystem` is a block device: files own blocks, deletion frees blocks but leaves
their bytes, new blocks are zero-filled, allocation order is shuffled. Tests stain the free
blocks with a marker, run a wipe, and assert that no formerly free block still carries it, that
every user file is byte-for-byte unchanged, and that free space is exactly restored.
`freeze()` makes every further operation throw, which is how process death at a checkpoint is
modelled; recovery then has to bring the disk back to baseline.

## Android layer

- `WipeService` is a `dataSync` foreground service with a partial wake lock. Android 15 caps
  that type at about six hours per day; `onTimeout` cancels cleanly so the space is released,
  and the pre-flight screen recommends keeping the screen on for long runs. Resumable jobs are
  Phase 2 work.
- `WipeController` is the single source of truth for job state; it also pauses the engine when
  `PowerManager` reports severe thermal throttling and resumes when the device cools.
- Internal storage is reached through `Context.filesDir` (a direct kernel path on `/data`)
  rather than the FUSE view under `/storage/emulated/0`; same free-space pool, faster,
  errno-accurate. Removable and adopted volumes come from `getExternalFilesDirs`.
- `android.system.Os` exposes no `posix_fadvise`, `O_DIRECT` or `O_DIRECTORY`, so
  `platform-android/src/main/cpp/ashes_io.c` provides exactly one JNI function,
  `posix_fadvise(fd, 0, 0, POSIX_FADV_DONTNEED)`, reached from Kotlin via `NativeIo` with a
  short-lived `ParcelFileDescriptor.dup` (the only public route from a `FileDescriptor` to its
  number). `BlockFile.dropCache` calls it after every fsync and before every verification read,
  so read-back comes from the medium. It is best effort: if the library fails to load the call
  is a no-op, and for documents reached through FUSE the lower filesystem may keep its own copy.
  The library is built with `-g0`, stripped, hardened (`relro`, `now`, `noexecstack`,
  stack protector, fortify) and 16 KB page aligned.
- Thermal throttling is watched through `PowerManager.addThermalStatusListener`, not through
  engine progress: a paused engine emits no progress, so only an external signal can resume it.
- Privacy of the trail: no file names in notifications (which also carry a redacted public
  version) or logs, no Recents snapshot (`setRecentsScreenshotEnabled(false)`, plus
  `FLAG_SECURE` in release builds), persisted document grants released as soon as they are no
  longer needed and swept at every launch, backups and device transfer excluded.
- Boot and update recovery need no scheduler: the broadcast starts the process, whose
  `Application.onCreate` runs the sweep; `BootCleanupReceiver` only holds the process with
  `goAsync` until the sweep finishes or a few seconds pass.
- Debug builds export `WipeService` behind `android.permission.DUMP` (`src/debug/AndroidManifest.xml`)
  so `adb shell am start-foreground-service` can drive a test wipe; release builds keep it
  unexported.
