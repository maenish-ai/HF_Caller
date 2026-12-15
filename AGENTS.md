# HF_Caller — Development Instructions

## Project mission

Maintain HF_Caller as a privacy-focused, direct Android-to-Android communication app. It currently supports one-to-one text messages, images, voice calls, device pairing by exchanged invitation codes, and encrypted local/Google Drive backups.

Treat the current README and working implementation as the product contract. Do not replace the app architecture or remove working capabilities merely to simplify a change.

## Product invariants

- Support Android 8.0 / API 26 and newer. Keep JDK 17, compile SDK 35, and the current application ID unless the owner explicitly approves a migration.
- Keep direct peer-to-peer communication as the default model. The current protocol uses TCP port 41693 and mutual TLS with per-device Android Keystore identities and pinned public-key fingerprints.
- Never add plaintext network fallbacks, permissive trust managers, certificate-validation bypasses, or weaker cryptography.
- The owner explicitly authorized merging the provider-independent Android client foundation for SMS registration, account discovery and device publication into `main` on 2026-12-08. This does NOT authorize live SMS, provider selection, paid charges, paid hosting, backend deployment or production release. Require explicit owner approval of target countries, SMS provider, acceptable cost and hosting before enabling real SMS or deploying the backend. If later enabled, the service may receive only the selected E.164 number and user-confirmed device endpoint/public-key metadata. Never upload the full address book, message content, images, audio, backups, recovery phrases or private keys. Preserve HFC1 manual pairing as a fallback. A cloud media/message relay is not approved.
- Preserve queued delivery and acknowledgement semantics, text/image message limits, voice-call behavior, and the existing local chat history.
- Backups must remain authenticated and encrypted. Preserve compatibility with existing backup files; do not change the backup format or KDF parameters without versioning and migration tests.
- Google Drive backup must remain limited to the app's drive.appdata area. Never upload raw messages, identity private keys, recovery phrases, OAuth tokens, or unrelated device data.
- Device identity is security-critical. Changing the Android Keystore alias, certificate, fingerprint format, or pairing protocol can invalidate every saved peer relationship. Never rotate identity silently; provide and test a migration/re-pair plan first.
- Keep secrets, signing keys, OAuth client secrets, and local machine configuration out of Git.

## Cross-session continuity

- At the start of every new development session, read `docs/MASTER_PROJECT_SPEC.md`, `docs/DEVELOPMENT_STATUS.md`, `docs/ACCEPTANCE_MATRIX.md`, `docs/DECISIONS_LOG.md` and `docs/TEST_EVIDENCE.md`, then inspect the latest GitHub branches, open pull requests, commits and CI before changing code.
- Treat repository files and verified GitHub state as the source of truth; do not infer completed work from chat history or from an earlier assistant summary.
- Resume the highest-priority unfinished task in the existing workstream. Do not restart, duplicate completed work, or silently switch repositories.
- At the end of each batch, update `docs/DEVELOPMENT_STATUS.md` with the exact commit, tests actually run, current blockers and the next concrete task.
- Cross-session resume means continuing when a new session starts. Never claim work continues in the background after a chat ends unless a separately configured automation is actually running.

## Engineering workflow

1. Inspect the latest main state, recent commits, CI results, and existing tests before editing. Continue from current work; do not restart from scratch.
2. Work exclusively on codex/hf-caller-master-development. Keep internal commits reviewable. Do not force-push or rewrite history.
3. Preserve backward compatibility unless a deliberate migration is part of the change.
4. For Kotlin/Gradle changes, run:
   ./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
5. When an Android emulator is available, also run:
   ./gradlew :app:connectedDebugAndroidTest
6. For device-dependent features, explicitly report what still requires two physical phones. At minimum, validate pairing, rejection of an untrusted identity, text and image transfer, voice calls, retry after a network interruption, local backup/restore, and Google Drive backup/restore.
7. Inspect the diff for security, privacy, data-loss, and compatibility regressions before committing. Report actual test results; never claim that an emulator or physical-device test ran if it did not.
8. Commit and push all implementation to the canonical development branch. No intermediate PR or partial merge to main. Once the entire approved implementation is complete, run the required consolidated pre-merge checks, integrate once into main, then run comprehensive post-merge tests and fix verified failures.
9. Keep preview builds clearly marked as drafts. Do not publish a stable release, sign a production APK, or change release visibility without explicit owner approval.

## Completion report

Maintain the following internally in the repository for each checkpoint. Report only consolidated delivery or a genuine owner-action blocker, rather than requesting Resume or reporting every small batch:
- what changed and why;
- the updated cross-session checkpoint in `docs/DEVELOPMENT_STATUS.md`;
- files/areas affected;
- tests actually run and their outcomes;
- commit and pull-request links;
- remaining physical-device checks or known limitations.

## Owner delivery override (2026-12-15)
GOAL.md's owner delivery override governs this workstream. Do not merge individual feature PRs or run comprehensive CI per minor change. Consolidate remaining implementation on the canonical development branch, preserve previous tests, perform required safety checks before the one final integration, and verify main afterwards. External approval and physical acceptance gates are unchanged. Never claim autonomous continuation if no scheduler is actually available.
