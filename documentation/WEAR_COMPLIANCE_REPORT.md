# Vault Nest Wear OS 1.0.22 release validation

## Current release-blocker work based on 4a27428

Reviewed checkout `4a27428` on `fix/wear-compliance-validation`. The Android app remains
28 / `1.0.22` and Wear remains 2010 / `1.0.22-wear.1`. The local changes use wire version 3
and the existing release version files and CI workflows. The artifacts were signed locally for
verification. They are not Play-delivered builds.

The hybrid vault has independent limits of 15 read-only phone credentials and five watch-only
passwords, for a total of 20. Phone sharing supports a password alone or with its username.
Watch-only passwords remain PIN-protected and can be generated, saved under a preset or custom
label, renamed, regenerated with confirmation, revealed, copied, and deleted with confirmation.
The first-save storage notice explains permanent loss on uninstall, app data clear, or factory
reset and remains accessible afterwards. There is no automatic backup or reverse synchronization
for watch-only records.

### Transfer diagnosis

The earlier checkout reported both pairing and acknowledgement timeouts. Instrumenting the
reviewed transport without changing its wire behavior verified a 15-entry transfer with a
3,116-byte encrypted snapshot through discovery, pairing, encryption, queueing, decryption,
persistence and the final acknowledgement. The same run confirmed 1, 5 and 10 entries. This
rules out a fixed 15-entry or 3 KB limit.

The post-restart failure reproduced at the transport boundary. Capability discovery returned
one reachable node, and Play services accepted three encrypted sends followed by four small
pairing sends on a manual retry. The watch listener received none of them. ADB showed the
pairing assistant's phone forward from host TCP 55926 to guest TCP 5601, with the watch's
TCP 5601 reverse missing. Restoring that reverse to TCP 55926 without unpairing recovered
pairing and a 15-entry sync. The app did not need a larger payload budget or timeout.
[Android Studio Wear pairing bridge](https://android.googlesource.com/platform/tools/adt/idea/+/82f891785736402ce09c27e7df929d7bda43aff0/wear-pairing/src/com/android/tools/idea/wearpairing/WearPairingManager.kt)

Both endpoints now observe the asynchronous send results. Debug logs contain stage names,
counts, sizes and failure types or status codes. They contain no payloads, passwords, keys, or
node IDs. The phone retries queueing within the existing deadlines and reserves a durable
sequence before transmission. The watch checks the sequence before writing and acknowledges an
exact duplicate after confirmed persistence without rewriting the vault. Clear follows the
same ordering as snapshots. The confirmed time only changes after all targeted watches reply.
[Google Play services MessageClient](https://developers.google.com/android/reference/com/google/android/gms/wearable/MessageClient)

**Forget offline watches** requires acknowledgment that existing copies remain on the absent
devices. It rechecks the previously shown offline set before changing the phone's target list.
Temporary disconnection still leaves the operation pending. Trust reset keeps the target list,
exclusions, and outgoing sequence. Backgrounding immediately masks the detail and generator
preview, independently of the optional PIN. Regeneration explains that it changes only the
saved watch copy.

### Current build evidence

The API 36 Pixel 8 and Wear OS Large Round AVDs ran same-signature isolated debug QA apps
with redacted stage logging. The production-scope APKs and AABs were separately inspected.
The current evidence and redacted logs are in `tmp/wear-compliance/blocker/current/`.
The baseline transport trace is in its sibling `trace/` directory.

- **PASS** 23 Angular tests, 15 Kotlin JVM tests, 10 Wear instrumentation tests, and three
  backup and migration tests. Angular lint, the production web build, the Wear quality contract
  checks and `git diff --check` passed. The web build reported stylesheet budget warnings.
- **PASS** The signed APKs and AABs match package `com.actionanand.vaultnest.app`, target API
  36 and use the same QA certificate. Bundletool accepted both bundles. Wear declares
  `standalone=true`, declares the watch feature, preserves ARM64 and x86-64, and excludes
  the screenshot and instrumentation code and data. The final checksums are in
  `tmp/wear-compliance/blocker/current/release.sha256`.
- **PASS** The phone UI confirmed 1, 5, 10 and 15 entries. The watch UI showed 15 synced
  plus 5 local entries. A second 15-entry synchronization passed with the watch activity
  backgrounded. A third passed after both emulators rebooted and the ADB bridge was restored.
- **FAIL reproduced** Immediately after that reboot, before restoring the bridge, the watch
  received neither the encrypted snapshot nor a fresh pairing request. The phone reported an
  unconfirmed operation. Restoring the missing emulator mapping recovered the same transfer.
- **PASS** Editing and removing a synchronized credential on the phone updated the live watch
  to the new title and then to 14 synced. Re-adding a selection and clearing all 15 left the
  watch at zero synced and five watch-only passwords. Relaunch still required the Watch PIN.
  The preceding phone trust reset and re-pairing also retained the five watch-only records.
- **PASS** With the isolated watch endpoint disabled and its radios off, removing the last
  selection left an empty snapshot pending. The confirmed time stayed fixed through the
  failure and phone process restart. Enabling the endpoint and reconnecting allowed the
  empty snapshot to complete. The five local records remained.
- **PASS** A synthetic previously targeted orphan blocked the existing reachable test watch.
  Confirming **Forget offline watches** through the disclosure unblocked a live transfer to
  the reachable watch. Testing with a second physical watch or a newly paired replacement
  was **NOT TESTED**.
- **PASS** Repository instrumentation verified that duplicate operations do not write again,
  delayed snapshots cannot undo a newer clear after a restart, and the same interrupted
  operation can resume. The test compares the watch-only records across clears.
- **PASS** A separately identified paired QA app accepted a real phone snapshot with the
  PIN preference off. A password revealed in its detail screen was already masked upon
  return from Home at the first inspection, 6.57 seconds after the reveal. Leaving the detail
  open separately retained the ten-second timeout.
- **PASS** A fresh isolated install completed its first launch, PIN creation and confirmation,
  password generation, first-save notice, reveal, copy action, lock on Home, PIN unlock, rename
  and confirmed regeneration with Wi-Fi and Bluetooth off. After an emulator reboot, both radios
  were still off, the PIN gate appeared, and the renamed entry reopened. Confirmed deletion
  returned the local vault to 0 / 5. The same installation was used when resuming after emulator
  input retries. The copy action was exercised without reading the clipboard contents.

The current Play Store screenshots were retained because their frames contain neither the
regenerate confirmation nor the offline-watch recovery dialog. The newly built
`screenshotQa` APK has its own package and no Wear Data Layer listener.

**NOT TESTED** Play-delivered binaries, mixed wire-version operation, and current-build
comparative performance profiling. Timing and memory figures in the historical sections apply
only to the earlier emulator build and test conditions.

### Historical results and production gate

The current local paired and standalone release-blocker checks passed. Google Play production
submission remains **NO-GO** until the latest rejection's artifact and tracks are confirmed,
unused CI release codes are authorized, and both apps are installed from an authorized Play test
track and retested. The sections below record earlier candidates and their test results.

---

## Historical release decision before 4a27428

**Hold Play submission.** The repository identifies Wear code 2009 as previously rejected. The
latest rejection's artifact code and affected tracks still need confirmation in Play Console.
Before submitting, verify unused release codes, install both apps from authorized Play test
tracks, and repeat the standalone and paired checks. Vault Nest Wear has never been publicly
released through Google Play.

The earlier working branch `fix/wear-compliance-validation` started at `8da758a`.
Those changes were reviewed at `4a27428`. The Android version was 28 / `1.0.22`. The Wear variant was
2010 / `1.0.22-wear.1`.
The workflows maintain independent counters. The next expected codes are 29 and 2011 if unused.

## What changed

- The first watch screen keeps the mark and setup action inside the round display. The splash
  displays the brand artwork directly, and the launcher has extra space for the adaptive mask.
  The phone's unlock card centers its logo and app name.
- Watch generation uses three one-tap labels (Email, Wi-Fi, Work). Custom labels are limited to
  24 characters. The first save warns that uninstalling the app, clearing its data, or factory
  resetting the watch permanently deletes watch-only passwords. **Watch-only storage** reopens
  that information without a recurring save prompt.
- Android sends a credential's title and password by default. Users can include the username
  per credential. Separate email, notes, and other phone fields are excluded. A later
  password-only sync removes a previously shared username. The watch displays the username
  only when available.
- The independent limits are 15 synchronized credentials and five watch-only passwords, for 20
  total. Watch-only entries require a PIN, stay local, and have no backup or reverse sync.
  Phone removal and clear affect only phone-origin entries.
- Phone-origin records are read-only on the watch. Watch-only records can be renamed and
  regenerated. Replacing a password requires confirmation. Reveal is temporary and deletion
  requires a second tap.
- Sync and clear wait for a request-correlated acknowledgement from every known target. The phone
  retains pending last-item removals across restart and does not advance the confirmed time on
  failure. A locked or loading vault cannot emit an empty snapshot for a nonempty selection.
  Real two-watch behavior and recovery after a watch is permanently unpaired still
  require device testing. An unreachable known target keeps the operation pending.
- Identical snapshots and clears of an already empty phone partition skip encrypted file writes.
  Pairing with the same phone key skips preference rewrites. The watch uses its stored public
  key for pairing, without unwrapping its private key until decryption is needed.

## Evidence

The test pair uses a Pixel 8 and Wear OS Large Round, both API 36, with synthetic data and an
isolated application ID. The baseline reproduced a PIN-less watch-only save and a failed
last-item removal that disabled retry. On upgrade the legacy watch-only entry required a new PIN
before display. The corrected phone persisted the failed last-item removal, then confirmed the
empty snapshot after restart and reconnect. See the
[release runbook](WEAR_RELEASE_VALIDATION.md) for the paired test matrix and reviewer steps.

Angular tests passed (22), including 14 Watch Vault service tests. The production web build and
lint passed. Some Angular component styles exceed the warning budget. Kotlin unit tests passed
(15) and the backup and migration tests passed (3). The final Wear repository instrumentation
suite passed (8), including the unchanged snapshot regression. These suites reported no skips.
Detailed local evidence is under `tmp/wear-compliance/final/`.

The production application ID is `com.actionanand.vaultnest.app`. Both production manifests
target API 36. The Wear bundle declares the watch feature and `standalone=true`, includes
ARM64 and x86-64, requests no internet permission, and excludes screenshot and test fixtures.
Local artifacts use the same test certificate on both apps. Play's app-signing certificate
must be checked on the delivered APKs. The upload signing identity is distinct from that
delivery check.

The screenshot collection has original native PNGs, a manifest and a local gallery at
`tmp/wear-compliance/screenshots/`. Protected watch screens use a separate debug fixture and
synthetic data. Production capture protection remains active. See
[screenshot generation and Play requirements](WEAR_SCREENSHOTS.md).

## Build files and review

Local APKs and AABs are in `tmp/wear-compliance/final/artifacts/`. Match the four
`*-release.apk` and `*-release.aab` files to the hashes in
`tmp/wear-compliance/final/release.sha256`. The adjacent `*-qa-*` and
`wear-screenshot-qa.apk` builds are emulator fixtures. Uploading requires builds signed with
the authorized upload key and unused release codes. The required production package and
delivered app-signing identities are checked again on the Play test tracks.

| Area                                                    | Files to review                                                                                                                      |
| ------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------ |
| Android selection, PIN preference, and status           | `watch-vault.service.ts`, `watch-vault-selection.store.ts`, `vault.store.ts`, Watch Vault and Settings components                    |
| Per-credential sharing and unlock layout                | Credential Details component, `auth.scss`, vault preferences and backup serialization                                                |
| Paired message transport and scoped credential transfer | `scripts/android/WatchVaultPlugin.java.template`, `WatchVaultListenerService.kt`, `ProtocolSecurity.kt`, Wear manifest               |
| Wear protection, independent limits, and local editor   | `WatchVaultRepository.kt`, `MainActivity.kt`, `watch-vault.environment.ts`, Wear Gradle build and splash resources                   |
| Regression coverage and screenshots                     | Angular service and component specs, Wear unit and repository tests, screenshot build type, capture and release verification scripts |

Suggested commit message `Finalize standalone and paired Wear Vault for 1.0.22`.
The audit leaves the source changes in the working tree on the existing branch.

## Emulator observations

The 227dp setup screen keeps the entire logo and button inside the round display. A density
override on the same AVD simulated 192dp at default text and at 1.15× font scale. The setup
button was reachable and opened the PIN screen. The density and font were restored.

ADB sampled a cold start into the PIN screen with five watch-only records on the 227dp API 36
QA watch. Three `am start -W` totals were 568, 529 and 495 ms (median 529 ms). PSS was
63,808 kB on the foreground PIN screen and 62,102 kB five seconds after Home. Both sampled
`top` readings were 0.0% CPU, with process CPU time advancing from 2.13 to 2.22 seconds across
the sampling interval. No foreground service was listed for the app in the background sample.
These are emulator measurements on the candidate before the final unchanged-snapshot write
fix. They do not quantify physical watch battery use or unloaded-to-full speedups.

| Acceptance scenario                                      | Result     | Evidence                                                                                                                                                                |
| -------------------------------------------------------- | ---------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Five local passwords including one custom label          | PASS       | Paired watch QA app showed `5 / 5 watch only` and disabled generation.                                                                                                  |
| One-time disclosure and later one-tap saves              | PASS       | Verified the warning during the first new save and subsequent presets without it.                                                                                       |
| Watch-only rename and confirmed regeneration             | PASS       | The watch showed the updated label and confirmed saving a replacement. Repository tests check that phone-origin records cannot be edited or deleted locally.            |
| Temporary reveal                                         | PASS       | The running watch switched to the reveal state and returned to the masked state after the timer.                                                                        |
| Android sharing options                                  | PASS       | Paired run showed a supplied username, then removed it after a password-only transfer. Separate email and notes did not appear.                                         |
| Pending final removal across restart                     | PASS       | Earlier candidate kept retry enabled and removed the final synchronized item after reconnect.                                                                           |
| Full capacity and ownership at the repository boundary   | PASS       | Instrumentation exercised 15 synchronized and five watch-only records together, rejection of over-capacity writes, and preservation of watch-only records during clear. |
| Full 15-entry transfer on the paired emulators           | FAIL       | The phone selected 15 and found the compatible watch, but timed out on pairing or storage acknowledgement. The confirmed time did not advance.                          |
| Repeated full sync in the background and clear of all 15 | NOT TESTED | The paired emulator vault did not reach a confirmed full transfer. Repository tests cover repeat and clear semantics.                                                   |
| Round onboarding                                         | PASS       | 227dp native and simulated 192dp with enlarged text.                                                                                                                    |
| Fresh standalone setup with both radios off              | NOT TESTED | The fixture reached PIN setup with both radios off. The automated flow did not complete PIN confirmation.                                                               |
| Complete TalkBack and physical small-watch coverage      | NOT TESTED | The available watch was the large round AVD.                                                                                                                            |
| Physical battery and thermals                            | NOT TESTED | ADB provided emulator timing, memory, and CPU samples.                                                                                                                  |
| Multiple simultaneous physical watches                   | NOT TESTED | The available setup had one paired watch.                                                                                                                               |
| Play-installed validation                                | NOT TESTED | The test APKs were locally signed and installed through ADB.                                                                                                            |

Local release readiness is **NO-GO** until the full paired transfer and the repeat/clear
journey are confirmed. The diagnostic build observed small pairing requests reaching the
watch during a failed attempt. It did not observe a subsequent sync message in that run.
Restarting both AVDs and testing the Data Layer request variant did not establish a reliable
transfer. The final build uses the message transport that passed the individual credential
and pending-removal exercises. No diagnostic build or logging ships in the release artifacts.

## Previous investigation through code 2010

The following records describe the earlier investigation and candidate. Refer to the sections
above for the current release decision and version.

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

The historical investigation used `fix/wear-compliance-validation` starting at
`f11a03e927136a2c0e3d4d359549c1becce56674`. Its original candidate changes were uncommitted
at the time. The checkout was clean before that investigation. Read-only public GitHub branch verification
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
