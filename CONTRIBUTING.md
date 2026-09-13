# Contributing to Ashes

Thank you for helping make deleted data stay deleted. A few rules keep the product's promise intact.

## The one rule that never bends

Ashes must never delete, modify or read a file it did not create or was not explicitly handed.
Every change is reviewed against that:

- The free-space engine deletes only through `WorkspaceGuard.deleteOwned`, via `WorkspaceSweeper`.
  Do not add another deletion path. Do not widen what the guard accepts without a test that
  shows a foreign file is still refused.
- The shredder acts only on `ShredTarget`s it receives. It must not gain the ability to list or
  open anything else.
- `core-engine` and `algorithms` stay pure JVM. `NoAndroidImportsTest` fails the build otherwise.
- No network permission, ever. A pull request adding `INTERNET` will be closed.

## Building and testing

```bash
./gradlew -PjvmOnly :algorithms:test :core-engine:test   # engine suite, no Android SDK needed
./gradlew :app:assembleDebug                             # the app
```

Engine changes need tests on the in-memory block filesystem (`InMemoryFileSystem`): stain the
free blocks, run the scenario, prove the user's files are byte-for-byte unchanged and the
free space is back. Simulated process death (`freeze()`) is how crash safety is tested.

Adding a sanitisation standard is a registry entry plus a golden vector in `RegistryTest`.
Ids are permanent because they appear in reports.

## Style

Kotlin official style, four-space indent, trailing commas in multi-line calls. Colours come
from `Ashes.colors`; screens never contain literal colour values. Copy is written from the
user's side of the screen and never promises more than the engine can prove.

## Pull requests

Describe what changed and why, list the tests you added, and note anything the change makes
the app claim to the user. Small, focused pull requests are reviewed fastest.
