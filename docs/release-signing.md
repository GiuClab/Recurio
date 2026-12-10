# Android release signing

Recurio v1.0 on GitHub Releases was signed with a debug certificate. Android checks the signing identity when applying an update. A production APK signed with a different certificate may require uninstalling v1.0 first. Before uninstalling, open Recurio and export a password-encrypted backup from Settings. Confirm the file is accessible outside the app, keep its password, install the signed release, then restore the file. Uninstalling deletes the local records. The new app reads v1 backups. Play Protect can still scan a sideloaded APK or display warnings after production signing. Keep Android protections enabled.

## Build a signed APK

1. Use the existing approved production keystore if one exists. If v1.0's debug identity is the only one, the maintainer must explicitly select a production identity before the first production build and keep an offline backup. Reuse that same identity for subsequent builds. Keep the existing v1.0 APK and its release assets intact.
2. Configure a GitHub Actions environment named `android-release` restricted to `main`, with required reviewers where available. Add environment secrets `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`, and `ANDROID_KEY_PASSWORD`. Add environment variables `ANDROID_KEY_ALIAS` and `ANDROID_SIGNER_SHA256` (the approved public certificate digest, 64 hex digits). Derive the digest from the approved certificate outside CI. Do not put keys, passwords or backup files in Git.
3. Run **Build signed Android release** manually from `main`. It builds release mode, signs an aligned APK, checks the certificate fingerprint and produces an Actions artifact with the APK and its SHA-256 checksum. Enable the optional publish input to publish the verified APK as the latest release. Existing tags and release files are preserved.

The PR build verifies debug and unsigned release variants without production secrets. The Android SDK baseline remains compile/target 35 and minimum 26 (Android 8). The manifest requests Internet for optional website icons, notification permission for reminders, and boot-completed permission to reschedule them. Android backup and cleartext networking are disabled. Reminders use inexact alarms and the system document picker handles backup files without broad storage access. Android can delay alarms in battery-saving modes.

- [Android app signing](https://developer.android.com/studio/publish/app-signing)
- [APK signature tools](https://developer.android.com/tools/apksigner)
- [Google Play Protect](https://support.google.com/googleplay/answer/2812853)

An approved update to `distribution/release-request.txt` on `main` also requests publication. Its tag must match the built APK version. The signing environment gates both entry points.
