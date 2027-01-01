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
   Vault Nest capability and a synchronized fixture to verify the Wearable Data Layer. Install
   both sides of the wire v3 candidate before verifying paired sync. Update both apps together
   when validating an upgrade from the earlier protocol.
4. After an AVD reboot, inspect `adb forward --list` and `adb -s <watch> reverse --list`.
   Android Studio bridges the paired phone's guest TCP 5601 through a host port and reverses the
   watch's guest TCP 5601 to that same host port. If the reverse is missing, restore only that
   mapping with `adb -s <watch> reverse --no-rebind tcp:5601 tcp:<existing-phone-forward-port>`.
   Check that the existing forward belongs to the paired phone before using it. Retry a synthetic
   sync. Capability discovery can report reachability before the emulator bridge works.
   [Android Studio Wear pairing bridge](https://android.googlesource.com/platform/tools/adt/idea/+/82f891785736402ce09c27e7df929d7bda43aff0/wear-pairing/src/com/android/tools/idea/wearpairing/WearPairingManager.kt)

## Standalone, persistence, and accessibility

On a fresh test installation, put the watch in airplane mode and confirm Wi-Fi and Bluetooth
are off. Restore the original radio settings when finished. Use **Set up on this watch**.
Confirm a PIN, try a mismatched confirmation and an incorrect unlock, and check the empty
vault. Generate a password, choose a label, save it, and check that the new entry says
**Watch only**. Open it, reveal it, wait for it to hide, copy it, then lock and unlock. Force-stop
and reopen Vault Nest, then reboot the watch and verify the same entry survives. Test confirmed
deletion on a separate synthetic entry.

Tap a preset to save. Verify the first-save notice and its confirmation, then save another
preset without a prompt. Try a short **Custom label** and reopen **Watch-only storage**.
Create up to five local entries, then sync fifteen phone entries and confirm the independent
limits and the twenty-entry total. At the local limit the generator is disabled. Test on 192dp
and 227dp round devices and with larger text. Verify the round-screen scroll indicator,
reachability of every action, PIN controls, TalkBack labels and errors, and back navigation.
Keep `FLAG_SECURE` active. Use screenshots for non-sensitive system or unprotected screens and
record redacted UI assertions for protected screens. Never capture a revealed password.
Rename a local entry and check its password is unchanged. Cancel a regeneration, then confirm
a replacement and verify that the masked entry persists with a different password. Confirm that
a synced entry exposes no rename, regeneration, or deletion controls. After a successful sync,
save a local password, repeat sync, reset trust, and clear the phone copies. Verify that local
edits and passwords persist throughout.

Record cold startup from `adb shell am start -W`, foreground memory from
`adb shell dumpsys meminfo <package>`, and idle process samples using `adb shell top`.
Record the build, device and API level, entry counts, and whether the app is foregrounded.
Use the same state for comparisons. Fixture seeding makes the screenshot build unsuitable for
startup comparisons. Repeat an unchanged snapshot and confirm the repository does not rewrite
or re-encrypt the vault. Emulator CPU and memory are diagnostics for that environment.

On a disposable debug QA installation with a free local slot, install the instrumentation APK
and run the repository tests on the watch. Substitute the instrumented application ID if the
QA package has a suffix.

```powershell
& $adb -s $watch shell am instrument -w "$appId.test/androidx.test.runner.AndroidJUnitRunner"
```

## Verify optional sync on both devices

Use a synthetic login with a username, password, separate email, and notes. Send it with
**Username and password**, verify the username and masked password on the watch, then send it
with **Password only** and confirm the username disappears. Verify both times that separate
email and notes are absent. In **Watch Vault**, confirm **Include username** starts off for
new selections and changes take effect only after a confirmed sync.

Test 1, 5, 10 and 15 credentials. Confirm the watch counters as well as the phone result. Repeat the
15-entry transfer with the watch activity backgrounded and after restarting both devices. During
disconnect test failure, save the previous confirmed time. Verify it stays fixed and that reconnect
can apply a pending empty snapshot after the phone process restarts.

For a permanently absent target, open **Forget offline watches**, read the remote-erasure disclosure
and confirm. Verify an offline target that subsequently reconnects invalidates the old confirmation.
Verify a replacement can receive a fresh snapshot and clear it without affecting its watch-only
entries. Check that the forgotten device receives no subsequent operations.

On a debug test pair, collect the `VaultNestWearPhone` and `VaultNestWearWatch` log tags. Record
discovery, pairing requests and responses, envelope queue results, decryption, persistence and
acknowledgement. A send task succeeding means Play services accepted the message for delivery.
Use the phone acknowledgement and watch persistence evidence to verify synchronization.

| Exercise                   | Verify on the phone                                                                                                                                                                           | Verify on the watch                                                                              |
| -------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------ |
| Watch app unavailable      | Open **Sent watch credentials**, refresh, and check recovery guidance. Keep the phone selection pending.                                                                                      | The local vault works independently.                                                             |
| First sync                 | Enable **Settings → Wear OS integration**. Create a synthetic login with a password. Open it and choose **Send to Watch**. Wait for confirmation and check connected and trusted node counts. | Unlock, find the synthetic title, and check **Synced from phone**. The Watch-only entry remains. |
| Update and remove          | Edit the login and sync again. Remove it from the Watch Vault selection. Confirm each operation.                                                                                              | Check the updated entry, then its removal. The Watch-only entry remains.                         |
| Pending last removal       | Make the watch unavailable, remove the last selected credential, then restart the phone app. Confirm **Pending removal** and the unchanged timestamp. Reconnect and sync the empty selection. | Check that the phone-origin item disappears and the Watch-only entries remain.                   |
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
> and confirm a 4–6 digit Watch PIN of your choice. Tap **Generate password**, then **Email**.
> Read the first-save warning and choose **Save this password**. Open the entry and choose **Show for 10 seconds** or
> **Copy password**. Delete the test entry after checking it. Optional phone sync uses Vault Nest
> on a paired Android phone. Create a local phone vault, enable **Settings → Wear OS integration**,
> create a test login, and choose **Send to Watch** from the login. Edit the test login, return to
> **Watch Vault**, and choose **Sync to Watch**. Remove the login from the selection and verify its
> copy disappears on the watch. Watch-only entries remain local.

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
