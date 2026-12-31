# SyncPipit architecture

Android folder sync. Kotlin + Jetpack Compose, with rclone (Go) embedded as the transfer engine.

```
:app     Compose UI, navigation, widgets, tile, shortcuts, app lock, updater, wiring (AppContainer)
:sync    local file access, executor, foreground services, schedules, folder watching, conditions, automation
:data    Room (activity, baseline, trash, conflicts), DataStore settings, Keystore secrets, backup file
:engine  libsyncpipit.so (rclone + JNI), RemoteStorage, AccountConnector, provider catalogue
:core    models, contracts, name patterns, schedules, sync planner. Pure Kotlin, no Android
```

`:app` sees the other modules only through the interfaces in `core.contract`; `SyncPipitApp` wires the
implementations together by hand (no DI framework). `:sync` never depends on `:engine` or `:data`.

## Rules that protect user data

1. **Planner decides, executor obeys.** `core.plan.SyncPlanner` is a pure function of (pair, device listing, remote
   listing, baseline). All behaviour is unit-tested there.
2. **A failed or partial listing never becomes a delete.** Listing errors abort the pair. A missing root folder or
   volume is an error, not an empty folder.
3. **Baseline rows are written only after a verified transfer** (size, and hash where the service has one).
4. **Deletes come last**, after every transfer of the run, and only for files whose current state still matches the plan.
5. **Mass-delete guard.** When deletes exceed the limits, safe work still runs, deletes are withheld and the pair is held
   until the user decides.
6. **Trash.** Files that sync removes or replaces go to `.syncpipit-trash/<date>/` on the same side, or to the
   service's own recycle bin or version history. That folder is never synced.
7. **Downloads** go to a temporary name, are verified, then renamed into place.
8. **Unattended first runs only add.** Methods that remove files need an accepted preview first.
9. **The baseline is tied to the installation** and is not in backups; restored pairs start with autosync off.

## Engine

One process-wide library. Requests are JSON over rclone's remote-control API (`NativeEngine.rpc`), plus a few calls of our
own in `engine/src/main/go/internal/calls`. Transfers set `IgnoreTimes`, because `copyfile` silently skips files it considers
equal and `movefile` then deletes the source. Error replies echo their input, passwords included, so they are reduced
to the `error` field before anything is logged. rclone.conf is encrypted with a password kept in the Android Keystore.

## Background work

A `specialUse` foreground service runs syncs and, when a pair uses instant upload, watches folders. The usual
`dataSync` type stops after six hours a day and cannot start at boot. WorkManager and alarms only request a run; the
service does the work.
