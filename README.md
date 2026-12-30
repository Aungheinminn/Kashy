# Kashy
Android app to track cash in and cash out

## Stack

Kotlin, Jetpack Compose (Material 3), Room. The app always works from a local SQLite database (`kashy.db`), signed in or not. Signing in with Google in Settings is optional. It turns on uploads to Google Drive, and syncing wallets and entries with the account's other devices through [kashy-backend](https://github.com/Aungheinminn/kashy-backend).

## Sync

Each account is approved on the server first; the backend's README says how. The person asks with **Request access** in Settings, and the app finds out it was approved when it is next opened. An approved phone syncs when the app opens, when the list is pulled down, from **Sync now**, and quietly on leaving the app. The home screen shows it at the top: Syncing…, ✓ Synced, or Couldn't sync with Retry.

- **What syncs:** wallets, entries (including Recently deleted and amount history), theme, language, amount style, the totals currency and exchange rates. The selected wallet and the sync switch stay on the phone.
- **How:** every wallet and entry has a `uid` that is the same on every device and a `changedAt`. A sync pulls what changed since the last one, then sends what changed here. The latest change to an item wins.
- **Deleting a wallet** deletes its entries on every device, unless another device added entries to it that hadn't synced yet. Those and the wallet stay.
- **Signing out** keeps everything on the phone. **Delete account** removes the account's data from the server only.

The rules are in `ServerSync.kt`; the server's half is `pkg/cashsync` in the backend.

## Payments from Notenest

[Notenest](https://github.com/Aungheinminn/notes) can save what a note's budget is spent on as entries here, without opening Kashy. They are ordinary entries with the note's name under them (`noteUid` and `noteTitle`, which sync, Drive and JSON backups carry along; CSV files leave them out). Kashy never shows the budget itself.

- **How:** Notenest calls the content provider in `ExpensesProvider.kt`. Only Notenest's package signed with its release key is let in; debug builds of Kashy also accept the debug key. What it may do is in `NotePayments.kt`. A change to either has to be made in Notenest's `KashyClient.kt` too.
- **Reading back:** Kashy notifies `content://com.aungheinmin.kashy.expenses/entries` whenever entries change, so an open note updates.
- **Syncing:** if sync is on, a background sync follows about 5 seconds after the last change, with at most 3 attempts.

## Updates

Each release carries a `latest.json` with its version, version code, APK address and SHA-256, written by the release workflow. The app reads the newest one when it is opened, and from **Settings → About → Check for updates**. Nothing downloads until **Update now**. The APK then goes into an Android install session, which only accepts it if it matches the SHA-256 and is signed with the installed app's key.

Releases from before this have to be updated by hand once, and pre-releases are never offered. Debug builds don't check, since they are signed with another key.

## Building

No local Android toolchain is required.

- **CI** (`.github/workflows/ci.yml`) runs the unit tests and builds a debug APK on every push to `main` and on every pull request. The APK is uploaded as the `kashy-debug-apk` artifact on the run.
- **Release** (`.github/workflows/release.yml`) runs when a tag like `v0.2.0` is pushed. It builds `Kashy-0.2.0-android.apk` and publishes a GitHub Release with it. Running it by hand from the Actions tab builds the APK without publishing.

```sh
git tag v0.2.0
git push origin v0.2.0
```

Debug builds are signed with the committed `app/debug.keystore`. Its password is public, so release builds are signed with a private key kept in repository secrets instead. Earlier releases used the debug key; the release workflow signs with a rotation lineage from the debug key to the release key, so those installs update in place without losing data (Android 9 and up).

### Release key

The release workflow fails unless these repository secrets are set:

| Secret | Value |
|---|---|
| `RELEASE_KEYSTORE_BASE64` | The keystore file, base64-encoded |
| `RELEASE_KEYSTORE_PASSWORD` | Keystore password |
| `RELEASE_KEY_ALIAS` | Key alias, e.g. `kashy` |
| `RELEASE_KEY_PASSWORD` | Key password (same as the keystore password for PKCS12) |

To create them once:

```sh
keytool -genkeypair -v -keystore kashy-release.jks -storetype PKCS12 \
  -alias kashy -keyalg RSA -keysize 4096 -validity 10000
base64 -i kashy-release.jks | gh secret set RELEASE_KEYSTORE_BASE64
gh secret set RELEASE_KEYSTORE_PASSWORD
gh secret set RELEASE_KEY_ALIAS --body kashy
gh secret set RELEASE_KEY_PASSWORD
keytool -list -v -keystore kashy-release.jks -alias kashy | grep SHA1
```

Locally the key lives in `release-key/`, which is git-ignored. After cloning, turn on the hook that refuses to commit key files even when staged with `git add -f`:

```sh
git config core.hooksPath .githooks
```

Keep a copy of the key and its password somewhere off this machine too. If it is lost, no future release can update existing installs.

## Google Drive backup

Works only while signed in, with that account's Drive; it never passes through our backend.

- **The backup** is `kashy-backup.json.gz` in the app's hidden folder (`drive.appdata` scope), which only Kashy can read: every wallet and entry, Recently deleted included, and the IDs of what was deleted for good.
- **Back up now** first merges in what other devices backed up, by the same rules as syncing with the server (`SyncedItems.kt`), then uploads if anything differs. The new file goes up before the old one is deleted.
- **Restore** merges, or replaces what is on the phone. Replacing counts as a change, so it also replaces what synced devices have.
- **Automatic backup** does the same daily, every 3 days or weekly (daily at first), through WorkManager, on unmetered networks and when the battery isn't low. When Google wants the person to agree again, it pauses and Settings says so.
- **Kashy entries**, a Google Sheet in the same My Drive folder as exports (`drive.file` scope), is a copy for reading. Nothing reads it back.

`DriveBackups.kt` writes the file; Kashy for Windows reads and writes the same one.

## Google setup

Sign-in, sync and Drive uploads all use one Google Cloud project. A build without the values below works, but tapping **Sign in with Google** says it isn't set up, and Drive stays off.

1. In the [Google Cloud console](https://console.cloud.google.com/), create a project and enable the **Google Drive API**. Under **Data access**, add the scopes `https://www.googleapis.com/auth/drive.appdata` and `https://www.googleapis.com/auth/drive.file`. Neither lets Kashy see anything but its own files.
2. Set up the **OAuth consent screen** (External). While it is in Testing, add each Google account that should be able to sign in as a test user.
3. Create an **OAuth client ID** of type **Android** with package name `com.aungheinmin.kashy` and SHA-1 `1C:36:BE:68:16:F1:76:31:F5:0F:DE:F6:5F:82:83:8A:05:53:19:31` (the committed `app/debug.keystore`).
4. Create a second **Android** OAuth client with the same package name and the release key's SHA-1. Android 9 and up see release builds as signed by the release key, Android 8 and debug builds by the debug key.
5. Create a **Web application** client. Its client ID goes into the app and into the backend.
6. Deploy [kashy-backend](https://github.com/Aungheinminn/kashy-backend) for sync. Without it, signing in only turns on Drive uploads.

Give the values to CI and Release as repository variables, or locally as the Gradle properties `kashyWebClientId` and `kashyApiBaseUrl`:

```sh
gh variable set KASHY_WEB_CLIENT_ID --body "….apps.googleusercontent.com"
gh variable set KASHY_API_BASE_URL --body "https://<project>.vercel.app"
```
