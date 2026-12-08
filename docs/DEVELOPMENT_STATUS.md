# HF_Caller development checkpoint

Last updated: 2026-12-08

## Repository and active work

- Repository: `maenish-ai/HF_Caller`
- Product: Android-to-Android direct messaging and voice calling app.
- Default branch: `main` at `3fb01ceedf2a6c8993202dda3cfdded4a8a5367c` (PR #2 squash-merged).
- Active branch: `codex/hf-caller-device-publication`, based on the merged main commit above.
- Previous PR: [#2 — Add SMS registration and private account discovery foundation](https://github.com/maenish-ai/HF_Caller/pull/2), merged.
- Previous PR-head CI run #57 passed Android build, unit tests, lint, preview APK upload and Android emulator instrumentation tests.
- Post-merge CI run #58: build, unit tests, lint and preview APK artifact passed. Android emulator job failed before test execution because Maven Central returned HTTP 429 while resolving dependencies; this is an external dependency-download failure, not a reported test assertion failure. Workflow caching and job ordering are being improved.

## Product and security invariants

- Android 8.0 / API 26+, JDK 17, compile SDK 35, application ID `com.hfcaller`.
- Direct peer-to-peer transport remains the default: TCP 41693, mutual TLS, per-device Android Keystore identity and pinned peer fingerprint.
- Never add plaintext transport, permissive TLS, certificate-validation bypasses, or weaker cryptography.
- Preserve HFC1 manual pairing, queued delivery/acknowledgements, chat history, voice calling, and encrypted backup compatibility.
- Never send message bodies, images, audio, backups, recovery phrases, private keys, OAuth tokens, or the full address book to an account service.
- A cloud message/media relay is not approved.
- SMS registration and directory discovery are code foundations only. Do not deploy live SMS, select a paid provider, incur charges, or deploy paid hosting without explicit owner approval.
- Keep signing keys, OAuth secrets, provider credentials and machine-specific configuration out of Git.
- Device publication must be explicit and use a user-confirmed reachable endpoint. A private LAN address is not assumed to be internet-reachable.

## Completed and verified

- HTTPS client foundation for SMS verification, session refresh and explicitly selected phone-number lookup.
- Android Keystore AES-GCM storage for opaque authentication sessions.
- Arabic registration and per-contact lookup UI; manual HFC1 pairing remains available.
- Android foreground-service foundation for background connection, incoming-call alerts and private message notifications.
- Session refresh retries transient failures without deleting a valid local session and clears it only when the service rejects the refresh token with HTTP 401/403.
- Incoming-message transport event and Android instrumentation coverage.
- Run #57 on PR head `0e5509c7d4529c4c4796db1450058c04a324150f`: build, unit tests, lint, preview APK upload and emulator instrumentation tests passed.
- PR #2 merged to main as `3fb01ceedf2a6c8993202dda3cfdded4a8a5367c`.

## Current batch — explicit device publication

- Add an authenticated Android client for POST /v1/devices/publish and DELETE /v1/devices/{deviceId}.
- Bind the published device ID to the Android Keystore public-key fingerprint and fixed TCP port 41693.
- Require the user to enter the endpoint; reject loopback, unspecified and link-local addresses. Explain that LAN addresses are not internet-reachable by default.
- Provide explicit publish/update and unpublish controls; never publish automatically.
- Persist only the non-secret local display state (host and server lease expiry), not access tokens.
- Extend unit tests for fingerprint binding, fixed port, endpoint validation and server lease validation.
- Backend remains a contract only; no server is deployed and no SMS provider is configured.

## Remaining acceptance work

1. Complete CI for the device-publication batch and fix any failures.
2. Add a backend implementation only after owner approval of SMS scope, target countries, provider, hosting and cost. Keep server secrets in secret storage.
3. Test device publication and unpublication against an authorized staging service when available.
4. Test two physical Android phones: pairing, untrusted identity rejection, text/image delivery, voice calls, retry after network interruption, screen-off/background notifications and local encrypted backup/restore.
5. Configure and test Google Drive OAuth using the owner-controlled project and actual signing certificate; only drive.appdata scope is allowed.
6. Create a production-signed APK only after the owner supplies or configures the signing key securely and approves release.
7. Perform final security/privacy review and update this checkpoint with commit-specific evidence.

## Resume procedure

1. Read `AGENTS.md` and this checkpoint.
2. Fetch the latest main, active branch, pull requests and CI before every batch.
3. Continue the highest-priority unfinished task; do not recreate completed features.
4. Work on a focused codex/* branch, run build/unit/lint and emulator tests, inspect the full diff, then publish a coherent batch.
5. Update this checkpoint with exact commit, test outcomes, blockers and next action.
6. Never claim work continues after a chat ends unless a separately configured automation is actually running.
