# Vault Nest Wear OS compliance investigation

## Release decision

**NO-GO for Play resubmission.** The archived Wear release, code **2010**, cannot save a
watch-generated password on API 36. The corrected pair passed local emulator validation.
Before resubmission, confirm the latest rejected bundle code and affected tracks, authorize
unused release codes, and verify the corrected pair delivered by Play.

Google reported WO-P5, a failure of a non-standalone Wear app to connect to its companion or
perform its advertised functions. WO-P5 applies to non-standalone apps. The archived 2009 and
2010 AABs both declare that Vault Nest is standalone. The repository identifies 2009 as a
previously rejected code. The local archive cannot establish which binary Play served to the
most recent reviewer. [Wear OS app quality](https://developer.android.com/docs/quality-guidelines/wear-app-quality)

## Repository and artifact provenance

The local working branch `fix/wear-compliance-validation` starts at
`f11a03e927136a2c0e3d4d359549c1becce56674`. Candidate source changes are uncommitted.
The checkout was clean before the investigation. Read-only public GitHub branch verification
matched the existing remote-tracking refs. No newer Wear code was found on the audited refs.

| Audited branch                  | Local tip | GitHub tip | Wear code in source                  |
| ------------------------------- | --------- | ---------- | ------------------------------------ |
| `master`                        | `991f601` | `f11a03e`  | None locally, 2010 remotely          |
| `main-android`                  | `63e2a60` | `63e2a60`  | 2009 in Wear JSON, phone APK code 28 |
| `main-wear`                     | `fa24e68` | `ebed064`  | 2009 locally, 2010 remotely          |
| `feature/5-wear-compliance-fix` | `5910d02` | `a7c0188`  | 2005                                 |
| `feature/5-wear-os-fix-v2`      | `f11a03e` | `f11a03e`  | 2010                                 |

The phone is an Angular app in a generated Capacitor Android project. The patch script
registers `WatchVaultPlugin`, adds Play services Wearable support and declares the phone
setup deep link. The Wear project is independent native Kotlin with a required watch feature,
a Data Layer listener, a local PIN, and encrypted storage. Both CI workflows use version
JSON and separate release directories. Wear CI requires signing credentials. Phone CI can
emit explicitly unsigned artifacts after a signing failure. Verify the signed outputs before
installing a pair or choosing artifacts in Play Console.

| Archived artifact | Repository artifact commit                 | Version              | SHA-256                                                            |
| ----------------- | ------------------------------------------ | -------------------- | ------------------------------------------------------------------ |
| Phone release APK | `63e2a60ac3424be7619e2660335894b100910c1e` | 28 / 1.0.21          | `ff0f12f9b66c79c94bfa19f45a559de1ce7963b70d3a974b462716b8b2a6f404` |
| Wear release APK  | `1585c5eb060adde2f6161ddcd4ea417b24bffa0b` | 2009 / 1.0.20-wear.1 | `877b1522058f01073203f57441b28ef8516b48fbd69020591abb7458f534e9de` |
| Wear release AAB  | `1585c5eb060adde2f6161ddcd4ea417b24bffa0b` | 2009 / 1.0.20-wear.1 | `5b7dc58fe8669749e899355358e33f0c4fe235c941a5305d198eb0349dc6d671` |
| Wear release APK  | `ebed06406daacb92f5a1c5076bf6679fbdddd3e7` | 2010 / 1.0.21-wear.1 | `5a3a14df72cf4fd30f26a6a89756fe7a01925fe32b6bae492e114ac155cc0518` |
| Wear release AAB  | `ebed06406daacb92f5a1c5076bf6679fbdddd3e7` | 2010 / 1.0.21-wear.1 | `201c4048ff86d38f6a4c01c0b391cee7cba4d7230a0639489a3517e2b31e746c` |

Bundletool 1.18.3 validated the Wear AABs. Both decoded manifests contain application ID
`com.actionanand.vaultnest.app`, required `android.hardware.type.watch`, `standalone=true`,
minimum API 30, target API 36 and the app's signature-scoped
`DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` as the sole uses-permission. The Wear artifacts
include ARM and x86 native code in 32-bit and 64-bit variants. The phone APK targets API 36 and
includes x86_64. APK verification with Build Tools 36.0.0 and AAB signature checks found the
same certificate SHA-256 across these release files,
`3ccecd6ecd8c200e25ab844830d978f8ae5e9f69b6c77db43ec30a42a2d629d8`.
The archived Wear debug APKs had different certificates from those releases and from each
other. A debug Wear APK and the archived release phone APK cannot serve as a matching pair.

## Baseline reproduction

- Windows ADB verified `emulator-5554` as the Pixel 8 AVD (`sdk_gphone64_x86_64`, API 36) and
  `emulator-5556` as Wear OS Large Round (`sdk_gwear_x86_64`, API 36, 454×454 px at
  320 dpi, 227dp). Both had Google Play services and neither showed an installed Vault Nest
  package at the start. Device communication used the existing Windows ADB server.
- Installed the archived phone 28 and watch 2009 release APKs. Version 2009 showed
  **Connect Android phone** alongside local setup. **Open phone setup** displayed
  “Continue setup in Vault Nest on your phone,” while the freshly installed phone presented
  its local vault creation form. The watch did not provide the user with a completed
  companion setup or any synced credential in that path.
- Upgraded the watch from 2009 to 2010 in place. The 2010 onboarding provided only
  **Set up on this watch**, consistent with source commit `842267a`. With airplane mode
  enabled, completed the Watch PIN confirmation and reached the empty vault.
- On 2010, selected **Generate password** and **Save on watch**. The generator stayed open
  with no visible error. Repeated taps reproduced Android Keystore
  `CALLER_NONCE_PROHIBITED`. The same code supplied an explicit AES-GCM IV when it wrote
  the vault and wrapped the watch pairing private key. The phone bridge also used an explicit
  IV for its Android Keystore pairing key. Android requires the provider to generate the
  encryption IV for keys with randomized encryption enabled. [Android Keystore IV requirements](<https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder#setRandomizedEncryptionRequired(boolean)>)
- The earlier standalone work landed in `40f576f` before 2009, including local setup,
  generation, and separate local versus synced entries. The 2010 changes removed the
  companion-dependent onboarding branch and added final AAB checks. Locally tested 2009
  and 2010 AABs therefore share the same standalone flag.

## Candidate changes and data protection

- Watch vault and phone/watch pairing-key storage now use the IV provided by the Android
  Keystore cipher. Existing encryption envelope fields, key aliases, AAD, PIN hashing and
  phone backup format are compatible. No protocol encryption was removed.
- The watch uses one repository for foreground and background writes and checks that its
  encrypted file replacement completes. It reports a save failure in the generator and blocks
  repeated save taps during a write. PIN checks fail closed when the repository cannot load.
  An open vault reloads after a repository write even when its PIN preferences stay the same.
- The phone waits for an acknowledgement tied to the request and the expected result from
  each target. It preserves pending state and selections on failure and reports pairing,
  missing app, sync, and timeout recovery. Angular records the versions actually sent.
- A patched watch still responds to an older phone. A current phone requires the watch to
  echo the request identifier to confirm a change. Update both apps in the release test.
  Resetting phone-side trust allows a new exchange without erasing the watch vault.
- Existing emulator apps and pairing were preserved. Candidate emulator builds use a
  separate package and temporary QA signing certificate. Production IDs are checked
  separately. Test data was synthetic throughout.

## Candidate evidence

| Check                                          | Result                                                                                                                                                                                                                                                                                                                                                                                                                                                   |
| ---------------------------------------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Watch standalone on the large-round API 36 AVD | Fresh setup, PIN creation and confirmation, empty vault, generation and encrypted save worked with airplane mode enabled, Wi-Fi off, and Bluetooth disabled. The **Email** entry appeared as **Watch only**.                                                                                                                                                                                                                                             |
| Watch lock and details                         | The watch rejected a wrong PIN, accepted the configured PIN, and kept the saved entry. Reveal displayed **Hide password** and returned to **Show for 10 seconds**. Copy was tapped without capturing the clipboard value.                                                                                                                                                                                                                                |
| Watch restart, reboot and entry limit          | The watch reopened the locally stored entry after an in-place upgrade and a reboot. It accepted five watch-only entries alongside a synchronized entry, disabled generation at the local limit, and removed one synthetic local entry after confirmation.                                                                                                                                                                                                |
| Round-screen controls                          | At 227dp, scrolling exposed the actions used in the test flows. At a simulated 192dp with 115% font scaling, PIN unlock, opening an entry, reveal, and Back worked. The same large-round AVD was used with a temporary density override. Density and text size were restored. A separate small-round device and a screen-reader session were not tested.                                                                                                 |
| First sync and persistence                     | The paired debug phone sent the synthetic login and received confirmation. The first candidate stored it, but the open watch vault only showed it after reopening. This isolated the foreground refresh problem from Data Layer delivery.                                                                                                                                                                                                                |
| Foreground sync after refresh fix              | Updating the phone login and selecting **Update Watch** showed the new title and **Synced from phone** on the open release-equivalent watch. The original title was absent and **Email** remained.                                                                                                                                                                                                                                                       |
| Watch background, repeated sync and removal    | Removing the selected login updated the foreground watch. With the watch app on Home, sending again succeeded and the watch showed the login after opening and unlocking.                                                                                                                                                                                                                                                                                |
| Phone background                               | An immediate Home press during the clear attempt left the watch entry in place. Returning to the phone required unlocking its vault again. Completion during the transition to Home was not verified. The final foreground clear was confirmed on both devices.                                                                                                                                                                                          |
| Temporarily unavailable watch app              | With the isolated QA watch app disabled, the paired node stayed in the capability cache. Sending timed out with recovery guidance and the prior sync timestamp remained in place. Re-enabling the app allowed later sync.                                                                                                                                                                                                                                |
| Phone-side clear and PIN protection            | Clearing succeeded on acknowledgement and removed the synced login. The watch-only entry survived. Toggling the phone's optional PIN preference off still left the local entry behind the Watch PIN. The phone preference was restored.                                                                                                                                                                                                                  |
| Final release-equivalent pair                  | After installing the last QA-signed phone build, both devices showed the synchronized fixture. A foreground clear reported success on the phone and removed the synchronized fixture from the open watch. All four remaining watch-only entries stayed in the vault.                                                                                                                                                                                     |
| Kotlin unit tests and watch instrumentation    | 13 Kotlin unit tests passed. Three instrumented tests passed on the watch for Android Keystore saves, wrapped pairing keys and update/clear notifications.                                                                                                                                                                                                                                                                                               |
| Angular tests, lint and build                  | Three new Watch Vault tests passed. Lint, production build, static Wear quality checks and the three backup migration/export script tests passed. The production build reported existing style budget warnings. The final full Angular suite had six passes and two existing `App` failures from a missing `StorageEngine` test provider. The baseline also reproduced an intermittent memorable password length assertion that passed on the final run. |

The corrected APKs and AABs built with the production ID and the local QA certificate
`6699e262835ce354b39b879e7b2671d192e072be254d5a2d6731b65a6118d4c1`. Bundletool,
`apksigner`, AAB signing checks, and the repository's artifact gate passed. The final candidate
AAB retains code 2010 for local validation. Play requires an authorized unused code for a
new upload. No version was bumped.

| Production-ID candidate artifact | SHA-256                                                            |
| -------------------------------- | ------------------------------------------------------------------ |
| Phone release APK                | `a5a5a7b34cc373dc0d1b415b1d444614e1ce149ca1d96199d47e36a453b424fd` |
| Phone release AAB                | `70d8d7a0336873c6027a7e1ae4302f6e5da211a21fb3fc39126be3e2803188ab` |
| Wear release APK                 | `1ab4a72c1fe6d3e40c4da6e424352a85734e4e15087866294ae5561d23387093` |
| Wear release AAB                 | `ca091a829f0c7f09a27ff5192fd08d391f45470aebbad23cd9c8d0a2cf8789ce` |

The emulator pair used the isolated ID `com.actionanand.vaultnest.app.wearqa`, phone code 28
and Wear code 2010. The final phone and watch release-equivalent QA APK SHA-256 values are
`33b0e5940e6f1172cb5686943587e15f611919e2eff7db43981ab6971f936856` and
`2e9ce9c3b8904e8e31bbbfb64645264258810f0c1b518f362f77e2ea384c6d0d`.

## Evidence and next release

The watch protects app windows with `FLAG_SECURE`. Screenshot captures are masked by the OS.
Use the corresponding redacted accessibility labels and filtered Keystore log as evidence of
the app state. Local test evidence is under `tmp/wear-compliance/` in this checkout.

- `2009-open-phone-setup.txt` and `2009-companion.png`
- `2010-onboarding.txt`, `2010-save-stuck.txt`, and `2010-keystore-save-failure.txt`
- `fixed-offline-save.txt` and `fixed-watch-instrumentation.txt`
- `fixed-foreground-sync.txt`, `fixed-sync-remove.txt`, `fixed-sync-background.txt`, and
  `fixed-sync-clear.txt`
- `fixed-watch-reboot.txt`, `fixed-watch-capacity.txt`, and `fixed-192dp-large-text.txt`
- `fixed-release-phone-status.png`, `fixed-missing-watch-phone.txt`, and `fixed-clear-phone.txt`
- `fixed-final-release-clear-phone.png` and `fixed-final-watch-protected.png`
- `fixed-release-verification.txt`, `fixed-final-release-pair.txt`,
  `fixed-final-release-clear.txt`, and `source-files.sha256`

Use the [release validation runbook](WEAR_RELEASE_VALIDATION.md) for track replacement and
exact Play Console reviewer instructions. Play App Signing, physical watch models, the
affected track list, and the exact Play review environment require separate confirmation.
