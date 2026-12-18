# Master feature matrix

The 2026-12-15 owner delivery override supersedes incremental main merges. States below distinguish historical verified main/preview code from newer unverified development source. No partial PRs or per-feature comprehensive CI. Main remains `f04cb41e634381790a56974f804dcbd19e431db1` until the complete approved candidate passes required consolidated pre-merge gates.

| Workstream | Current state | Remaining implementation / acceptance |
|---|---|---|
| Direct pairing and authenticated transport | Existing main verified; development expands operations | Listener recovery, bounded concurrent retry, rotating scan and default-network transition hints source added; cross-network/physical tests, NAT reachability without unapproved relay and performance validation |
| One-to-one text, images, voice notes, small files, retry, history/search/drafts/mute | Existing main implemented and CI verified | Full regression and physical acceptance |
| Private groups and large resumable files | Combined runtime preview #120 passed on prior exact head; file staging #121 and group wire #119 passed | Group retry and generic new-message/file-offer notifications added; local group notification mute implemented in development source; authenticated incomplete-transfer remote cancel added with durable ACK; durable automatic signed roster distribution for new changes added; explicit reviewed signed gap/rejoin recovery source added (conflicts remain blocked); schema v10 per-device local group retention for future texts added, with incoming timers at receipt, outgoing timers after all recipient ACKs, bounded replay tombstones and bilingual controls (policy/SQLite fixtures passed; Android tests authored, not run); password-protected group and completed-file archive flows now have separate codecs, encrypted local stores, read-only archive UIs and Drive appData targets; parser hardening and store regressions added (not run); combined Drive/OAuth validation and full latest-tree tests |
| Conversation organization and message actions | Development source: pin/archive/block/unread/local delete, forwarding, quoted reply, authenticated edit/delete with durable revision ACK | Development adds structured replies, reactions, opt-in explicit read receipts and message pinning; foreground typing and local-only retention added; explicit opt-in per-message shared expiry request source added with local deadlines and bilingual UI; isolated protocol/policy and migration SQL fixtures passed; automatic per-peer outgoing expiry requests for new delivered messages added (single durable attempt, recipient opt-in, local deadlines and explicit outcome status); candidate scan skips undelivered rows without blocking later delivered messages; peer-scoped indexes and live-original status binding added; strict synchronized timers, group expiry, latest Android tests and legacy-peer behavior remain; group messages now support per-device local retention for future messages, with incoming timers at receipt, outgoing timers after all recipient ACKs, replay tombstones and a bounded fail-safe expiry scan; exact Android validation pending |
| Individual voice/video calls | Existing voice main verified; new foreground direct video, call history, route and continuity source | Default-off camera, camera facing switch, rotation/crop, live permissions and partial PCM source added; three-level adaptive capture, explicit in-call camera consent/receive-only video and generation-bound frame/preview source added, latest Android build/tests, hardware/network validation and lifecycle acceptance |
| Group calls | New bounded 2–4-member direct mesh source, explicit invitations, local PCM mixing and optional camera | Default-off camera, facing switch, pause capture on loss of all links and partial PCM source added; latest build/tests, multi-device media acceptance, local group call history and outage-based reconnection budget source added (group-call HFGA v2 backup storage source added; read-only archive call UI added; Android and physical acceptance pending), adaptive capture source added (hardware/network validation pending); direct screen-sharing service/receiver/UI source added; group sharing, Android capture/receiver/lifecycle and device acceptance pending |
| Account and administration | Existing local service and Android admin integration verified; new invitation/device proof budgets, own-device list/revocation and logout source | Self-profile editing, discovery privacy, revoke-other-sessions and Android panel source added; account-owned avatar preset API and Android selector added (local policy/API fixtures passed); owner-scoped session inventory and targeted revocation with bilingual Android UI added (isolated SQL/JVM policy tests passed; integration/Android build pending); photo avatars, deeper recovery and consolidated tests remain; owner-approved staging/live service |
| Local storage, encryption and backup | Existing session Keystore; HFB3 source with HFB1/HFB2 compatibility and DB v4–v11 migrations | File/group/chat payload, edit and draft encryption with transactional migrations added; metadata protection, bounded compatible HFB1–HFB3 buffer improvement locally tested; HFB4 local organization/draft/pin/call metadata source added, private encrypted export staging and streaming Drive upload source added; bounded streaming HFB4 export source added; HFB5 expiry/acknowledged signal backup and restored outbound replay isolation source added; separate local encrypted group-history archive codec/v7 store and read-only UI source added (Android tests and combined Drive integration pending); bounded 32 MiB completed-file archive codec locally tested; isolated encrypted v3 store and UI added (Android tests and combined Drive backup pending); HFB6 bounded-memory segmented chat export/transactional restore and legacy dispatch source added; exact Android and Drive validation pending (legacy HFB1–5 restore retains previous memory bound), logical storage overview, per-chat media gallery, deleted-anchor pagination and partial indexes added; separate group/file Drive targets and both archive Drive UIs added (actual OAuth/provider tests pending; no single cross-database atomic backup); HFGA/HFLA fixed-identifier bounds, strict UTF-8 and scratch-buffer clearing added with regression source (not run); device migration |
| App privacy | Development device-credential lock, FLAG_SECURE, local blocking/logout gate | Managed expiry, persistent background receiving preference, redacted session models, generic notification option and retry silence added in development; lock lifecycle and full data-at-rest threat model, Android validation; no instant remote revocation claim |
| Localization and UX | Arabic baseline and new system dark theme | Notification, privacy/expiry and individual/group call-history and camera/video and screen-sharing Arabic/English resources added; English locale selects LTR; account privacy, publication, backup, group/file archives, storage/gallery and transfer localization added; device/admin, voice notes, conversations and group-call panel localization added; remaining complete English/Arabic strings, LTR/RTL and accessible responsive layouts |
| Quality/reliability | Historical CI evidence preserved, new test sources authored | Consolidated backend/unit/build/lint/emulator/UI/security/performance tests on exact candidate |
| Physical acceptance and production readiness | Not completed | Actual devices/networks, independent review, approved SMS/hosting/OAuth/signing; do not claim complete |
| Cloud relay | Not approved | No cloud media/message relay, TURN or automatic router changes |

Older individual PRs and runs remain historical evidence in TEST_EVIDENCE.md. All remaining implementation belongs to the single canonical branch.

Checkpoint 2026-12-17: HFGA group archive codec regression coverage now explicitly rejects malformed isolated UTF-16 surrogate strings on both message-body and title write paths. Test source only; execution pending.

Checkpoint 2026-12-17: HFLA archive tests now exercise malformed recipient endpoint pins (short, non-ASCII and uppercase) in addition to malformed sender pin coverage. Test source only; execution remains pending.


Checkpoint 2026-12-17: HFGA write-side malformed UTF-16 regression now covers isolated high/low surrogates embedded and at string boundaries for both body and title fields. Test source only; not executed.


Checkpoint 2026-12-17: HFLA test source now covers invalid declared section lengths (negative, zero, overhead-only, and over-limit) and verifies rejection from the fixed prefix before any payload is available. Authored only; not executed. Runtime codec unchanged.


Checkpoint 2026-12-17: HFLA invalid-section-length regression now counts bytes consumed from an input containing a payload sentinel and asserts rejection after exactly the fixed eight-byte prefix. This strengthens test evidence only; the test has not been executed and codec behavior is unchanged.


Checkpoint 2026-12-17: HFLA regression source now also covers oversized authenticated-header section lengths (maximum-plus-one and Int.MAX_VALUE), asserting the parser rejects from the fixed eight-byte prefix without consuming payload. Test authored only; not executed.


## HFLA authenticated-header allocation boundary — 2026-12-17
- Extended `oversizedHeaderSectionLengthIsRejectedFromTheFixedPrefix` with `LargeFileCodec.MAX_MANIFEST + 256 + 48 + 1`, the first length above the codec's actual `MAX_HEADER` bound. This complements the larger section-cap and `Int.MAX_VALUE` cases and asserts rejection after only the fixed eight-byte prefix.
- Changed file: `app/src/test/java/com/hfcaller/LargeFileArchiveCodecTest.kt`.
- Test authored only; not executed. No Gradle/JUnit/Android/CI result is claimed. Runtime codec, HFLA/HFB formats, identity and storage are unchanged.

Checkpoint 2026-12-17: HFLA test source covers the first declared header length above the actual authenticated-header cap (`MAX_MANIFEST + 256 + 48 + 1`) and asserts fixed-prefix rejection. Not executed; runtime codec unchanged.


Checkpoint 2026-12-17: completed-file archive store now clears the temporary whole-file SHA-256 digest byte array in a finally block after integrity comparison. Format/schema unchanged. Regression/build execution pending; no runtime pass claimed.


2026-12-17 review follow-up: completed-transfer HFLA scan now clears the temporary whole-file SHA-256 digest output in a finally block, including mismatch paths. Format/schema unchanged. Regression/build execution remains pending; this is a memory-hygiene source change, not runtime test evidence.

| Large-file receive and archive integrity | Implemented source hardening; runtime verification pending | Sender-cancel manifest digest scratch is now cleared in `finally`; exact-head Gradle/JUnit, transactional restore, Drive `appData`, and physical transfer/restore acceptance remain pending |


## Drive resumable upload URL validation — 2026-12-17
- Implemented strict allowlisted resumable Location query validation: exactly one `uploadType=resumable` and one URL-safe non-empty `upload_id`; duplicate/extra/malformed parameters rejected.
- Regression source added for duplicate IDs, unexpected upload type, encoded separators and empty upload IDs. Not executed; OAuth/provider integration remains pending.


- Drive OAuth credential handling: development source now rejects malformed/empty/oversized bearer tokens before opening a Drive HTTP connection; regression source added. Runtime/JUnit verification pending; no live OAuth or Drive acceptance claimed.


## Automation checkpoint — 2026-12-18 01:49 +0300
- Google Drive client hardening: bearer-token grammar/length validation and strict resumable-upload Location validation are implemented on this branch; associated JUnit source exists. **Runtime verification remains pending** because no exact-head Gradle/JUnit run is available in this execution. OAuth client registration, signed-client acceptance and live `drive.appdata` round-trip remain owner-controlled external gates.
- Consolidated Android build/unit/lint/instrumentation and two-device acceptance remain **Pending**, not Passed. No feature status was promoted based on source inspection alone.

## Backend CI trigger coverage — 2026-12-18
- The offline backend unittest workflow now also triggers on pushes to the canonical development branch, while retaining its existing main and pull-request triggers. Implementation is CI wiring only; no feature status is promoted and no test is marked passed until a real run completes.
- Commit: `4ef92742411ac1adeb100ca32a9630ed8cfda8ee`. First post-push observation showed no run/status yet; pending exact-commit recheck.

## Backend policy CI result — 2026-12-18
- GitHub Actions run `50186130541` (`Backend local policy tests`, push event) for workflow commit `4ef92742411ac1adeb100ca32a9630ed8cfda8ee` completed with conclusion **success**.
- Job `membership` completed successfully: pinned `cryptography==51.0.1` dependency installed, then `python -m unittest discover -s backend -p 'test_*.py' -v` ran **62 tests in 1.785s; OK**. Logs were fetched and inspected; all listed account, admin, device API/crypto, directory, identity, local-service, membership, strict JSON, session inventory/session, and verification tests passed.
- This validates the offline Python backend policy suite only. It does not validate Android/Gradle/JUnit, app integration, live SMS/OAuth/Drive, deployment, or physical devices.
- Workflow run: https://github.com/maenish-ai/HF_Caller/actions/runs/50186130541


## Android candidate CI trigger — 2026-12-18
- Android preview workflow push trigger now includes the canonical development branch. It executes the existing JDK 17 assembleDebug, testDebugUnitTest, lintDebug and API 35 emulator instrumentation jobs on candidate pushes.
- The release-attachment job remains restricted to pushes on main; development-branch runs cannot update the draft release.
- Implementation commit: `4fa7b295ec17bfc819ddee15a758dbee9c7a3487`. Workflow run outcome not yet verified; Android validation remains Pending.


## CI correction — 2026-12-18
- Android preview build: **Blocked by resource compilation** on run `50196223475`; AAPT rejected the English `group_retention_note` resource in `values-en/strings.xml` (invalid unicode escape). Fixed the offending apostrophe wording in commit `c1c3700ed1e6636d2ef7a1b52c6ce464abcafa1d`. Re-run required; status remains pending until the corrected candidate completes build, unit tests, lint and emulator instrumentation.


## Android build/lint gate — 2026-12-18
- `assembleDebug` and `testDebugUnitTest` passed in run 50203618482 after the AAPT resource correction; `lintDebug` exposed one missing English translation for the invariant app identifier. Corrected with `translatable="false"` in base `values/strings.xml` (commit `ad1f4723cd470230aca8b7728e98f90f7ee9a1ac`).
- Status: implementation corrected; exact-head lint/CI verification pending. Instrumentation was skipped in the failed run; physical acceptance remains blocked/unverified.

Checkpoint 2026-12-18: Group archive Android instrumentation compilation exposed an undefined local `context` in the original-device-key test. Added targetContext initialization in that test (`50597e2d2662d38af22ec3b74b207e226ff81ea0`). Test rerun pending; group archive runtime verification remains Pending, not Passed.

## Android CI recovery — 2026-12-18
- Group archive original-device-key instrumentation source fix (`50597e2d2662d38af22ec3b74b207e226ff81ea0`) verified by [Android CI run 50219547647](https://github.com/maenish-ai/HF_Caller/actions/runs/50219547647): assembleDebug, unit tests, lint and API 35 emulator instrumentation all succeeded; preview APK artifact uploaded.
- Scope of evidence: automated emulator/CI only. Physical device-key migration/restore acceptance remains Pending. Google Drive OAuth and `drive.appdata` signed-client round-trip remains Pending; no live credentials/service used.


## Exact-state review — 2026-12-18
- Live development head at review: `a38c5faf6de648fcc186d79d4b81b7d1979bc0fc`; main `f04cb41e634381790a56974f804dcbd19e431db1` (405 ahead / 0 behind).
- Android automation: run 50219547647 succeeded on `50597e2d2662d38af22ec3b74b207e226ff81ea0` for assemble/unit/lint/API 35 emulator instrumentation and preview artifact. Emulator only; physical acceptance remains Pending.
- Backend automation: run 50186130541 passed 62 Python policy tests on `4ef92742411ac1adeb100ca32a9630ed8cfda8ee`; no Android integration implication.
- Drive source hardening readback confirmed; JUnit tests exist but no Drive OAuth or live appData round-trip. Signed-client acceptance remains Pending.
- Current-head comprehensive checks, remaining group-expiry implementation, physical acceptance, independent review and final merge remain Pending. No status promoted solely from source inspection.


## Group expiry memory hygiene — 2026-12-18
- `GroupStore.expireDue` now clears the temporary encrypted-body BLOB copy and protected replay-witness ciphertext as well as plaintext/digest scratch buffers, using nested `finally` blocks so failure paths are covered.
- Existing group expiry semantics, tombstone format, database schema, message identity and delivery behavior are unchanged. Implementation commit: `f10ed736a96b9a84c588ba80f0826ce8e6ad7c3b`.
- Runtime verification remains Pending; no test result is promoted. Exact-head Android CI is the next validation step.


## Android CI dependency-rate-limit retry — 2026-12-18
- Rechecked exact implementation commit `f10ed736a96b9a84c588ba80f0826ce8e6ad7c3b` via GitHub Actions run [50260995058](https://github.com/maenish-ai/HF_Caller/actions/runs/50260995058).
- `verify` job succeeded, including the Android assemble/unit-test/lint command and preview APK artifact upload.
- `android-instrumented` compiled the app and instrumentation APK, booted the API 35 emulator, then failed before test execution because Maven Central returned HTTP 429 while Gradle resolved `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.6.4` for the Android device provider. This is dependency infrastructure throttling, not a test assertion failure; no instrumentation pass is claimed.
- Requested a retry of the failed job only. GitHub accepted the retry; the run returned to queued state. Await its actual result before promoting emulator verification.
- No source changes or local tests in this checkpoint. Physical-device acceptance, live Drive OAuth/appData, and independent security review remain unverified. Next: inspect retry logs/results, then continue the highest-priority uncompleted implementation item.


## Exact CI evidence — 2026-12-18
- Android run [50260995058](https://github.com/maenish-ai/HF_Caller/actions/runs/50260995058), implementation head `f10ed736a96b9a84c588ba80f0826ce8e6ad7c3b`, retry attempt 2: `verify` succeeded (including assemble/unit/lint and preview APK artifact upload); `android-instrumented` succeeded, including API 35 emulator setup and `:app:connectedDebugAndroidTest`; `attach-preview` skipped by the main-only guard.
- This result applies to the implementation SHA above, not to the later docs-only head. It does not satisfy physical two-device acceptance or live Drive OAuth/appData acceptance.
- Group expiry buffer cleanup is implemented; a dedicated regression asserting expiry/tombstone rollback and bounded batch behavior remains to be added and executed.


## Group expiry transactional rollback regression — 2026-12-18
- Added Android instrumentation regression `expiryWitnessInsertFailureRollsBackMessageAndExpiryMetadata` in `app/src/androidTest/java/com/hfcaller/GroupDeliveryTest.kt`.
- The test injects a SQLite `BEFORE INSERT` abort for the protected replay-witness row, verifies the expiry transaction leaves the original encrypted message and expiry metadata intact with no witness, then removes the trigger and verifies a subsequent expiry succeeds and records exactly one witness.
- Source commit: `781872ba038dfaa5a4f8b061ac2edd4b1f40b56d`.
- Execution: **not run**. No Gradle, Android instrumentation, CI, or physical-device pass is claimed. Push-triggered workflow lookup for this exact commit returned no run at checkpoint time. The test is authored only; validate on an exact branch-head Android CI run before marking tested.
- No production Kotlin, database schema, archive format, HFC1, mTLS, identity, or API compatibility changes. Next: run the Android unit/lint/emulator suite on the current branch head, fix any verified failures, then continue remaining implementation and external acceptance gates.


## Group expiry rollback regression — verified 2026-12-18
- The transactional rollback instrumentation regression `expiryWitnessInsertFailureRollsBackMessageAndExpiryMetadata` (source commit `781872ba038dfaa5a4f8b061ac2edd4b1f40b56d`) passed the GitHub Android workflow's `android-instrumented` job in run [50289691865](https://github.com/maenish-ai/HF_Caller/actions/runs/50289691865); the `verify` job also passed. This is API 35 emulator evidence only. Physical two-device expiry/restore acceptance remains Pending; no live Drive or independent security audit status is promoted.


## Group expiry replay-witness capacity — 2026-12-18
- Added instrumentation regression `expiryStopsWithoutDeletingWhenReplayWitnessCapacityIsFull` at source commit `8b0c60cbd7e15947c3dae139df48ea31d5a67272`. It seeds the 10,000-witness cap and asserts expiry fails closed without removing the due message or its deadline.
- Authored only at this checkpoint; exact-commit Android CI result pending. No feature status is promoted to Tested/Verified until the test actually executes.


## Group retention expiry — replay-witness capacity regression
- Status: **Tested on API 35 emulator CI** for source commit `8b0c60cbd7e15947c3dae139df48ea31d5a67272`, run [50307829196](https://github.com/maenish-ai/HF_Caller/actions/runs/50307829196). The fail-closed test passed as part of the successful `android-instrumented` job.
- Physical-device acceptance remains Pending; this does not establish cross-device behavior or external service acceptance.


### Drive resumable upload URL validation — additional regression coverage (2026-12-18)
- Added adversarial negative fixtures for authority port, encoded query key, encoded query delimiter, empty trailing parameter, encoded upload-ID characters, extra equals, and dot-segment path.
- Test source commit: `c11c1259a607741ecdb3a036f84a2f7d60feaa2c`.
- Status: Implemented in test source; execution pending exact-head CI. No live Google Drive/OAuth validation claimed.


## Drive resumable URL adversarial regression — CI verified (2026-12-18)
- Test source SHA: `c11c1259a607741ecdb3a036f84a2f7d60feaa2c`; run [50331494969](https://github.com/maenish-ai/HF_Caller/actions/runs/50331494969) for that exact push SHA succeeded.
- Verify (assemble/unit/lint and preview APK artifact) and API 35 Android instrumentation jobs succeeded. This does not validate live OAuth/Drive appData or physical devices. Those acceptance gates remain Pending.


## Drive URL and identifier policy regression — 2026-12-18
- Added positive coverage for HTTPS default-port Google resumable URLs and query-parameter reordering, and boundary coverage for Drive file IDs (1..512 permitted characters from the fixed safe alphabet).
- Test source commit: `0a39a21f18c395bdebfddc994d619d600d4b47c0`.
- Status: Implemented; execution Pending until exact-commit CI. No live OAuth/appData acceptance implied.

- Exact-source push workflow [50353268523](https://github.com/maenish-ai/HF_Caller/actions/runs/50353268523) was created for `0a39a21f18c395bdebfddc994d619d600d4b47c0`; last observed state: `verify` in progress during Android SDK setup. No test result is claimed until completion.
