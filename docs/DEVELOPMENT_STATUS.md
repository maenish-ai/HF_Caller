# HF_Caller development checkpoint

Last updated: 2026-12-09

## Repository and active work

- Repository: `maenish-ai/HF_Caller`; Android-to-Android direct messaging and voice calling.
- Main at batch start: `2fce880dbc567f972fc10ce73668ab3796b62526` (PR #4 squash-merged after Run #65 passed).
- Active branch: `codex/hf-caller-receiver-regression`.
- Read AGENTS.md, MASTER_PROJECT_SPEC.md, ACCEPTANCE_MATRIX.md, DECISIONS_LOG.md and TEST_EVIDENCE.md before resuming.

## Completed and verified

- PR #2: HTTPS SMS client, encrypted session storage, selected-number discovery, background receiving and message notifications.
- PR #3: explicit device publication/unpublication, endpoint/fingerprint/port/lease validation and workflow caching; PR-head Run #63 passed, then merged at `9c8e8908f648faefaf7b6da39a96e7d1447d7f38`.
- PR #4: fixed receiver stopping on session refresh; Run #65 passed build, unit tests, lint, preview APK upload and emulator instrumentation at head `7cee93a9df97530a01f7c9f28c9a7c07b4d3fd4c`; merged to main.
- Post-merge Run #64 failed before tests because Maven Central returned HTTP 429; no assertion failure reported. Run #66 was in progress when inspected.

## Current regression batch

- Extracted receiver START/KEEP/STOP policy and wired it into MainActivity. Four JUnit cases cover the transition matrix, including refresh while receiving.
- Source integration commit: `69d4e2d3ec0609a6bb77730791707663e18e07ea`.
- A local standalone Kotlin smoke harness compiled and passed all four cases. Full Android build, JUnit, lint and emulator CI for the new branch are not yet verified.

## Remaining work, in priority order

1. Verify Run #66 and the regression PR's Android build/unit/lint/emulator checks; merge only after required checks pass. Investigate persistent Maven 429 if it recurs.
2. Perform final source security/privacy review and add targeted regression coverage where evidence is missing.
3. Validate two physical phones: pairing, untrusted identity rejection, text/image delivery, audio calls, interrupted delivery, background/screen-off notifications and encrypted local backup/restore. Test two networks; no relay approved.
4. Implement/deploy real registration backend only after owner approval of target countries, provider, hosting and cost; test publication/unpublication against authorized staging service.
5. Configure owner-controlled Google Drive OAuth, verify drive.appdata scope and signed-client backup/restore.
6. Production signing/release only with separate owner authorization and owner-managed key. Independent security review remains pending.

## Invariants

Preserve Android 8/API 26+, JDK 17, compile SDK 35, com.hfcaller, HFC1 pairing, mutual TLS/pinned Android Keystore identities, direct TCP 41693, queued delivery, and authenticated backup compatibility. No plaintext fallbacks, full address-book upload, cloud message/media relay, unapproved external deployment, paid SMS/hosting or secrets in Git. Follow AGENTS.md. Resume from verified GitHub state; do not imply background work after a chat ends.
