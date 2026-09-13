# Changelog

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
