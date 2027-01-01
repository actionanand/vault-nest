# Wear OS release validation

## Build and record artifact identity

1. Record `git rev-parse HEAD`, local diffs, phone and Wear version codes, and the SHA-256 of each
   artifact. Use JDK 21, a Linux Android SDK inside WSL for Linux Gradle, and SDK Build Tools 36.0.0.
   Follow the phone and Wear build workflows for the SDK, version, and signing settings. Use a test
   signing key for local release-equivalent builds and keep its credentials out of the repository.
2. Run `npm test -- --watch=false`, `npm run lint`, `npm run build`, and
   `node scripts/verify-wear-quality.mjs`. Generate the phone project with Capacitor and apply
   `node scripts/patch-android.mjs` before building the phone. Set the Gradle version values as
   shown by `.github/workflows/android-build.yml`.
3. Run `gradle -p wear testDebugUnitTest assembleDebug assembleDebugAndroidTest assembleRelease bundleRelease`
   after `node scripts/prepare-wear-assets.mjs`. Supply the required Wear signing variables using
   the existing build configuration. When exercising debug sync, use the same debug certificate
   on both devices. Compare release APK signatures, the release AAB signature, the manifest and
   the emulator ABI with this PowerShell command. Set `JAVA_HOME` to a Windows JDK when running it
   on Windows.

   ```powershell
   ./scripts/verify-wear-release.ps1 -PhoneApk $phoneRelease -WearApk $watchRelease -WearAab $watchBundle -BundletoolJar $bundletool -BuildTools $buildTools
   ```

   For archived artifacts, pass `-WearVersionCode` and `-WearVersionName`. Compare the actual
   installed APK signatures again when testing builds delivered by Google Play. The upload
   certificate identifies the AAB submitted to Play. Play can sign delivered APKs with a
   different app-signing key.

## Verify the paired environment

1. Run `adb.exe devices -l`, then `adb.exe -s <serial> emu avd name`, `shell getprop ro.build.version.sdk`,
   and `shell pm list features` for each device. Confirm the watch reports
   `android.hardware.type.watch` and check the installed versions with
   `adb.exe -s <serial> shell dumpsys package com.actionanand.vaultnest.app`.
2. Use the existing paired phone and watch AVDs. Invoke Windows `adb.exe` for both. From WSL,
   convert APK paths with `wslpath -w` before passing them to `adb.exe install -r`. A signature
   mismatch requires a separately signed test installation or a disposable test device. Preserve
   existing installations and pairing. Use a synthetic master password, PIN, and login.
3. Start the phone and watch. ADB connectivity confirms device access. Look for the actual
   Vault Nest capability and a synchronized fixture to verify the Wearable Data Layer.

## Standalone, persistence, and accessibility

On a fresh test installation, put the watch in airplane mode and confirm Wi-Fi and Bluetooth
are off. Restore the original radio settings when finished. Use **Set up on this watch**.
Confirm a PIN, try a mismatched confirmation and an incorrect unlock, and check the empty
vault. Generate a password, choose a label, save it, and check that the new entry says
**Watch only**. Open it, reveal it, wait for it to hide, copy it, then lock and unlock. Force-stop
and reopen Vault Nest, then reboot the watch and verify the same entry survives. Test confirmed
deletion on a separate synthetic entry.

Create up to the configured local limit. At the limit the generator is disabled. Test on 192dp
and 227dp round devices and with larger text. Verify the round-screen scroll indicator,
reachability of every action, PIN controls, TalkBack labels and errors, and back navigation.
Keep `FLAG_SECURE` active. Use screenshots for non-sensitive system or unprotected screens and
record redacted UI assertions for protected screens. Never capture a revealed password.

On a disposable debug QA installation with a free local slot, install the instrumentation APK
and run the repository tests on the watch. Substitute the instrumented application ID if the
QA package has a suffix.

```powershell
& $adb -s $watch shell am instrument -w "$appId.test/androidx.test.runner.AndroidJUnitRunner"
```

## Verify optional sync on both devices

| Exercise                   | Verify on the phone                                                                                                                                                                           | Verify on the watch                                                                              |
| -------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------ |
| Watch app unavailable      | Open **Sent watch credentials**, refresh, and check recovery guidance. Keep the phone selection pending.                                                                                      | The local vault works independently.                                                             |
| First sync                 | Enable **Settings → Wear OS integration**. Create a synthetic login with a password. Open it and choose **Send to Watch**. Wait for confirmation and check connected and trusted node counts. | Unlock, find the synthetic title, and check **Synced from phone**. The Watch-only entry remains. |
| Update and remove          | Edit the login and sync again. Remove it from the Watch Vault selection. Confirm each operation.                                                                                              | Check the updated entry, then its removal. The Watch-only entry remains.                         |
| Loss and return            | Temporarily disconnect the watch and attempt sync. Confirm a recovery message with no updated sync timestamp. Restore connection, refresh, and retry.                                         | Verify the latest change after reconnecting.                                                     |
| Foreground and background  | After an operation starts, move the phone to Home, then reopen and inspect the result. Repeat with the watch app backgrounded before sending.                                                 | Confirm storage through the background listener and open the app to verify.                      |
| Clear synchronized entries | Confirm **Clear Watch Vault** and check selections clear only after acknowledgement.                                                                                                          | Check that synchronized entries disappear and Watch-only entries are still PIN protected.        |

Retest with a Play-delivered phone and Wear pair on an authorized test track. Use the same
store listing, inspect app-signing identity, and repeat the critical standalone and sync journeys.
Record the test track, delivered artifact codes, whether the device installed from Play, and
the exact handset and watch models.

Keep both devices on the relevant screen and use the UI assertion script after a user action.
It checks package and device identities before matching visible labels. Scroll so the relevant
labels are on screen and use the configured synthetic title.

```powershell
./scripts/assert-wear-emulator-ui.ps1 -Adb $adb -WatchSerial $watch -PhoneSerial $phone -ApplicationId $appId -WatchLabels @('Email', 'Wear QA Login', 'Synced from phone') -PhoneLabels 'Wear QA Login'
./scripts/assert-wear-emulator-ui.ps1 -Adb $adb -WatchSerial $watch -ApplicationId $appId -WatchLabels @('Email', 'Watch only') -ForbiddenWatchLabels 'Wear QA Login'
```

## Reviewer directions and track replacement

Enter these reproducible steps in the Play Console review instructions for the corrected build.

> Vault Nest is a standalone Wear OS app. No account, phone, or internet connection is needed for
> the watch vault. Launch Vault Nest on the watch and scroll to **Set up on this watch**. Create
> and confirm a 4–6 digit Watch PIN of your choice. Tap **Generate password**, choose a label,
> then tap **Save on watch**. Open the saved entry and choose **Show for 10 seconds** or
> **Copy password**. Delete the test entry after checking it. Optional phone sync uses Vault Nest
> on a paired Android phone. Create a local phone vault, enable **Settings → Wear OS integration**,
> create a test login, and choose **Send to Watch** from the login.

In Play Console, read **Policy status** and inspect the version codes in the rejection and
**App bundle explorer**. In **Test and release**, switch to the **Wear OS** form factor. Check
internal, closed, open, and production releases for each affected code. Create or edit the
release on each affected track, include the verified replacement Wear bundle, and exclude the
rejected artifact from that release. If a rejected change is still pending, discard or replace
that pending release following the console controls. Keep the corrected phone app available on
the corresponding mobile tracks so users and reviewers can exercise optional sync. Review
**Publishing overview** to confirm which changes will go for review.

- [Wear quality criteria](https://developer.android.com/docs/quality-guidelines/wear-app-quality)
- [Play Console review instructions](https://support.google.com/googleplay/android-developer/answer/9859455)
- [Dedicated form-factor tracks](https://support.google.com/googleplay/android-developer/answer/13295490)
- [Release and rollout instructions](https://support.google.com/googleplay/android-developer/answer/9859348)
