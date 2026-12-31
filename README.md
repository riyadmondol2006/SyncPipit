<p align="center"><img src="docs/images/logo.svg" width="112" alt="SyncPipit logo: a small bird whose wing is a sync arrow"></p>
<h1 align="center">SyncPipit</h1>
<p align="center">Keeps folders on your Android device in sync with your own cloud storage or server.<br>No ads, no tracking, no paid tiers, no file size limits.</p>
<p align="center"><a href="https://github.com/riyadmondol2006/SyncPipit/releases/latest"><b>Download the latest version</b></a> · Android 8.0 or later</p>

<p align="center">
<img src="docs/images/home.png" width="200" alt="Home screen while syncing, with progress and files">
<img src="docs/images/folders.png" width="200" alt="Folder pairs with direction, status and next sync">
<img src="docs/images/preview.png" width="200" alt="Preview that holds 214 deletes until the user decides">
<img src="docs/images/activity-dark.png" width="200" alt="Activity list in the dark theme">
</p>

## What it does

- **Seven ways to sync:** two-way, upload only, upload then delete, upload mirror, download only, download then delete, download mirror.
- **By itself:** new files at once, every few minutes to once a day, or on chosen days and times, for all folders or per folder pair.
- **When it suits you:** Wi-Fi only or chosen networks, charging, battery level, roaming, size limits, bandwidth limits.
- **Any folder:** internal storage, SD card, USB drive, and any number of folder pairs and accounts.
- **Extras:** date folders for photos, encrypted remote folders, name patterns, Wake-on-LAN, home screen widgets, a Quick Settings tile,
  sharing files into a synced folder, app lock, and commands for automation apps.
- **13 languages:** English, Arabic, Bengali, Chinese, French, German, Hindi, Indonesian, Italian, Portuguese, Russian, Spanish, Turkish.

### It is careful with your files

- Shows a preview before a sync method that deletes files runs for the first time.
- Stops and asks when a sync would delete unusually many files, or when a folder is suddenly empty.
- Keeps deleted and replaced files in a trash you can restore from.
- Checks every transfer before it counts as done, and never treats a failed listing as deleted files.
- Keeps both versions when a file changed on both sides.

## Where it can sync to

| | |
|---|---|
| **Cloud** | Google Drive, OneDrive, SharePoint, Dropbox, Box, MEGA, pCloud, Yandex Disk, HiDrive, Jottacloud, Koofr, kDrive, Mail.ru, premiumize.me, put.io, Zoho WorkDrive |
| **Your own server** | Nextcloud, ownCloud, WebDAV, SMB (Windows shares and NAS), SFTP, FTP and FTPS |
| **Object storage** | Amazon S3 and compatible services, Backblaze B2 |
| **Beta** | iCloud Drive, Proton Drive, Internxt (these have no official access for other apps and may break) |

**Google Drive:** sign-in works out of the box through rclone's shared Google client, which will be heavily rate limited from April 2027.
The app explains how to create your own free client, which takes about ten minutes.

## Install

1. Download the APK for your device from the [latest release](https://github.com/riyadmondol2006/SyncPipit/releases/latest). Almost every phone
   needs `arm64-v8a`; `universal` works everywhere.
2. Open it and allow your browser or file manager to install apps.
3. Later versions arrive in the app: SyncPipit checks this page once a day, verifies the download and offers to install it.

All releases are signed with the certificate `E4:43:C8:69:AA:CC:20:5D:6C:41:C9:17:F9:4A:6A:83:BE:4C:00:53:C2:4B:0D:24:6C:C7:74:FF:75:13:51:97` (SHA-256).

## Privacy

Files travel directly between your device and the storage you connect. There is no SyncPipit server, no analytics and no advertising. See
[PRIVACY.md](PRIVACY.md).

## Build it yourself

You need JDK 21, the Android SDK (platform 37.2), NDK 28.2.13676358 and Go 1.27.

```bash
engine/build-native.sh          # the transfer engine, once
./gradlew :app:assembleDebug    # the app
./gradlew :core:test testDebugUnitTest
```

[docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) explains how the parts fit together and the rules that protect user data.

Every push to `main` is tested, signed and published as a release. A fork needs an environment named `release`
with the secrets `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS` and `KEY_PASSWORD`, and its own certificate hash in `scripts/publish-release.sh`. Optional:
`GOOGLE_CLIENT_ID` and `GOOGLE_CLIENT_SECRET`.

## Licence

SyncPipit is free software under the [GNU General Public License, version 3](LICENSE).

## Thanks

SyncPipit's transfer engine is built on [rclone](https://rclone.org) (MIT). The app uses the
[Hanken Grotesk](https://github.com/marcologous/hanken-grotesk) typeface (OFL) and Google's Material Symbols (Apache 2.0). All other libraries
are listed in the app under About.
