# HF_Caller development checkpoint

Last updated: 2026-12-10

## Repository and active work

- Repository: `maenish-ai/HF_Caller`; Android-to-Android direct messaging and voice calling.
- Main at batch start: `126486669b034c51fc6a0efaf8c74ebcf7caf035` (PR #8 merged; PR #9 is included in its ancestry).
- Active branch: `codex/hf-caller-post-pr9-evidence` (documentation-only evidence reconciliation).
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

## PR #8/#9 and post-merge evidence (2026-12-10)\n\n- PR #8 merged at `126486669b034c51fc6a0efaf8c74ebcf7caf035`; its workflow path filter now includes `docs/**` and `AGENTS.md`.\n- PR #9 added `DeliveryRetryTest` at head `6961823ee7f14dfb1f0cd5363d7084735a58f4f8`; merged at `08ef6433028947d09a439ef8cb3fbafaae97be86`. The emulator test covers a failed TLS connection retaining the queued item and a retry where the receiver already has the message ID (simulated lost ACK), then verifies queue drain and no duplicate. This is an emulator simulation, not a physical interrupted-network test.\n- PR #9 CI Run #78: verify and android-instrumented succeeded; attach-preview was skipped. Post-merge main Run #80: verify, android-instrumented and attach-preview all succeeded on `126486669b034c51fc6a0efaf8c74ebcf7caf035`.\n\n## Remaining work, in priority order

1. PR #8 and PR #9 merged; post-merge main Run #80 passed all three jobs. Continue final source security/privacy review and add focused regression tests for any confirmed findings.
2. Perform final source security/privacy review and add targeted regression coverage where evidence is missing.
3. Validate two physical phones: pairing, untrusted identity rejection, text/image delivery, audio calls, interrupted delivery, background/screen-off notifications and encrypted local backup/restore. Test two networks; no relay approved.
4. Implement/deploy real registration backend only after owner approval of target countries, provider, hosting and cost; test publication/unpublication against authorized staging service.
5. Configure owner-controlled Google Drive OAuth, verify drive.appdata scope and signed-client backup/restore.
6. Production signing/release only with separate owner authorization and owner-managed key. Independent security review remains pending.

## Invariants

Preserve Android 8/API 26+, JDK 17, compile SDK 35, com.hfcaller, HFC1 pairing, mutual TLS/pinned Android Keystore identities, direct TCP 41693, queued delivery, and authenticated backup compatibility. No plaintext fallbacks, full address-book upload, cloud message/media relay, unapproved external deployment, paid SMS/hosting or secrets in Git. Follow AGENTS.md. Resume from verified GitHub state; do not imply background work after a chat ends.
