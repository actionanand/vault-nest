# Wear OS screenshots

Use the Windows Wear OS Large Round AVD at its native 454 × 454 resolution. The
`screenshotQa` APK is an isolated debug fixture with a different package, private
storage and Keystore namespace. Its manifest removes the Wearable listener. It renders
the actual Vault Nest screens with synthetic data and has no access to the production vault.
The production and ordinary debug builds set `FLAG_SECURE`.

Build the fixture and capture it from PowerShell 7.4 or later.

```sh
node scripts/prepare-wear-assets.mjs
gradle -p wear :app:assembleScreenshotQa
```

```powershell
./scripts/capture-wear-screenshots.ps1 -WatchSerial $watch -ScreenshotApk $fixtureApk
```

The script verifies the fixture package, watch profile, and default density. It saves
unscaled native PNGs under `tmp/wear-compliance/screenshots/qa/` and writes 24-bit RGB PNGs
from those same pixels to `play-store/`. Use `-OnboardingOnly` to refresh the first screen in both
collections while keeping the other manifest entries. Never capture a revealed password, PIN input, signing
material or personal vault. Keep generated-password previews closed. Ordinary release
tests use redacted UI assertions on protected watch screens. Phone captures may use
synthetic fixtures with password values concealed.

The local gallery is `tmp/wear-compliance/screenshots/index.html`. The Wear archive
`vault-nest-wear-play-store.zip` contains eight 454 × 454 RGB files. The separately named
`vault-nest-phone-play-store.zip` contains two Android captures. Keep the Wear and Android
assets in their corresponding device sections in Play Console.

Google Play requires screenshots that match the current Wear app interface, use a square
aspect ratio and are at least 384 × 384 pixels. Use native PNGs without frames, overlays,
extra backgrounds, transparency, or scaling. Lead with local setup and save. Follow with
the masked details, PIN, and optional synchronized list. The release owner should compare
the candidates with the final Play-delivered version before uploading.
[Google Play preview asset requirements](https://support.google.com/googleplay/android-developer/answer/9866151)
