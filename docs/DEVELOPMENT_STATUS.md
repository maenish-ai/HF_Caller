# HF_Caller development checkpoint

Last updated: 2026-12-14

## Repository and active work

- Repository: `maenish-ai/HF_Caller`; Android-to-Android direct messaging and voice calling.
- Main at batch start: `290e6055f6f38bf8a71e54f82b74f5e92cda6e00` (PR #10/#11 merged).
- Active branch: `codex/hf-caller-master-development`; owner-approved full GOAL.md.
- Read AGENTS.md, MASTER_PROJECT_SPEC.md, ACCEPTANCE_MATRIX.md, DECISIONS_LOG.md and TEST_EVIDENCE.md before resuming.

## Completed and verified

- PR #2: HTTPS SMS client, encrypted session storage, selected-number discovery, background receiving and message notifications.
- PR #3: explicit device publication/unpublication, endpoint/fingerprint/port/lease validation and workflow caching; PR-head Run #63 passed, then merged at `9c8e8908f648faefaf7b6da39a96e7d1447d7f38`.
- PR #4: fixed receiver stopping on session refresh; Run #65 passed build, unit tests, lint, preview APK upload and emulator instrumentation at head `7cee93a9df97530a01f7c9f28c9a7c07b4d3fd4c`; merged to main.
- Post-merge Run #64 failed before tests because Maven Central returned HTTP 429; no assertion failure reported. Run #66 subsequently passed build, unit tests, lint, emulator tests and preview attachment.

- PR #5: Run #67 passed build, unit tests, lint and emulator tests on `b43c8b579033c5e0241d323e6959b3ea2f8a3bcc`; squash-merged at `6c469c89fcf1920610379e262aa775c02303c278`.
- PR #6: Run #68 passed build, unit tests, lint and emulator tests on `09c363c6b17b5610a167c578d1dc2037e89c6f83`; squash-merged at `573ab186d09d68558b71a54aedf9389de8ea3ca1`.

## Current backup restore regression batch

- Added three instrumented tests: repeat restore without duplicate records or lost queued messages, preserve existing trusted identity, roll back an invalid authenticated backup transaction.
- Test source commit: `f8e51bf4de8c7b31df4724a6d02eb5239f8713d0`.
- Run #71 passed build/unit/lint but failed one instrumented test: full backup restored zero messages instead of two. Root cause: Android rawQuery string-bound `? = 3` has no numeric affinity, so the all-mode filter excludes messages.
- Fixed by explicitly casting the bound mode to INTEGER and rejecting invalid modes; source commit `f7c229d9c9d57106a14d7f5ff2f0343f2e2ab16c`. Added separate text/image export regression in `e17b6f58ee437b336c41a9180b1e5f7d1bc1e8f7`.
- Local SQLite reproduction confirmed old all-mode returned zero rows; corrected query passed all three modes (3/3). Corrected PR #7 head `e61e786db2fcae1b19a7ea3f94b08ffadd7001ca` passed Run #74; merged at `b08f7f9dc5fa4f84849282a845e844dffbbf9a91`. Post-merge Run #75 passed verify and emulator jobs. No encrypted format or identity changes. Previously exported incomplete all-mode backups cannot recover omitted records; regenerate from original device where available.

## PR #8/#9 and post-merge evidence (2026-12-10)

- PR #8 merged at `126486669b034c51fc6a0efaf8c74ebcf7caf035`; its workflow path filter now includes `docs/**` and `AGENTS.md`.
- PR #9 added `DeliveryRetryTest` at head `6961823ee7f14dfb1f0cd5363d7084735a58f4f8`; merged at `08ef6433028947d09a439ef8cb3fbafaae97be86`. The emulator test covers a failed TLS connection retaining the queued item and a retry where the receiver already has the message ID (simulated lost ACK), then verifies queue drain and no duplicate. This is an emulator simulation, not a physical interrupted-network test.
- PR #9 CI Run #78: verify and android-instrumented succeeded; attach-preview was skipped. Post-merge main Run #80: verify, android-instrumented and attach-preview all succeeded on `126486669b034c51fc6a0efaf8c74ebcf7caf035`.

## Remaining work, in priority order

1. PR #8 and PR #9 merged; post-merge main Run #80 passed all three jobs. Continue final source security/privacy review and add focused regression tests for any confirmed findings.
2. Perform final source security/privacy review and add targeted regression coverage where evidence is missing.
3. Validate two physical phones: pairing, untrusted identity rejection, text/image delivery, audio calls, interrupted delivery, background/screen-off notifications and encrypted local backup/restore. Test two networks; no relay approved.
4. Implement/deploy real registration backend only after owner approval of target countries, provider, hosting and cost; test publication/unpublication against authorized staging service.
5. Configure owner-controlled Google Drive OAuth, verify drive.appdata scope and signed-client backup/restore.
6. Production signing/release only with separate owner authorization and owner-managed key. Independent security review remains pending.

## Invariants

Preserve Android 8/API 26+, JDK 17, compile SDK 35, com.hfcaller, HFC1 pairing, mutual TLS/pinned Android Keystore identities, direct TCP 41693, queued delivery, and authenticated backup compatibility. No plaintext fallbacks, full address-book upload, cloud message/media relay, unapproved external deployment, paid SMS/hosting or secrets in Git. Follow AGENTS.md. Resume from verified GitHub state; do not imply background work after a chat ends.

## Master development batch 1 — 2026-12-14
- Owner approved the complete GOAL and cleanup. GOAL.md commit `6c19a549f3f548d73c98cbd6141bc38d59910c52`.
- PR #10 exact-head CI #83 verify/instrumentation passed; merged `eeaf257c773336c68edc0ecff4bc734b4c1ad77b`. PR #11 exact-head CI #82 verify/instrumentation passed; merged `290e6055f6f38bf8a71e54f82b74f5e92cda6e00`. Post-merge main #84 pending at checkpoint.
- Source commit `aec19b25d3c0c0ee0498b34e3ff0eae2bc2c0bcd`: persistent pending peer selection; periodic background retry while receiver service is active and UI not foreground; monotonic per-peer capped exponential backoff; resolve current paired endpoint before each batch; tests added. No protocol/backup format changes. Standalone Kotlin smoke harness passed initial state, all seven delays, 14 timing boundaries and cap. Android build/lint/unit/instrumentation not yet verified for this commit.
- Cleanup workflow [run](https://github.com/maenish-ai/HF_Caller/actions/runs/49370904616) completed successfully; 44 obsolete cancelled runs deleted and no cancelled runs remained at verification. Retained successful/failing acceptance evidence and current main runs.
- Next: open PR and verify exact-head Android CI; expand local message search and history, then provider-independent membership service, network/feature milestones in GOAL. Physical device, real SMS, Drive OAuth, production signing and relay remain separately gated.

## Master development batch 2 — local message history
- Isolated branch `codex/hf-caller-message-history` based on PR #12 head `5b0c79626cc375ea545af097845104390190d587`, so current Android CI is not cancelled. Source commit `3b0e33dd46fc0630ec9502ac80eb6458e0d1d81f` adds bounded older/newer conversation pages and literal peer-scoped text search (Arabic, ASCII case-insensitive), up to 50 text matches; no image or other peer leakage. No schema or protocol migration.
- Local SQLite smoke: passed 65-message same-timestamp history pagination (30/30/5, no duplicates), peer isolation, Arabic, case-insensitive English, literal percent and SQL injection-like input. New Android instrumentation tests written; not run yet.
- Second cleanup [run](https://github.com/maenish-ai/HF_Caller/actions/runs/49371569380) succeeded: 11 additional superseded historical runs removed; 55 total removed (44 cancelled + 11 old unreferenced). Temporary cleanup workflow removed on its isolated branch at `e4fbd3fa5eb066acfb0e35aca9a2bc743d7ee742`. Current required CI and historical evidence kept.
- Next: verify PR #12 and post-merge main CI, integrate/retest history against current main via PR, then proceed to private membership local service, media and protocol work. No production readiness claim.

## Master development batch 3 — private membership core
- PR #14 source `ffd28e685f4eba8c1da90381e33f801acb703836` adds local Python membership policy with HMAC lookup, single-use invitation, expiration, pending approval, admin/moderator/member roles and suspension/reinstatement/revocation. Six automated tests cover policy, concurrency and storage privacy. [PR backend CI](https://github.com/maenish-ai/HF_Caller/actions/runs/49372217184) succeeded; merged `9fa4839253502ef0bdd5f6b4cb929fab8add6a3f`; [post-merge backend CI](https://github.com/maenish-ai/HF_Caller/actions/runs/49372357178) succeeded. Offline core only, no HTTP/SMS/session token adapter or deployment yet.
- Main Android [Run #84](https://github.com/maenish-ai/HF_Caller/actions/runs/49370762998) succeeded. PR #12 Run #85 verify/build/unit/lint succeeded; instrumentation was still running at checkpoint. PR #13 remains draft pending #12. Preview workflow change in this batch requires instrumentation as well as build before updating draft APK.
- Next: confirm #12 full CI then merge; integrate current main into history branch, retarget #13 and run CI; continue provider-independent authenticated session/verification adapters and media/group protocol milestones.

## Resume batches 4–7 — 2026-12-14
- PR #12 exact-head Android CI [Run #85](https://github.com/maenish-ai/HF_Caller/actions/runs/49371383598) and [post-merge #86](https://github.com/maenish-ai/HF_Caller/actions/runs/49372970218) succeeded; merged as `caf559fe7148afc8f7a53b78037cbbd9f2b03202`.
- PR #15 local session issuance/rotation/expiry/revocation source `79fab4cfcf3206cf9fbc692632d8458b225f6702`; [PR tests](https://github.com/maenish-ai/HF_Caller/actions/runs/49373208350) and [main tests](https://github.com/maenish-ai/HF_Caller/actions/runs/49373467640) succeeded; merged `fd1304dfd4bce13d3340e2f2e9fb0872ec41cd00`.
- PR #17 local verification coordinator with injected provider, bounded attempts, challenge expiration, single use and rate limits; source `100dc310b7a03ebbbbd93f056ce7afc5fd634717`; [PR tests](https://github.com/maenish-ai/HF_Caller/actions/runs/49373706564) and [main tests](https://github.com/maenish-ai/HF_Caller/actions/runs/49373835913) succeeded; merged `20f34c3708ecc756cd31cb50d991925cbc9a08f3`. No actual SMS provider, HTTP server, production deployment or Android integration.
- PR #13 `8dcd726268c0df7ca8a32fd02bd5d3bdb765313a`: build/unit/lint passed; [Run #87](https://github.com/maenish-ai/HF_Caller/actions/runs/49373032899) instrumentation failed before executing tests because Gradle could not resolve kotlinx-coroutines-core 1.6.4 in the Android UTP dependency configuration. Re-ran failed job; result pending at checkpoint.
- PR #16 source `4ec1a09bccb0693e09c40a46b6e8446b82bf9dc0`: per-peer drafts, DB v1→v2 migration and atomic enqueue/clear; instrumentation added but not yet executed.
- PR #18 source `dcfc0ab6cee07f0de0fac6b7634faa28ab828c63` and `497554acf948bccc5e2db4482263d8738eac4e99`: small files up to 512 KiB, bounded safe envelope with SHA-256 integrity, explicit document-picker export, separate direct authenticated operation, text/image compatibility, HFB2 full backup with authenticated header and HFB1 read/legacy category exports. Added codec/store/transport/backup tests; Android acceptance not yet run for integrated head. Current main backend incorporated. Integrated PR #18 now targets main and contains the stacked Android changes; do not merge until exact-head full CI succeeds.
- Next: inspect PR #13 rerun and #18 integrated CI, resolve failures without bypass; after verified merge reconcile branches and PR #13/#16. Then continue device proof of possession and local directory/API integration, large streaming files, rich messaging, private groups, video/voice notes/calls, security/UX and remaining GOAL acceptance gates.
- Physical phones, independent audit, production credentials, live SMS, external service, Drive OAuth and release signing remain blocked or separately gated. No background development claimed.

## Resume batch 8 — 2026-12-14
- PR #13 retry [Run #87](https://github.com/maenish-ai/HF_Caller/actions/runs/49373032899) passed verify and emulator; merged at `31d10cc334d7ee4b60690588b1884cc6a2a0b198`. Integrated PR #18 [Run #88](https://github.com/maenish-ai/HF_Caller/actions/runs/49374745754) passed build/unit/lint; instrumentation pending at checkpoint. Do not merge #18 before full exact-head CI.
- New stacked call-control branch `codex/hf-caller-call-controls`: active-call UI mute/unmute, outgoing PCM silence preserving stream timing, mute reset per call, unit tests. Microphone capture remains active during an accepted call; already transmitted frames cannot be recalled. No protocol or permissions change. Android and physical audio tests pending. Next: finish #18, reconcile #16, then integrate and test call controls on latest main. Continue other unfinished GOAL work independently.
- Owner requested automatic continuation; an hourly task was configured. Each execution rechecks GitHub, makes actual changes, tests and records evidence; external deployment and physical acceptance gates unchanged.

## Resume batch 9 — trusted device directory and proof
- PR #18 [Run #88](https://github.com/maenish-ai/HF_Caller/actions/runs/49374745754) passed all required Android jobs on `f586be8e8731b2cf2ae39b7792cb11921bbb4466`. Reconciled PR #13's merged main `31d10cc334d7ee4b60690588b1884cc6a2a0b198` without changing tested tree, new #18 head `9733e87302d542325385bfb5c502aac441d14bf9`; [Run #90](https://github.com/maenish-ai/HF_Caller/actions/runs/49376300457) pending at checkpoint. Do not merge until exact-head CI succeeds.
- PR #20 local device directory, session-bound one-time proof challenge, device ownership, explicit endpoint lease, selected-number lookup budgets, member suspension invalidation. Initial [policy CI](https://github.com/maenish-ai/HF_Caller/actions/runs/49376201398) passed. Subsequent code `ee6700aafb761767dfd179eb7af814368e57ec56` adds atomic proof consumption and real P-256 verification with pinned PyCA cryptography 51.0.1; new CI pending. No live SMS, HTTP deployment or production credentials.
- Android signing foundation added to call-control branch: use existing Android Keystore key, export DER SPKI only, sign domain-separated challenge bound to own pin; new emulator test validates actual signature and rejects cross-device/invalid challenge. No identity rotation, API wiring or publication auto-enable. Android CI pending; combine with call controls after #18 merge. Next: exact-head CI #18/#20, merge if green, reconcile #19 and integrate authenticated registration endpoints and explicit UI. Continue all independent GOAL work.

## Resume batch 10 — device proof and local API integration
- PR #20 exact-head `ee6700aafb761767dfd179eb7af814368e57ec56` real P-256 verification, device policy, leases and lookup [CI #9](https://github.com/maenish-ai/HF_Caller/actions/runs/49376595742) passed; merged `0c8e5ec2efe5b2cb20b30b4795b634b23aaaa105`; [backend main #10](https://github.com/maenish-ai/HF_Caller/actions/runs/49376837816) passed.
- PR #21 strict local JSON device API (auth, challenge/confirm, publication/unpublication, bounded selected lookup, strict JSON/base64) source `1eb3054b72649afeb20c314d09697f7f95c6a824`; [backend CI #12](https://github.com/maenish-ai/HF_Caller/actions/runs/49377184422) passed, merged `08285772ef154729e1bed921ffa5d062cda4b085`. Post-merge backend CI to verify. No HTTP server or production deployment.
- Android proof registration, response validation, existing Keystore signature, explicit publication gating and test source `45ed15a167c570754ffd775a782012fea2766be6` on PR #19; not yet Android-tested. Current main backend incorporated in master development branch, with no lost source changes.
- Main Android [Run #89](https://github.com/maenish-ai/HF_Caller/actions/runs/49375314962) initial emulator job failed resolving kotlinx-coroutines-core 1.6.4 due to Maven HTTP 429; failed-job rerun requested. PR #18 original Run #88 fully green, reconciled head Run #90 still pending. Next: verify #90 and latest main/CI, merge #18 if eligible, reconcile and retarget #19 (call mute + device proof), run required Android CI. Then account invitation/session response integration, larger attachments and further GOAL milestones. Physical devices and external provider/deployment remain gated.

## Resume batches 11–13 — Android attachments merge and account API
- PR #18 reconciled head `9733e87302d542325385bfb5c502aac441d14bf9` [Run #90](https://github.com/maenish-ai/HF_Caller/actions/runs/49376300457) passed verify and instrumented tests; merged `faa9e550e2f7e21c2c74d5048062db66ccd46eb4`. Includes drafts, file attachments up to 512 KiB, HFB2 authenticated backup header and HFB1 compatibility. PR #16 closed as superseded after confirming its commit is an ancestor of main. [Main Android #91](https://github.com/maenish-ai/HF_Caller/actions/runs/49377931518) pending at checkpoint. Main #89 rerun succeeded; backend main #13 succeeded.
- PR #19 reconciled main and retargeted to main; call mute and Android device proof implementation remains unverified until exact-head Android CI. This checkpoint synchronizes the latest backend and triggers checks without altering these Android source files.
- PR #22 `495c70316848abfd554edd626f24603be52e3664`: strict local account JSON adapter for verification, invitation pending registration, approved login, HMAC-bound verified phone refresh and logout. [Backend CI #14](https://github.com/maenish-ai/HF_Caller/actions/runs/49378199634) passed, merged `3fcd853a4be4867f29279696ac51c995186dcc81`. Post-merge backend CI pending at checkpoint. No live SMS, deployed listener, or production credentials. Pending member is not issued tokens. Refresh requires previously verified phone input matched to server-side digest, not reversible storage.
- Next: verify PR #19 full Android CI; PR #23 invitation/pending UI and bound refresh source `aa6c7de782b6db70c6e0033aea9d8fc0050d0687` is stacked and needs Android CI after reconciliation. Continue authenticated admin endpoints, group protocol design, larger resumable files and remaining GOAL milestones. Physical device/production acceptance gates remain.

- PR #23 Android invitation field and pending response (no authenticated session), six-digit code, refresh bound to verified phone and bounded short-session refresh scheduling. Source tests added, not yet run. Current #19 checkpoint integrated into #23; retarget after #19 required CI and merge. No actual SMS or HTTP service deployed.

## Resume batch 14 — authenticated membership administration
- [PR #24](https://github.com/maenish-ai/HF_Caller/pull/24) source `b52d9a4a8b825787f62aa492b782a752f7cd0145` implements strict local admin JSON API: session and role validation inside mutation transaction, invitation issuance, bounded pending list, approval, suspension, reinstatement, revocation and role changes. Tests added; [backend CI #16](https://github.com/maenish-ai/HF_Caller/actions/runs/49378905168) pending at checkpoint. No real administrator UI, HTTP listener, private-content exposure or production deployment. The development branch integrates this unmerged source for continuity; do not infer main readiness.
- [Account backend main CI #15](https://github.com/maenish-ai/HF_Caller/actions/runs/49378501306) passed. PR #19 [Android CI #92](https://github.com/maenish-ai/HF_Caller/actions/runs/49378648150) and main #91 remain pending. After exact-head success, merge #24 and #19 if eligible, reconcile #23 and test its Android account client, then continue administration UI and remaining transport/call/group goals. Preserve approval boundaries and physical acceptance requirements.

- PR #24 exact-head backend [CI #16](https://github.com/maenish-ai/HF_Caller/actions/runs/49378905168) succeeded, merged into main `5d78aee1bc27bb8c39f7c84e5cb08bea983a2b92`. Post-merge backend check: completed/success [CI](https://github.com/maenish-ai/HF_Caller/actions/runs/49379031585). Admin API local policy verified; administrator UI and deployment pending. Latest development tree includes both verified main and unmerged Android account client/call-control code.

## Resume batches 15–17 — proof regression, message mute and admin browsing
- Main Android [#91](https://github.com/maenish-ai/HF_Caller/actions/runs/49377931518) passed. PR #19 [#92](https://github.com/maenish-ai/HF_Caller/actions/runs/49378648150) build/unit/lint passed; 16 emulator tests executed with one StackOverflowError in DeviceRegistrationProofTest. Renamed the recursive helper and used explicit Signature.verify, retaining all assertions. Fix `9cc1946cb07054a32c755d870b5e398e7158243c`; [#93](https://github.com/maenish-ai/HF_Caller/actions/runs/49379994413) pending. PR #23 must retain the fixed test during reconciliation.
- PR #25 `6149cf8a4f48795aae97efdf26f700bf0fcd5910` local per-chat message notification mute, DB schema v3, explicit UI toggle, background suppression, migration/persistence tests. Calls, message delivery and existing history unchanged. Existing notifications not retroactively cancelled; local preference excluded from exported backups. [#94](https://github.com/maenish-ai/HF_Caller/actions/runs/49380204830) pending. Master development merges its UI insertion with existing call-control UI; exact combined tests still required.
- PR #26 source `4fc27426f547ce4f6d9c903d321c206cdc62b4f9` adds authenticated self-role discovery and admin-only state-filtered member pagination. [Backend CI #18](https://github.com/maenish-ai/HF_Caller/actions/runs/49380331709) passed; merged `94f05b4be1cd7fe6c2d95149e8656b62c47a91db`. Post-merge backend check pending at checkpoint. No deployed UI or external service.
- Next: inspect #93/#94 exact heads; if green merge safely, resolving any CallerHome overlap and rerunning relevant checks. Retarget #23 after #19, retaining corrected proof test and latest main. Build/test admin UI, further messaging and group transport. Master development includes unverified combined Android changes; do not merge it wholesale or claim completion. Physical testing/production gates unchanged.

## Resume batch 18 — verified call controls and conversation mute merge
- PR #19 corrected head `9cc1946cb07054a32c755d870b5e398e7158243c` [Android #93](https://github.com/maenish-ai/HF_Caller/actions/runs/49379994413) passed all required checks; merged `2ac38533497fe97364c9eedddb19e1b6749e98c8`. Device registration proof and voice mute now in main; physical audio/network testing remains pending.
- PR #25 head `6149cf8a4f48795aae97efdf26f700bf0fcd5910` [Android #94](https://github.com/maenish-ai/HF_Caller/actions/runs/49380204830) passed all required checks; merged `5d69f5851f34e042f758a06f97f4d22f75a0f22d`. Per-chat message mute and schema v3 migration verified in emulator. Post-merge main Android check pending.
- PR #26 [backend main #19](https://github.com/maenish-ai/HF_Caller/actions/runs/49380465752) passed. Reconciled #23 with latest main by applying only its three invitation-client source files after checking those files had not changed on main. Android tests pending; next #27 admin UI source and other independent GOAL milestones.

- PR #23 now ready for review against main. Trigger exact-head Android CI; do not merge without build/unit/lint and emulator success. Main #96 is validating both previously tested #19/#25 merges.
