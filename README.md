<div align="center">

<img src=".github/assets/icon.png" width="128" alt="Ashes icon">

# Ashes

**Deleted stays deleted.**

A free-space shredder and file shredder for Android, built so that it *cannot* touch a file you did not choose.

[![CI](https://github.com/norypt-website/Ashes/actions/workflows/ci.yml/badge.svg)](https://github.com/norypt-website/Ashes/actions/workflows/ci.yml)
![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white)
![Kotlin](https://img.shields.io/badge/Kotlin-2.5-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4)
![Network permission: none](https://img.shields.io/badge/network%20permission-none-2D9E5F)
[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-0B132B)](LICENSE)

Made by [Norypt](https://norypt.com) · privacy phones, encrypted laptops and secure devices

</div>

---

## ✨ What Ashes does

When you delete a photo, a document or a message attachment, Android only forgets where it was. The bytes stay on the flash until something else happens to land on top of them, and recovery tools know exactly where to look. Ashes lands on top of them, on purpose.

- 🧹 **Wipe free space.** Ashes fills the free space of a volume with pattern files until the device reports it is full, claims whatever Android frees while the device sits full (it trims other apps' caches under storage pressure), rewrites those files in place for every further pass, verifies the last pass by reading it back, and deletes them. Every block an app can reach that used to hold deleted data now holds the pattern.
- 📄 **Shred specific files.** Pick files in the system file picker. Each one is overwritten in place for every pass, verified, emptied and deleted. (It is not renamed first: Android withdraws an app's access to a document the moment it is renamed, so a renamed file could no longer be deleted.)
- 🧪 **Twelve sanitisation standards, as data.** NIST SP 800-88 Clear, HMG Infosec Standard 5, DoD 5220.22-M, Bruce Schneier's 7-pass, BSI VSITR, RCMP TSSIT OPS-II, AFSSI-5020, GOST R 50739-95 and Peter Gutmann's 35-pass, with four quick picks: 1, 3, 7 and 35 passes.
- ✅ **Verified overwrites.** Random passes come from a keyed AES-CTR stream with a key per pass and a nonce per file, so the final pass is regenerated and compared byte for byte without storing a single byte of it. The page cache is dropped first, so the read-back comes from the flash, not from RAM; a shredded file that fails verification gets its final pass rewritten and checked again before anything is reported.
- 🛡️ **Structurally unable to delete your files.** One deletion path in the whole engine, guarded three ways. Details below.
- 🌡️ **Knows the phone.** Battery and temperature checks before it starts, pauses on severe thermal throttling, keeps the CPU awake through a foreground service, and gives the space back on cancel, crash, reboot or update.
- 🔌 **No network permission.** The manifest declares none and explicitly strips any a library might add, and CI fails if one appears, so the operating system itself guarantees that nothing leaves the device.
- 🕶️ **Leaves no trail of what you shredded.** No file names in notifications or logs, no Recents snapshot of the app's screens, no lingering document grants (the system records those with the file's path), no backups.
- 🌗 **Norypt design, light and dark.** The norypt.com palette by day, the Norypt app palette by night.

## 🖼️ Screens

<div align="center">
<table>
<tr>
<td><img src=".github/assets/screens/home.png" width="230" alt="Home"></td>
<td><img src=".github/assets/screens/method.png" width="230" alt="Choose a method"></td>
<td><img src=".github/assets/screens/preflight.png" width="230" alt="Pre-flight checks"></td>
</tr>
<tr>
<td align="center">Home</td><td align="center">Choose a method</td><td align="center">Before we start</td>
</tr>
<tr>
<td><img src=".github/assets/screens/running.png" width="230" alt="Wipe running"></td>
<td><img src=".github/assets/screens/result.png" width="230" alt="Wipe result"></td>
<td><img src=".github/assets/screens/shred-confirm.png" width="230" alt="Shred confirmation"></td>
</tr>
<tr>
<td align="center">Running</td><td align="center">Result</td><td align="center">Shred confirmation</td>
</tr>
<tr>
<td><img src=".github/assets/screens/shred-result.png" width="230" alt="Shred result"></td>
<td><img src=".github/assets/screens/preflight-dark.png" width="230" alt="Dark theme"></td>
<td><img src=".github/assets/screens/result-dark.png" width="230" alt="Dark theme result"></td>
</tr>
<tr>
<td align="center">Shred result</td><td align="center">Dark theme</td><td align="center">Dark theme result</td>
</tr>
</table>
</div>

## 🛡️ Why it cannot delete your files

Most "secure delete" tools ask you to trust them. Ashes is built so that trust is not required.

1. **Single write root.** The free-space engine receives one directory that it created itself, inside the app's private storage on the target volume. Every path it touches is derived from that root.
2. **No enumeration outside the root.** The engine has no code that lists, opens or deletes anything anywhere else. Its storage interface is deliberately tiny, and a build-time test fails if any Android API leaks into it.
3. **Three-factor ownership before every delete.** A file is deleted only if its canonical parent is the workspace (symlinks resolve to their targets and fail), its name is one of ours, and its 64-byte header carries this job's id.
4. **One deletion path.** The same sweeper serves the normal release, cancellation, failure and crash recovery. There is nothing else in the product that deletes.
5. **Tested the hard way.** The engine runs on a JVM against an in-memory block device whose free blocks are stained with a marker. After every scenario, including simulated process death at every phase followed by recovery, the tests require that every user file is byte-for-byte unchanged, free space is exactly restored, and no formerly free block still carries the marker.

The shredder is held to the same rule: it acts only on documents the picker handed it, and it cannot browse.

## 🧪 Methods

| Standard | Passes | Patterns | Verification |
|---|---|---|---|
| NIST SP 800-88 Rev. 1, Clear **(recommended)** | 1 | random | required |
| Single pass, zeros | 1 | `00` | optional |
| HMG Infosec Standard 5, Baseline | 1 | `00` | required |
| HMG Infosec Standard 5, Enhanced | 3 | `00` · `FF` · random | required |
| DoD 5220.22-M (E) | 3 | `00` · `FF` · random | required |
| DoD 5220.22-M (ECE) | 7 | `00` · `FF` · random · `96` · `00` · `FF` · random | required |
| US Air Force AFSSI-5020 | 3 | `00` · `FF` · random | required |
| Bruce Schneier | 7 | `FF` · `00` · random × 5 | optional |
| German BSI VSITR | 7 | `00` · `FF` · `00` · `FF` · `00` · `FF` · `AA` | optional |
| Canadian RCMP TSSIT OPS-II | 7 | `00` · `FF` · `00` · `FF` · `00` · `FF` · random | optional |
| Russian GOST R 50739-95 | 2 | `00` · random | optional |
| Peter Gutmann | 35 | the published 1996 table | none specified |

Before you commit, the app shows the estimated time and the share of rated flash life the run will spend on the free area, per method.

## 🔬 What it honestly cannot do

Phones use flash memory behind a controller that remaps blocks for wear levelling. Overwriting a logical block does not guarantee the old physical cells were rewritten; that happens when Android issues TRIM during idle maintenance and the controller garbage-collects. So:

- Multi-pass schemes designed for magnetic disks add wear and time on flash, not security. They are offered because standards and customers ask for them by name, and the app says so next to each one. The recommended method is one verified random pass.
- Cells the controller has retired, other apps' private caches and cloud copies are outside what any app can reach. So is the slice of free space Android reserves for system processes (typically around 128 MB on `/data`); the result screen tells you how large it was. For a phone you are giving away, use a factory reset, which destroys the encryption keys.
- On copy-on-write filesystems (F2FS on most modern phones) an in-place rewrite of a single file may land in new blocks. Ashes tells you when that applies and offers a free-space pass right after a shred.

## 🚀 Get started

**Requirements:** Android 8.0 or newer. No special permissions, no root, no device-owner setup.

Signed release builds are published on the [Releases](https://github.com/norypt-website/Ashes/releases) page. Every APK there is signed with the Ashes release key; verify it before installing:

```bash
apksigner verify --print-certs Ashes-1.0.0.apk
```

The signer certificate SHA-256 must be `3e14eef38743db8fcaf09d4e2644e6e0394c8dd230c2ee92f529874fbd897f92`.

To build it yourself:

```bash
git clone https://github.com/norypt-website/Ashes.git
cd Ashes
./gradlew :app:assembleDebug
```

You need a JDK 17 or newer and an Android SDK with platform 37.1 (Android 17 QPR1), build tools 37.0.0, NDK 27.3.13750724 and CMake 3.22.1; with the SDK licences accepted, the build installs any of them that are missing. For a signed release build, copy `keystore.properties.example` to `keystore.properties`, fill it in, and run `./gradlew :app:assembleRelease`.

## 🧰 For developers

| Module | What it is |
|---|---|
| `algorithms` | The standards as data: pass tables, verification policy, honest flash notes. Pure Kotlin. |
| `core-engine` | Fill, crumbs, name scrub, in-place passes, verification, release, recovery, the ownership guard, the crash-safe journal, the file shredder. Pure Kotlin, tested on an in-memory block filesystem. |
| `platform-android` | The engine's storage port over `android.system.Os`, a one-function native helper (`posix_fadvise`), document access for the shredder, volume discovery, battery and thermal readings, pre-flight checks. |
| `app` | Compose UI, the foreground job service, notifications, boot-time recovery. |

```bash
./gradlew -PjvmOnly :algorithms:test :core-engine:test   # engine suite, no Android SDK needed
```

`docs/ARCHITECTURE.md` walks through the module boundaries, the safety invariants and the engine phases. `scripts/device-hash-snapshot.sh` hashes everything the adb shell can see on a phone so you can prove to yourself that a wipe changed none of it.

Debug builds add a developer cap on the pre-flight screen (limit the fill to N GiB, reported as a partial wipe) and expose the job service behind the `DUMP` permission, so a test run can be driven from the shell:

```bash
adb shell am start-foreground-service -n com.norypt.ashes/.service.WipeService --es algorithm nist-clear --es target internal --es verify FULL --el maxFill 2147483648
```

If Google's Maven repository is unreachable from your network, `ASHES_GOOGLE_MIRROR=<mirror url>` points the build at a mirror for the Google artifact groups only. Release builds use the canonical repository.

## 🗺️ Roadmap

- Resumable jobs, so Android 15's foreground-service time budget can never interrupt a long multi-pass run.
- Signed, exportable job certificates.
- Share-sheet entry for the shredder.
- Shared-pool detection for exotic volume layouts.

## 🤝 Contributing

Pull requests are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) first: it explains the one rule that never bends and how the safety tests work.

## 🔒 Security

Found a way to make Ashes touch a file it should not? Please report it privately through [GitHub security advisories](https://github.com/norypt-website/Ashes/security/advisories/new). See [SECURITY.md](SECURITY.md).

## 📄 License

Ashes is free software under the [GNU General Public License v3.0 or later](LICENSE).
The Manrope typeface is bundled under the [SIL Open Font License](docs/licenses/Manrope-OFL.txt).

<div align="center">

**[norypt.com](https://norypt.com)** · Deleted stays deleted.

</div>
