# Watch Vault security model

## Assets and threat model

Watch Vault protects watch-generated passwords and a deliberately small offline copy of selected usernames and passwords against
casual access, lost-device browsing, database extraction, message tampering, and brute-force attempts
against the in-app PIN. It does not claim to withstand a fully compromised unlocked phone/watch OS,
root access with live Keystore use, screen observation while a password is revealed, or clipboard
collection by a compromised device.

## Transport and trust

Phone/watch messages use Google Play Services Wearable Data Layer, which is scoped to applications
signed/associated through the paired Android environment. Vault Nest adds application-layer
encryption:

- each device creates a P-256 ECDH key pair;
- private pairing keys are AES-GCM wrapped by non-exportable Android Keystore AES keys;
- public keys are exchanged over the paired, app-signature-scoped Data Layer. The phone accepts a
  reply only for the current request and an expected target node;
- pairing can complete before local PIN setup. Only the authenticated encrypted snapshot updates
  the phone's preference for a watch that has yet to create a PIN;
- ECDH output and ordered public keys are hashed with SHA-256 to derive a 256-bit transport key;
- sync and clear payloads use AES-256-GCM with the protocol path/version as authenticated data;
- unsupported versions, bad tags, corrupted ciphertext, duplicate IDs, and oversized payloads are
  rejected.

The phone's main vault key and master password are never sent to or copied onto the watch.
Each credential transfer includes its title and password. A username is included only with
explicit per-credential consent. Separate email, notes, and other phone fields are excluded.
The current pair uses wire version 3. The phone persists an increasing sequence before sending any
snapshot or clear. Pairing returns the watch's last reserved sequence so the phone can resume
after losing its local counter. The phone waits for a matching request ID, sequence, target node,
result, and count before reporting success. Play services queue results are recorded separately
from application acknowledgements.

The watch reserves the sequence durably before applying an authenticated operation and records
completion after storage succeeds. An older sequence cannot change the vault. The exact duplicate
of a completed operation is acknowledged without rewriting records. An interrupted operation can
resume with the same authenticated envelope. The ordering record contains identifiers, a digest
of the encrypted envelope, and completion state. It contains no credential values or private keys.
The phone retries the same encrypted envelope within the existing deadline. Snapshots and clears
remain user-initiated. A timeout leaves the operation pending on the phone.
If a watch disconnects mid-transfer, the phone leaves the snapshot pending for retry. A failed
operation can have been applied on some watches. It does not advance the phone's confirmed sync time.

## Watch storage and optional PIN

The combined local/synchronized JSON file is encrypted with AES-GCM using a watch-only,
non-exportable Android Keystore key. It is atomically replaced after complete validation. Each
record is marked `PHONE` or `WATCH`; legacy originless records migrate as `PHONE`. Phone sync and
phone clear operations affect only `PHONE` records. `WATCH` records never leave the watch. The Wear
app has no INTERNET permission and no cloud dependency.
Synced entries are read-only on the watch. A configured PIN is required for all watch-only
mutations. Rename keeps the stored password. Regeneration discards it only after explicit
replacement confirmation in the watch UI.

The phone preference only controls whether a watch without a PIN can open phone-origin records
without setting one up. It defaults to requiring a PIN. Watch-only passwords always require a PIN,
and the first local save requires PIN setup if needed. Once a watch PIN exists, phone sync cannot
remove or disable it. The watch creates and verifies the 4–6 digit PIN locally. Verification uses
PBKDF2-HMAC-SHA256 with a random 128-bit salt, 210,000 iterations, a
256-bit result, and constant-time comparison. Five failed attempts start a 30-second delay;
additional failures progressively increase the delay up to one hour. The app does not wipe after a
small number of mistakes.

The PIN is an application access gate; encrypted storage is independently protected by Android
Keystore and the device lock. It is not accurate to claim that the short PIN alone provides 256-bit
security.

A watch without a PIN can show only phone-origin records if the phone permits it. If the watch
finds local records without a PIN, it prompts for setup before displaying them. Local storage has
five watch-only slots and fifteen phone-origin slots. Watch-only passwords are excluded from phone
backups and phone sync. Uninstallation, clearing app data or a factory reset deletes them.

## Visibility, clipboard, and lifecycle

- `FLAG_SECURE` blocks normal screenshots and recent-app previews.
- Passwords are hidden by default and automatically hidden after ten seconds.
- Leaving the app locks it immediately and discards reveal state when PIN mode is enabled. Without
  PIN mode, passwords remain hidden by default and reveal state is still discarded with the screen.
- Clipboard content is marked sensitive where Wear OS supports it. Clipboard clearing is best effort,
  so users should prefer viewing and clear the clipboard through the OS when required.
- Code never logs plaintext credentials, payloads, encryption keys, or PINs.

## Lost devices and reset

If the watch is lost, use the phone's **Clear Watch Vault** while it is still reachable, and revoke or
wipe the watch through the device-management controls. A disconnected lost watch retains its encrypted
offline vault; changing the original phone password does not remotely erase it.

If the phone is lost, the watch remains usable offline. A configured Watch PIN is still required.

Local **Erase Watch Vault** deletes records, PIN state, pinned phone keys, wrapped ECDH material, and
watch Keystore aliases. Phone-side **Reset phone-side trust** removes phone pairing material and
keeps the previous sync targets so an offline watch is still accounted for. A new pairing exchange
can reestablish trust without erasing the watch vault.

Phone-side **Clear Watch Vault** intentionally deletes synchronized `PHONE` records only. It cannot
erase watch-created records; those require local confirmation or **Erase Watch Vault**.

**Forget offline watches** removes explicitly confirmed unavailable devices from this phone's
future sync and clear targets. Their existing watch copies remain. The phone rechecks the exact
offline set at confirmation, so reconnecting a target cancels the stale confirmation. A normal
trust reset keeps the target and exclusion lists and the outgoing sequence.
