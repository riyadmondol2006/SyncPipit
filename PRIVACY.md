# Privacy

SyncPipit has no server of its own. It collects nothing, contains no analytics, crash reporting or advertising, and needs no SyncPipit account.

**Your files** go directly between your device and the storage services you connect. If you turn on encryption for a folder pair, files are
encrypted on the device before they are sent.

**Your sign-ins** stay on the device, encrypted with a key held in the Android Keystore. They are only sent to the service they belong to. A
settings backup contains them only if you protect it with a password.

**Other connections the app makes**

| To | Why | Turn it off |
|---|---|---|
| The storage services you connect | Sign-in and sync | Remove the account |
| api.github.com, github.com and githubusercontent.com | Look for new versions once a day, and download those you accept | Settings, Updates |

**Permissions**

| Permission | Used for |
|---|---|
| All files access | Reading and writing the folders you choose to sync |
| Notifications | Progress, problems and questions about a sync |
| Location (optional) | Android only reveals the name of the current Wi-Fi with this permission. Asked for only if you limit sync to certain networks. The app does not use your location. |
| Local network (optional, Android 17) | Reaching a server in your home network |
| Alarms, run at startup, ignore battery optimisation (optional) | Syncing on time in the background |
| Fingerprint or face (optional) | Unlocking the app lock. Android only tells the app whether it was you. |
| Install apps (optional) | Installing updates you accept |

**Automation**, if you turn it on, announces every finished sync to all apps on the device, with the name of the folder pair and the number of files.

**Logs** stay on the device until you share them yourself. Passwords and tokens are removed, and file names too if you choose.
