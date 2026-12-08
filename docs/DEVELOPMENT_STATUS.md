# HF_Caller development checkpoint

Last updated: 2026-12-08

## Repository and active work

- Repository: `maenish-ai/HF_Caller`
- Product: Android-to-Android direct messaging and voice calling app.
- Default branch: `main` at `9c3e2854ceccff3074c303054251102db2d3091a`.
- Active branch: `codex/hf-caller-product-foundation`.
- Pull request: [#2 — Add SMS registration and private account discovery foundation](https://github.com/maenish-ai/HF_Caller/pull/2), open and Draft.
- Active Android source checkpoint when this update was prepared: `81838839ee9aa438645af5a5e4ada44c7ec61242`. Fetch the live branch head on every resume because this document update itself may add a later documentation-only commit.

## Product and security invariants

- Android 8.0 / API 26+, JDK 17, compile SDK 35, application ID `com.hfcaller`.
- Direct peer-to-peer transport remains the default: TCP 41693, mutual TLS, per-device Android Keystore identity and pinned peer fingerprint.
- Never add plaintext transport, permissive TLS, certificate-validation bypasses, or weaker cryptography.
- Preserve HFC1 manual pairing, queued delivery/acknowledgements, chat history, voice calling, and encrypted backup compatibility.
- Never send message bodies, images, audio, backups, recovery phrases, private keys, OAuth tokens, or the full address book to an account service.
- A cloud message/media relay is not approved.
- SMS registration and directory discovery remain an unmerged draft feature. Do not deploy live SMS, select a paid provider, incur charges, or merge/release the feature until the owner explicitly confirms the scope and provider/cost/hosting choices.
- Keep signing keys, OAuth secrets, provider credentials and machine-specific configuration out of Git.

## Completed in the current draft branch

- HTTPS client foundation for SMS verification, session refresh and explicitly selected phone-number lookup.
- Android Keystore AES-GCM storage for opaque authentication sessions.
- Arabic registration and per-contact lookup UI; manual HFC1 pairing remains available.
- Android foreground-service foundation for background connection and incoming-call notifications.
- API contract document in `backend/API_CONTRACT.md`; this is a contract only, not a deployed backend.
- This batch: session refresh now schedules before expiry, retries transient failures without deleting a valid local session, and clears the session only when the service explicitly rejects the refresh token with HTTP 401/403.
- This batch: unit coverage for the refresh-token revocation policy.
- This batch: `AGENTS.md` now requires new sessions to resume from this checkpoint and update it after each batch.

## Validation status

- GitHub Actions run #18 for the earlier PR head `b772b191aa4554ea107c437bd2cdbbc428a22fff` completed successfully, including Android assemble, unit tests and lint.
- GitHub Actions run #27 for Android source checkpoint `81838839ee9aa438645af5a5e4ada44c7ec61242` was pending when this update was prepared. An older run for commit `ad108d1f0f74484e6bb8145a499d9294b04b3276` was still in progress and does not validate the final source checkpoint. Do not report the current batch as passing until a run for the latest branch head completes successfully.
- No physical two-phone acceptance test is recorded for this batch.
- No live SMS provider or backend deployment is configured.
- Google Drive OAuth and production signing are not configured or validated.

## Known gaps and next work

1. Wait for CI on the current PR head; inspect any failure and fix it before starting unrelated work.
2. Review the Android account/session flow for lifecycle, expiry, error and logout behavior.
3. Complete the device-publication side of account discovery: the current Android client has lookup support, but the backend is not deployed and the API contract still needs a concrete authenticated device-publication request/response and server implementation.
4. Build and test the backend only after the owner confirms the SMS/directory scope, hosting target, SMS provider, target countries and acceptable costs. Keep credentials in server-side secret storage.
5. Validate background incoming calls, notification permission behavior, screen-off calls, pairing, untrusted-identity rejection, text/image transfer, network interruption/retry and encrypted backup/restore on two physical phones.
6. Configure and test Google Drive OAuth and production signing separately; never publish a stable release without owner approval.

## Resume procedure for a new session

1. Read `AGENTS.md` and this file first.
2. Fetch the latest `main`, active branch, PR #2, commits and GitHub Actions status. This checkpoint may be stale.
3. Compare actual GitHub state with the completed and pending items above; update this file if newer evidence exists.
4. Continue the highest-priority unfinished task on the existing workstream. Do not recreate completed features or switch to another repository.
5. Make a focused change, run the required Gradle checks, inspect the diff for security/privacy/compatibility regressions, and push only after validation.
6. Update this checkpoint with the exact new commit, CI result, remaining blockers and one next action.
7. Never claim that work continues after a chat ends. Resume when a new session starts, unless a separately configured automation is actually active.
