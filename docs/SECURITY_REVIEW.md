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
