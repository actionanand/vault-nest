# Vault Nest for Wear OS

Vault Nest Wear is a standalone, native Kotlin password vault under `wear/`. It works without a
phone, account, internet connection, or cloud service. A user can create a Watch PIN, generate a
password, store it with a preset label, reveal or copy it, and delete it entirely on the watch.

The Android app remains an optional companion. It can synchronize a small user-selected set of
credentials over the Wearable Data Layer, but a missing or disconnected phone never blocks the
watch-only workflow.

## First launch and local workflow

1. Launch Vault Nest on the watch.
2. Choose **Set up on this watch**.
3. Create and confirm a 4–6 digit Watch PIN.
4. Choose **Generate password**, then tap **Email**, **Wi-Fi**, or **Work** to save.
   To enter a label of up to 24 characters, choose **Custom label** and **Save on watch**.
   Use **Preview password** to see or regenerate the password before saving.
5. At the first save, read the storage notice and choose **Save this password**. Find the same
   information later under **Watch-only storage**.
6. Open the saved entry to reveal it for ten seconds, copy it, rename it, or delete it after
   confirmation. **Regenerate password → Replace password** saves a new password under the
   same label after confirmation. The old password is discarded.

First launch deliberately exposes no phone-dependent route. Optional synchronization is configured
from the Android application after the independent watch vault is already usable.
You can keep creating watch-only passwords after syncing. Synced credentials are read-only on
the watch. Edit or remove them from the Android vault.

## Entry limits and ownership

Both capacities are configured in `src/environments/watch-vault.environment.ts`:

- `WATCH_VAULT_MAX_ENTRIES` limits credentials synchronized from the phone to 15.
- `WATCH_VAULT_MAX_LOCAL_ENTRIES` limits passwords created on the watch to 5.
- Each watch can store up to 20 entries under the current configuration.

Wear records carry an origin of `PHONE` or `WATCH`. Records written by older releases have no
origin and migrate to `PHONE`. A phone synchronization replaces only `PHONE` records. Phone-side
**Clear Watch Vault** clears only synchronized records. Watch-created passwords always require a
Watch PIN and remain on the watch. Uninstalling Vault Nest, clearing app data, or factory resetting
the watch permanently deletes them. Android backup and sync cover phone data only.

## Optional phone synchronization

1. In the Android app, open **Settings → Wear OS** and enable integration.
2. Open a credential and choose **Send to Watch**. Pick **Password only** or **Username and
   password** if it has a username. A credential without a username sends its password directly.
   The title identifies the entry on the watch. Separate email, notes, and other fields stay on
   the phone.
3. In **Watch Vault**, new selections default to **Password only**. Turn on **Include username**
   for individual credentials and choose **Sync to Watch**. Turn it off and sync again to remove
   a previously shared username. Existing selections from earlier builds default to password
   only on the next sync.
4. After an edit, open **Watch Vault** and sync the updated selection. Remove a selected item
   to remove its watch copy. If the watch was unavailable, reopen **Watch Vault** after reconnecting
   and choose **Sync to Watch** even when the selection is empty.
5. Use **Clear Watch Vault** to remove synchronized copies from the current target watches.
   It takes effect on the phone selection after those watches confirm.
6. When a lost or replaced device will never reconnect, use **Forget offline watches** and
   confirm the offline set. This lets the phone continue with its remaining targets and future
   replacements. Existing copies on forgotten watches stay on those watches.

Phone and Wear use application ID `com.actionanand.vaultnest.app` and the same signing identity,
which the Wearable Data Layer requires. Transport payloads are additionally encrypted. The phone
marks a change as synced only after each targeted watch confirms storing it. Offline targets keep
the operation pending. A Watch PIN created on a watch remains enabled when the phone preference
is turned off. Use the corrected pair for testing. Sync is optional and the Wear manifest declares
`com.google.android.wearable.standalone=true`.

## Build, version, and artifacts

The independent `.github/workflows/build-wear.yml` workflow runs for `main-wear` and by manual
dispatch. It reads the Android semantic base from `android-version.json` and Wear revision/code
from `wear-version.json`. The checked-in Android version is `1.0.22` at code 28. Wear is
`1.0.22-wear.1` at code 2010. The two branch workflows increment their own version codes.
Confirm that the next expected codes 29 and 2011 are unused in Play Console before uploading.

The workflow validates Play-quality contracts, runs unit tests, builds debug/release APKs and a
release AAB, verifies the final AAB manifest, verifies signatures, and writes only to
`releases/wear/`. The artifact gate requires `standalone=true`, target API 36, the expected package,
the Wear hardware feature, matching 64-bit ABIs, and no compiled first-launch action that sends the
reviewer to a phone. Android and Wear workflows do not delete or stage each other's artifacts.

Required repository secrets are `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and
`KEY_PASSWORD`.

## Play quality contract

- Scrollable screens use Wear position indicators. The welcome screen centers the brand and
  setup button inside the round display and scrolls as needed at larger text sizes (`WO-V8`).
- Activity, Compose, launcher, and splash surfaces are true black (`WO-V13`).
- AndroidX SplashScreen displays the 48dp Vault Nest mark (`WO-V15`).
- Controls are at least 48dp, text remains readable, and round-screen padding is shared.
- Credential details support swipe-to-dismiss and a visible Back action.
- PIN hashing and vault file access run off the UI thread; operational failures are recoverable.
- The full core workflow works with the phone unavailable. WO-P5 applies to non-standalone apps.

Before release, manually validate first launch, PIN setup/unlock, generation, persistence across an
app restart, reveal/copy/delete, scrolling, and temporary phone loss on 192dp and 227dp round Wear
OS 3+ devices, including large fonts.

## Play submission

Confirm affected versions against the Play Console rejection. Replace rejected artifacts on each
affected Wear OS track. Follow the [Wear release validation runbook](WEAR_RELEASE_VALIDATION.md)
for track and reviewer instructions. Suggested listing text follows.

> Vault Nest works independently on your Wear OS watch. Create a Watch PIN, generate and securely
> store passwords locally, or optionally synchronize selected credentials from the Vault Nest
> Android app.

The reviewer path is launch → **Set up on this watch** → create PIN → **Generate password** →
tap **Email** → confirm the first-save notice → open → reveal or copy → delete.

State in Play Console **App access** that standalone setup uses a PIN created during review.
The repository archives for Wear codes 2009 and 2010 both declare standalone and target API 36.
Version 2009 still exposed a companion setup route. Version 2010 removed that route, but its
Android Keystore configuration prevented saving a generated password. See the
[compliance investigation](WEAR_COMPLIANCE_REPORT.md) for the reproduction and release evidence.

Official references: [Wear OS app quality](https://developer.android.com/docs/quality-guidelines/wear-app-quality),
[Wear scrolling surfaces](https://developer.android.com/design/ui/wear/guides/surfaces/apps), and
[standalone Wear apps](https://developer.android.com/training/wearables/apps/standalone-apps).

## Limitations

- Local creation generates passwords with three presets and an optional custom label.
- Phone sync is user-initiated. The first official pair uses request-correlated Data Layer
  messages at wire version 3.
- Reachability and acknowledgement checks cover known targets. Multi-watch behaviour still
  needs testing on more than one paired watch, including permanently unpaired targets.
- Clipboard clearing is best effort across Wear OS versions.
