# Security policy

Ashes exists to be trusted with the one thing it must never do: touch a file it did not create.
If you find a way to make it delete, modify or read anything outside its own workspace, or a
way in which a wipe silently covers less than it reports, please report it privately.

- Use GitHub's private vulnerability reporting on this repository, or contact Norypt through
  the channels listed on the repository profile.
- Please include the device model, Android version, filesystem type (`/proc/self/mounts`
  entry for `/data`) and the steps to reproduce.

What is in scope: the ownership guard, recovery, the engine's handling of `ENOSPC`, the
verification logic (including the native page-cache helper), the keyed pattern streams, the
foreground service lifecycle, and anything that leaves a trail of what was shredded: file names
in notifications, logs, task snapshots or lingering document grants.

What is out of scope by design: data held by other apps, cloud copies, and physical remanence
in flash cells that no unprivileged app can reach. The app documents these limits rather than
claiming to cover them.
