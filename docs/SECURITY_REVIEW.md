# Security review (initial, not an independent audit)
Preserve pinned mutual TLS, Android Keystore identity, HFC1 pairing and authenticated backup. Existing direct reachability and background lifecycle constraints remain. PR #11 rejects conflicting duplicate message IDs. Retry batch checks current pairing and uses bounded automatic retries; unlink during an existing in-flight transfer remains a review item. Account membership and server authorization are not yet enforced by offline manual pairing; do not claim membership restrictions until implementation and tests. Plan threat model for registration, revocation, groups, message/file limits, backup/restore, local encryption, metadata leakage and denial of service. No production certification claimed.

- Local session/verification modules now enforce membership status, rotation, revocation, one-time bounded verification and generic failure. Challenge/rate state is process-local; production needs distributed enforcement, trusted provider/IP binding, secure API session/phone contract and review. Manual offline pairing remains distinct from membership enforcement.
- File extension uses bounded payload, safe display name, SHA-256 integrity and explicit export. No automatic execution. HFB2 header authenticated as AAD; HFB1 read behavior preserved. Integrated Android tests and independent review pending; no claim of malware detection or production E2EE certification.

- Device registration uses expiring, session-bound, single-use nonce with signature proof; real backend adapter rejects non-P256 and malformed or noncanonical SPKI. Android signs only its domain-separated proof, keeps existing Keystore private key, and never exposes it. Publication remains explicit; selected-number lookup limits are local per-account budgets, distributed IP throttling and HTTP/API integration remain pending. No production security certification.

- Local JSON boundary now rejects duplicate/unknown fields, noncanonical base64url, malformed/oversized and nonfinite JSON, and invalid bearer sessions. Real signature tests passed in backend CI; Android registration is required before publication on the development branch, no insecure fallback. Still no deployed HTTPS service, distributed limits or physical acceptance.

- Account API requires valid invitation for new membership and returns no bearer tokens on pending registration. Refresh compares submitted existing verified number with stored keyed phone digest before token rotation; no raw number retained in membership DB. No live SMS/HTTP adapter enabled; production abuse limits, admin authorization and actual-device testing remain gates.

- Real Android Keystore proof regression test passed on #93 following helper fix. Call mute and per-chat notification mute merged; physical testing and independent audit pending.

- Voice notes use explicit foreground recording and direct authenticated file transport, anonymous private temporary descriptors, no implicit capture or playback. Hard duration and file size bounds. Physical lifecycle/audio testing pending.
- Group roster signature binds owner SPKI, UUID, revision and members; verification requires separately trusted owner pin, checks canonical representation and P-256, rejects rollback and equivocation. Immutable verified snapshot; no group content transport yet. Offline revocation limitations documented.

- Durable group store retains signed roster, tombstones, gap witnesses and explicit acceptance; conflicts/overflow fail closed. Group packet binds exact roster digest and both authenticated TLS peers. No live group wire operation or independent protocol review yet.
- Picker and permission callbacks bind to original peer pin or pending incoming call identity, avoiding fallback to a newly selected/replacement peer. Tests pending.

- Group delivery foundation enforces current roster in the same transaction, exact message deduplication, distinct authenticated recipient ACK digest, bounded queue, no stale retargeting. Future socket write still requires concurrent roster/peer revalidation.
- Large file manifest/chunks bind both pins, bounded lengths, precommitted part and whole-file SHA-256; receive staging needs exact explicit acceptance, quota and full verification before export. Logical quota is not secure erasure. No network or automatic execution, no new permissions. CI and independent protocol review pending.

- Group wire ACK follows successful durable commit; negotiated version before sending any content, no fallback. Must integrate only into pinned TLS and revalidate pairing/roster immediately before writes.
- Outgoing file snapshots use bounded transactional staging, distinct authenticated recipient acceptance and exact chunk digest ACK, full completion ACK before releasing parts. Logical quotas and tombstones, no secure-erasure claim. Actual transport and independent review pending.

- Staged group/file direct runtimes use distinct negotiated HFC1 operations 4/5 with existing certificate pin checks, re-resolve linked identity and validate current state, no fallback or relay. Group invitation/update sharing is explicit, manual; revocation not instantaneous. File acceptance is explicit; pause between bounded requests; no remote deletion guarantee. Combined runtime needs exact-head build/loopback/emulator, independent protocol and physical review. Local logical quotas do not guarantee secure erasure.

- LocalRecordCipher AES-GCM added for large file manifests/chunks, with domain-separated AAD and device-bound key. DB v2 migration is transactional and reads never fall back to plaintext. No full-database encryption or secure-erasure guarantee: SQLite metadata, prior journals/pages, exported copies remain outside protection. Review key loss/recovery, migration on low storage and receiving-side tests before acceptance.

- Chat v10 uses LocalRecordCipher for original messages, edit bodies and drafts. AAD scopes original payloads to direction/peer/ID/kind; original plaintext retained only in protected rows for digest and replay validation. Search scans decrypted text without persistent plaintext index. No claim of protection against an unlocked process, full metadata confidentiality, rollback attacks or secure deletion of old storage. Migration and key-loss acceptance pending; prior app/system backups must not be restored as raw database copies.

## Screen sharing boundary
Dedicated pinned mTLS operation; selected peer and one-use OS consent bound in process memory; authenticated receiver must explicitly accept before projection starts. Nonexported nonsticky service with mediaProjection type, visible stop notification, no audio capture/recording, no FLAG_SECURE bypass or virtual display secure flag. Frame sizes/dimensions and sequence ACK checked; memory-only latest frame; revoke, screen off, device/app lock, account/pairing invalidation and disconnect stop the lease. Android lifecycle, FGS permission and OEM behavior must be verified on API 26–35+ hardware before acceptance; no group share or independent audit claimed.

- Screen-share stop atomically cancels matching pending consent as well as active lease; service invalidates running ID before release, unique session-specific stop intents, immediate screen-off callback with interactive/keyguard fallback. No claim of Android timing acceptance or zero already-in-flight frames.

- Backup UI uses process-local one-use operation tickets, rejects stale/duplicate picker and OAuth callbacks, rechecks password before crypto, binds category and direction, and clears secret fields on cancellation. No saved-state password or access token. Android activity-result/OAuth lifecycle acceptance still pending.

- Screen viewer observes atomic lease-bound frame snapshot; stale publishers cannot affect new accepted share. Large-file raw export verifies reviewed complete bytes before opening destination; no atomic provider replacement guarantee. Picker callback requires process-local outstanding selection. Android validation still pending.

- Recheck exact pending original and current authorization immediately before writes, require canonical inbound UUID and linked identity inside original receive transaction; large-file commands recheck after negotiation and before durable receive. Bytes already in flight cannot be revoked; existing direct TLS unchanged.

- Session refresh uses exact encrypted-session compare-and-set; stale failures cannot remove new sessions. Checked local logout persistence precedes network; remote revocation still depends on service reachability. Disk failure reported separately. Device/process-death tests pending.

- Direct video capture now uses generation-checked latest-only slot and socket/revision-bound preview/failure/quality callbacks, with revision invalidation on background/release. No claim of revoking already in-flight video frames. Android camera hardware acceptance pending.

- Group camera publication, removal and shutdown use a shared state lock, with authorization checks outside it; no camera control packets on audio-only links, explicit camera re-enable after all peers disconnect. Physical media acceptance remains required.

- Own-profile avatar is an optional bounded preset, not an uploaded photo or external link. Same authenticated account scope/revision/transaction and default legacy response shape. No exposure through directory or access to another member’s avatar. Full API integration review pending.

- Staging output now latches bounded write/flush failures before publication; explicit length and EOF checked on external copy. Legacy ciphertext payload rejects non-progressing bulk reads. External provider errors may still leave partial destination bytes; no atomic replacement claim.

- Backup mutable recovery phrases are wiped even if the owning coroutine scope is cancelled before dispatch; disposal clears input fields and invalidates operation ticket. Immutable strings and already-committed blocking operations cannot be retroactively erased/rolled back.

- HFB5/6 import rejects conflicting tombstones/newer mutations targeting live pending local work. No silent deletion or replacement of such queue entries; old formats retain prior semantics. Android transaction regression pending.

- HFLA archive restore/re-export requires exact stored part cardinality in addition to authenticated manifest and every part/whole-file digest. Existing extraneous local rows are rejected, not silently copied or ignored.

- Voice note draft and explicit send copy have separate mutable buffer lifetimes; discarded draft and send scratch are overwritten where controlled, stale released audio callbacks ignored. No promise of full JVM/provider memory erasure.

- Drive archive object names and limits are fixed, not supplied by users; appData scope only. Validate returned object names/IDs and resumable upload origin/path. No token logged or new external scope requested.

- Drive ciphertext downloads use a per-target maximum even without Content-Length, verify declared length/EOF before transactional import completion, and reject non-progressing or out-of-contract input. No proof of external provider availability.


- Group local retention uses per-message metadata and no new wire operation or cryptographic primitive. Outgoing messages remain until all original recipient ACKs; incoming deadlines are local. Expiry and tombstone insertion occur in one SQLite transaction; a 10,000-entry replay-witness cap stops deletion instead of evicting witnesses, and each maintenance pass deletes at most 25 rows. Tombstones bind group/sender/message ID/revision/body digest, with the digest encrypted by the device-bound LocalRecordCipher and bound as authenticated associated data, so exact expired replay is ignored and conflicting ID reuse is rejected. Tombstones and settings are not exported in group archives; archive copies and other members' copies are explicitly outside the local-deletion guarantee. Android transaction/migration and physical tests remain pending.


- HFGA archive parsing now bounds fixed ASCII pins/UUIDs/call tokens before allocation, rejects malformed UTF-8 with a strict decoder, and clears temporary encoded/decoded byte and char buffers. Invalid output strings clear temporary bytes before throwing. Existing v1/v2 wire bytes remain unchanged. Store regressions cover encrypted archive title/body/call data, AEAD tampering, wrong device key, transaction rollback and idempotent restore; authored, not executed.
- HFLA archive parsing now validates fixed endpoint-pin length and ASCII before allocating strings; manifest, endpoint binding, per-section binding and digest scratch arrays are cleared on completion/failure. Added a 129-chunk boundary regression and oversized authenticated-header test source; not executed. These are code-level mitigations, not an independent security audit or Android/device validation.
