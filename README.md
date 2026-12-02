# Kashy
Android app to track cash in and cash out

## Stack

Kotlin, Jetpack Compose (Material 3), Room. All data is stored on the device in a local SQLite database (`kashy.db`); there is no server. The only network use is the optional Google Drive upload in Settings.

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

## Google Drive setup

Uploading to Drive uses the `drive.file` scope, so Kashy only sees the files it creates. Google only hands out tokens to an app registered in a Cloud project:

1. In the [Google Cloud console](https://console.cloud.google.com/), create a project and enable the **Google Drive API**.
2. Set up the **OAuth consent screen** (External). While it is in Testing, add each Google account that should be able to connect as a test user.
3. Create an **OAuth client ID** of type **Android** with package name `com.aungheinmin.kashy` and SHA-1 `1C:36:BE:68:16:F1:76:31:F5:0F:DE:F6:5F:82:83:8A:05:53:19:31` (the committed `app/debug.keystore`).

4. Create a second **Android** OAuth client with the same package name and the release key's SHA-1. Android 9 and up see release builds as signed by the release key, Android 8 and debug builds by the debug key.

No client ID goes into the app; Google matches the package name and signing key.
