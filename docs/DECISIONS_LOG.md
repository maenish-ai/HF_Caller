# HF_Caller — Architecture Decisions Log

## ADR-001 — Direct peer-to-peer content transport
**Decision:** Messages, images and audio travel directly between paired devices over TCP 41693 and mutual TLS.  
**Reason:** Keep private communication content out of the account/directory service.  
**Consequence:** Cross-network connectivity requires a reachable host and suitable network configuration. No TURN or cloud relay is implied.

## ADR-002 — HFC1 manual pairing remains supported
**Decision:** Keep HFC1 invitation exchange as a first-class fallback.  
**Reason:** Account discovery must not be the only way to pair devices and should not break existing trust relationships.  
**Consequence:** Device identity and certificate fingerprints remain security-critical.

## ADR-003 — Account service handles metadata only
**Decision:** The service may process SMS verification, selected-number lookup and user-confirmed device endpoint metadata only.  
**Reason:** Separate account coordination from private content.  
**Consequence:** Never send messages, images, audio, backups, recovery phrases, private keys, OAuth tokens or the full address book.

## ADR-004 — Device publication is explicit
**Decision:** A user must enter a host and press Publish; unpublish is also an explicit action.  
**Reason:** A private LAN address is not automatically internet-reachable and the app cannot safely infer a public endpoint or open router ports.  
**Consequence:** The UI warns about network reachability and displays the server lease expiry.

## ADR-005 — SMS/backend deployment requires owner approval
**Decision:** Provider-independent client and API contract code may be developed and reviewed, but live SMS, paid providers, paid hosting and backend deployment require explicit approval of countries, provider, acceptable cost and hosting.  
**Reason:** Avoid unapproved charges and external data processing.

## ADR-006 — Backups stay encrypted and app-scoped
**Decision:** Preserve the existing authenticated backup format; Google Drive uses only `drive.appdata`.  
**Reason:** Protect backup contents and avoid broad Drive access.  
**Consequence:** Production OAuth and signing must be configured by the owner.

## ADR — Initial private group architecture
Use owner-signed canonical roster metadata over the existing P-256 identity, with separately trusted owner pin and monotonic revisions. Evaluate initial small-group pairwise pinned mTLS fan-out rather than new shared cryptography or cloud relay. No automatic acceptance or instant offline revocation claim. Durable roster/transport review and multi-device acceptance must precede enabling live group messages. See GROUP_PROTOCOL.md.

## ADR — Group roster gap and tombstone storage
Retain at most 128 group rows including tombstones and 16 future-revision digest witnesses per group. Require exact reviewed explicit acceptance; block on conflicting current/witnessed revisions or witness-cap overflow rather than silent eviction. Separate database, no HFB1/HFB2 format change or backend upload. Review recovery before production group release.

## ADR — Initial resumable file staging
Use 32 MiB bounded files and 64 KiB independently verifiable chunks, exact manifest and TLS identity binding, local SQLite chunk staging with explicit acceptance, 64 MiB logical reserved-byte cap and retained cancellation tombstones. Reject on quota/cap rather than silently evict. Preserve existing HFA1/HFB1/HFB2; separate sender persistence, transport negotiation, physical interruption and backup acceptance required.

## ADR — Group wire and outgoing file staging
Use one bounded group frame per negotiated operation; ACK carries exact frame digest only after durable commit. Keep sender file snapshots local with per-recipient quota and manifest/chunk/completion acknowledgement transitions. No automatic fallback, server content or live listener changes until integration tests.

## ADR — Initial manual direct group and file workflows
Stage app-owned GroupStore and file stores behind distinct negotiated HFC1 operations 4/5. Explicit group invite sharing/import with selected paired owner, current signed roster and local acceptance. Explicit file staging/offer/accept/resume/pause/export. Manual controls and bounded concurrency, no server content or fallback. Defer automatic roster distribution and background retry, remote cancellation and backup integration until tested; do not claim instant offline revocation.

## ADR — Consolidated delivery override (2026-12-15)
All remaining approved implementation is accumulated on codex/hf-caller-master-development. Close intermediate PRs only after preserving their ancestry. Internal commits and checkpoints are allowed; no incremental main merges or repeated per-feature comprehensive CI. Run consolidated safety checks when implementation is complete, integrate once into main and verify/fix on main. The owner did not waive independent acceptance, privacy, external deployment or financial/signing approval requirements.

## ADR — Direct call media baseline
Individual video and small private group calls use distinct versioned HFC1 operations and the existing pinned TLS identities. Initial PCM/JPEG is bounded and direct, not a claim of WebRTC or adaptive production quality. Group calls use exact signed roster revision/digest, direct pairwise links, local PCM mixing only, explicit foreground acceptance and at most four participants. No forwarding or relay. A conference ends on background/lock/logout/local roster invalidation; physical multi-device and resource/lifecycle testing are mandatory.
## ADR — Local content record protection
Use Android Keystore AES-256-GCM per payload with fresh random IV and record-scoped AAD. Preserve wire and backup formats by decrypting only at application boundaries. Versioned transactional SQLite migrations; no plaintext read fallback. No claim of full database encryption, rollback prevention or erasure of earlier SQLite pages. Decrypted search uses bounded-memory scanning, with performance validation pending. If the key is missing for an existing encrypted database, fail closed rather than create a replacement.
## ADR — Direct signed roster distribution
Persist per-recipient owner-signed revisions with existing record cipher and exact digest acknowledgements after peer validation. A removed member is eligible for its removal revision, never later revisions while absent. Preserve explicit acceptance and fail-closed gap/conflict state. Bound the queue, no relay or fabricated history; manual recovery for unavailable historical revisions and full outbox remains pending.

## ADR — Explicit remote roster checkpoint recovery
When authenticated owner-signed revisions are missing, preserve the highest received signed candidate encrypted alongside witnesses. No recovery for conflicts or untrusted/local owner. Explicit review must match previous and required revisions and exact payload digest. Recover to PENDING or REMOVED only; do not fabricate skipped history or resend old queued messages. Normal sequential replay remains preferred; overflow/conflict cannot be bypassed.

## ADR — HFB4 local metadata merge
Add a bounded authenticated extension to full archives only. Preserve old-format readers and writers. HFB4 does not create peer trust; different-identity imports are historical only. Preserve current drafts and pins, preserve local organization, merge block/mute restrictively, never import opt-in outbound privacy controls. Do not evict current call history. Group, large-file, signal and retention backup and streaming require further implementation.

## ADR — HFB5 expiry and acknowledged signals
Preserve existing absolute message deadlines, never extend a known earlier deadline or infer an outgoing ACK time, never import future-message retention preferences. Apply due eligible deletion before restore commit. Restore nonpending message signals only for exact device identity and existing originals, preserving local state and never requeueing controls. Separate envelope/version from HFB4; preserve prior readers/writers.

## ADR — Dedicated one-to-one screen sharing operation
Use a separate HFC1 authenticated, receiver-accepted operation to avoid changing existing audio/video/group negotiation. Explicit OS MediaProjection consent each session, process-local binding to selected pin, foreground service and stop controls; no capture before peer acceptance, no recording or secure-content bypass. Bounded frame/ACK flow. Group screen sharing is not implied by the initial direct feature.

## ADR — HFB5 imports are not outbound instructions
A newly imported undelivered outgoing original remains historical even if current pairing is valid; newly imported mutation controls are never requeued. Preserve existing local queue rows and legacy HFB3/HFB4 semantics. Explicitly forwarding old history remains a new user action.

## ADR — Separate group history archives
Group text backup is password-authenticated HFGA data inside the existing encrypted backup envelope, one selected group per file. Source identity + group ID scope read-only restored history in separate tables; encrypted title/body, bounded rows, conflict-safe transaction. No restoration of group trust, membership, roster witnesses, delivery/roster outboxes or ability to send from an archive. Signed live invitation and explicit acceptance remain the only membership path. Separate file workflow avoids pretending two databases share a transaction.

## ADR — Bounded completed-file archives
HFLA is a separate single-file archive with HFB5-authenticated manifest and up to four authenticated sections (8 MiB each), each bound to the exact manifest hash and index. No trust, live transfer or queue restoration. Require transactional encrypted storage and full digest/EOF before commit. Each section independently uses existing PBKDF2/AES-GCM with random salt/nonce; no new primitive. Legacy HFB1–5 remain unchanged. Independent review and Android performance still pending.

- HFGA v2 adds strictly historical call metadata after text records; v1 remains readable. No active sessions or membership restoration. Store integration must be transactional and source-scoped.

- HFB6 is a versioned segmented envelope for HFB5 chat records. Each section uses existing HFB5 KDF/AEAD with independent salt/nonce and authenticated archive ID/index/final flag. Existing HFB1–5 readers remain unchanged. Only rollback-capable parsers verifying authenticated EOF before committing may use the streaming reader. Never release plaintext outside the import transaction.


## ADR — Explicit shared message expiry (HFC1 op14)
Per-message author request requires exact original hash and negotiated direct pinned TLS, receiver opt-in, delivered live original and bounded duration. A receiver acknowledges after committing its own deadline; the sender schedules after receiving the exact receipt. Local clocks and lost ACK can cause different deadlines or partial agreement; no remote erasure guarantee or automatic background retry. Existing earlier timers win; immutable local agreement receipts prevent a retry rearming a locally cleared timer. Disable consent for future requests; existing local retention-off action clears scheduled deadlines. Consent and receipts are not restored from backup; actual expiry uses existing HFB5/HFB6 metadata, and historical originals remain ineligible. Schema v12 uses peer-scoped opt-in and original-scoped receipts, no new crypto or plaintext content transport.


## ADR — Automatic outgoing expiry requests
Schema v13 captures the author-selected duration at original enqueue, only for future direct messages. A delivered live message can be claimed once for optional HFC1 op14 negotiation. A recipient's opt-in remains mandatory. Never make ordinary message delivery conditional on optional expiry; display unconfirmed/declined rather than imply guaranteed deletion. Durable ATTEMPTING prevents replay after ambiguous failure or process death; only explicit per-message retry may reconcile. Mode off/block/unlink cancels waiting and invalidates in-flight claims. Local retention-off clears local timers and disables future automatic requests. No backup of opt-ins or outbound control queue; no group semantics or synchronized clock guarantee.


## ADR — Delivered-only automatic expiry candidate selection
A waiting expiry request is not cancelled merely because its original has not yet been delivered. Candidate selection filters to delivered outgoing originals before ordering, so an older pending message cannot block a later delivered candidate. Historical originals remain excluded; a claimed attempt is terminal on ambiguity and never silently replayed. The status UI joins the original message row so deleted/orphaned content does not surface stale state.


## ADR — Local group message retention (schema v10)
Each device may independently retain future group texts for 1/7/30 days or leave retention off. Incoming deadlines start at local receipt; outgoing deadlines start only after every original recipient has durably acknowledged delivery. Disabling the setting changes future messages only. The bounded expiry worker deletes at most 25 due rows per maintenance pass and writes a durable body-digest/revision tombstone before deletion, encrypting the digest with LocalRecordCipher and binding it to group/sender/message/revision; up to 10,000 witnesses are retained, and a full witness table stops expiry rather than silently weakening replay protection. This is best-effort local deletion while the app/receiver maintenance cycle runs, not a synchronized timer, remote erase or archive/backup deletion. No wire or HFB format change.


## ADR — Archive parser bounds and temporary-buffer hygiene (2026-12-17)
HFGA fixed identity fields are ASCII and fixed-width, so the reader checks their encoded lengths before allocating and rejects malformed UTF-8 for variable text. HFLA endpoint pins use the same bounded fixed-width decoding. Temporary encoded text, decoder character buffers, manifest copies and digest/binding arrays are cleared when their controlled lifetime ends. Existing HFGA v1/v2 and HFLA/HFB5 envelopes are unchanged; no new cryptographic primitive, live membership trust, transfer authorization or wire operation is introduced. Android and provider-level validation remains required.
