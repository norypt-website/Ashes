# Changelog

## 1.1.0 — 2026-12-06

Security and hardening release.

Wiping
- Verification now reads from the flash, not from RAM: a small native helper drops the page
  cache (`posix_fadvise`) after each file is written and before it is read back. Previously the
  most recently written data, and every shredded file, could be verified from memory.
- Space freed while the device is full is claimed too. Android trims other apps' caches when
  storage runs out; the wipe now tops up that space with the same pattern (up to three rounds)
  instead of stopping at the first "no space".
- The result reports free space Android reserves for system processes. No app can write there,
  and the report now says how much of it there was instead of implying it was covered.
- The shredder no longer deletes on a doubt: if read-back verification finds a mismatch, the
  final pass is rewritten and verified once more, and the outcome is reported either way.

Fixes
- A thermal pause never resumed on its own: the check only ran on engine progress, which stops
  while paused. During a shred this left the job waiting until cancelled. Heat is now watched
  through the platform's thermal listener, and the shred screen shows the reason.
- A cancel tapped while a job was starting could be lost; the job now sees it immediately.
- A stale notification button no longer leaves the service running with no job.
- Shredding a file from the system picker failed on Android 17: after the first rename the
  provider withdrew the app's access, so the file stayed behind, emptied, under a random name.
  Documents are no longer renamed before the delete.
- A start request without a valid job crashed the app (`ForegroundServiceDidNotStartInTime`);
  it is now refused cleanly.
- The name scrub never ran on a real phone: on a full F2FS volume not even an empty directory
  can be created, so every full wipe reported "Name scrub skipped". The wipe now gives one fill
  file back, runs the scrub, and fills that room again before verifying.
- During verification the screen showed 0 B/s and a remaining time of billions of hours; the
  read speed is now measured.

Privacy
- File names no longer appear in notifications or in logs. Notifications show a redacted
  version on the lock screen. Release builds keep no informational log lines.
- The app's screens are kept out of the Recents snapshot the system stores on disk; release
  builds refuse screenshots and screen recording.
- Document grants, which the system records with the file's path, are released as soon as a
  file leaves the selection, when the selection is abandoned, and at every launch.
- Backups and device-to-device transfer are both excluded; network permissions are removed
  from the merged manifest explicitly, and CI fails if one ever appears.
- Task-hijacking hardening (`taskAffinity=""`).

Build and supply chain
- Gradle 9.9.3 (fixes GHSA-3cfg-jpcr-gfp3, critical, and eleven further Gradle advisories
  affecting 8.13), Android Gradle plugin 9.5.3, Kotlin 2.5.0 (fixes CVE-2026-53914), compile
  SDK 37.1, build tools 37.0.0; AndroidX core 1.19.1, lifecycle 2.11.1, activity 1.13.0,
  Compose BOM 2026.12.00, coroutines 1.11.0. Target SDK stays at 36.
- WorkManager removed: boot-time recovery no longer needs it or its on-device job database.
- The dependency-metadata block is no longer embedded in the APK.
- CI actions pinned to commit SHAs with a read-only token.

## 1.0.0 — 2026-09-13

First release.

- Free-space wipe of internal storage and removable volumes: fill to no-space, crumbs for
  partial blocks, directory-name scrub, in-place passes, read-back verification, release.
- Twelve sanitisation standards as data: NIST SP 800-88 Clear, single-pass zeros, HMG IS5
  Baseline and Enhanced, DoD 5220.22-M (E) and (ECE), AFSSI-5020, Schneier 7-pass, BSI VSITR,
  RCMP TSSIT OPS-II, GOST R 50739-95, Gutmann 35-pass.
- File shredder: system-picker selection, per-file overwrite passes, verification, empty,
  double rename, delete, with a copy-on-write follow-up offer.
- Three-factor ownership guard on every deletion; crash-safe journal; recovery at launch,
  after boot and after updates.
- Foreground service with pause, cancel, wake lock, thermal throttling, Android 15 time-budget
  handling.
- Norypt visual identity in light and dark themes.
- No network permission.
