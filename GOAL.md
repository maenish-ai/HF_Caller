# MASTER GOAL — HF_Caller Complete Development
Owner approved 2026-12-14. Repository: https://github.com/maenish-ai/HF_Caller. Target: main. Development: codex/hf-caller-master-development.

## 1. Primary objective
Transform HF_Caller into a professional, secure, private communication platform for a restricted authorized community, comparable in functionality to modern messaging apps. Execute production-quality code, tests, security review, documentation and verified GitHub merges, not merely planning.

## 2. Initial repository audit
Read latest branches, commits, PRs, issues, CI, AGENTS.md, README.md, MASTER_PROJECT_SPEC.md, DEVELOPMENT_STATUS.md, ACCEPTANCE_MATRIX.md, DECISIONS_LOG.md and TEST_EVIDENCE.md. Inspect source, database, protocols, cryptography, permissions and dependencies. Review PR #10 and #11, verify exact heads and CI, resolve conflicts and merge safely. Identify completed, defective, incomplete and missing functionality. Preserve existing functionality, data and identity.

## 3. Persistent goal management
Maintain GOAL.md, docs/MASTER_DEVELOPMENT_PLAN.md, DEVELOPMENT_STATUS.md, FEATURE_MATRIX.md, ACCEPTANCE_MATRIX.md, TEST_EVIDENCE.md, SECURITY_REVIEW.md and DECISIONS_LOG.md (all except GOAL.md under docs). Track Pending, In Progress, Implemented, Tested, Verified, Merged and Blocked. Update exact checkpoint after every batch; resume from verified GitHub state after interruptions.

## 4. Development rules
Preserve API 26+, com.hfcaller, JDK 17, SDK compatibility, HFC1, Keystore identities, direct mutual TLS/pinning and backup compatibility. Incremental modular architecture, separation of concerns, maintained dependencies and license/security review. Prefer open-source/free solutions. No secrets, force-push, CI bypass, unexecuted-test claims or silent migrations.

## 5. Private membership
Implement invitation-only membership, expiring single-use codes and QR, admin approval, admin/moderator/member roles, allowlists, suspension/revocation, secure sessions, registered trusted devices, profiles/avatars, privacy controls and recovery. Enforce server-side authorization. Preserve HFC1 manual offline pairing and distinguish it from verified community membership. Administrators never access private messages, backups or private keys. Local/mock service until production approval.

## 6. Communication and networking
Preserve current authenticated direct transport. Improve connection establishment, network detection and transitions, timeouts, reconnect, ACKs, duplicate protection, persistent queues, exponential backoff, interrupted transfer recovery, low-bandwidth operation, diagnostics, IPv4/IPv6 where feasible and peer authentication. Evaluate reviewed ICE/STUN and WebRTC direct NAT traversal. P2P default; no TURN/cloud content relay/server message storage/automatic router configuration without explicit approval. Document reachability limits.

## 7. Messaging
Implement individual and private group text, voice notes, images, videos, files, progress/pause/cancel/resume where supported, reply, forward, edit, delete locally and authenticated delete for everyone (document limitations), reactions, delivery states, optional read receipts, typing, timestamps, search, pinned messages/conversations, archive, mute, unread counters, drafts, optional disappearing messages, media galleries, blocking. Validate integrity, authorization, sizes/types, safe filenames and storage bounds; prevent duplicates, traversal, unauthorized modification and uncontrolled storage growth. Reviewed group membership/key protocols; no custom cryptography.

## 8. Calling
Improve individual audio; implement individual video, group audio/video within validated direct-network capacity, incoming/accept/reject/missed notifications, history, mute, camera controls, speaker/Bluetooth routing, adaptive quality, echo/noise processing where supported, quality indicators, reconnect, explicit-consent screen sharing, foreground service/lifecycle. Evaluate WebRTC/Opus. Preserve end-to-end authentication and encryption; no covert capture or recording; obey Android permissions and background restrictions.

## 9. Storage and backup
Safe schema migrations, indexed search, pagination, persistent queues, encrypted sensitive local storage, media/cache/storage controls, backup integrity/versioning, encrypted export/restore and Drive appData, bounded-memory large backups, transactional idempotent restoration, duplicate prevention, safe device migration/re-pairing. Preserve existing encrypted backups. Never export private identity keys or plaintext recovery phrases. Verify OAuth/signed-device acceptance separately.

## 10. Security and privacy
Threat model and review mutual TLS/pinning, Keystore, established E2EE protocols where needed, secure group keys, verification/key-change warnings, session expiration/revocation, replay protection, access controls, PIN/biometric app lock, private notifications, rate limits, abuse controls, redacted logs, dependency vulnerabilities, input validation, file safety, backup authentication and private discovery. No plaintext fallback, trust bypass, full address-book upload or false independent-audit claim.

## 11. UI/UX
Original Arabic/English interface with RTL/LTR, light/dark themes, responsive accessible layouts, chat list and chat, calls, groups, contacts, profiles/settings, privacy/security, backup/storage, invitations/membership, clear error/loading and connection indicators, font accessibility. No fake or placeholder production buttons.

## 12. Account service and administration
Implement provider-independent local/test account service subject to AGENTS.md: SMS interface, dev-only mock, invitation validation, account authorization, device registration, token issue/rotation, revocation, selected-contact discovery, device publication/unpublication, privacy-preserving lookup, call coordination metadata, administrative membership, rate limits/audit events, API integration tests. No mock SMS in production or service access to conversation contents. Live SMS, external deployment, paid hosting and production infrastructure require separate owner approval of provider, countries, cost and hosting.

## 13. Performance and reliability
Optimize startup, memory, battery, background services, large histories, media/cache, transfers, DB queries, traffic and APK size where practical. Test weak networks, low storage, denied permissions and lifecycle; prevent crashes, ANRs, corruption and avoidable data loss.

## 14. Automated tests and CI
Unit, migration, integration, instrumentation, UI, protocol, auth/access, encryption/integrity, messaging/file/group, calls, backup/restore, regression and performance tests. Run ./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug and where emulator is available ./gradlew :app:connectedDebugAndroidTest. Maintain GitHub Actions and preview APKs; investigate/fix failures; never disable meaningful tests to turn CI green.

## 15. Physical acceptance
Reproducible procedures: two actual Android devices on same Wi-Fi and separate networks; text/media/files/group, voice/video, background/screen-off, reconnect, denied/revoked permission, encrypted restore, account/device revocation and Drive. Report actual device models, versions, networks, commit and results; unavailable tests blocked, never passed.

## 16. Git and delivery
Small reviewable batches: inspect, implement, test, fix, review, commit, push, checkpoint, continue. PR to main and merge only when checks pass and change is safe. Verify post-merge CI/source. Keep preview APK; no stable release/production signing without owner consent. Clean unnecessary completed workflow runs, preserve referenced test evidence, active/latest relevant runs and required APK artifacts; no deletion of workflow definitions or active runs.

## 17. Autonomous execution
Owner authorizes ordinary implementation/refactoring/testing/debugging/documentation/development commits and verified merges. Do not stop after plan, single feature or batch; no repetitive approvals for routine technical decisions. Continue independent executable work if another task blocked. Respect separate financial, deployment, credentials, signing and content-relay approval boundaries. If execution limits interrupt, persist exact checkpoint/evidence/blockers/next step and resume next authorized session. Never claim background work.

## 18. Definition of done
All approved mandatory features implemented, required tests pass, existing functionality preserved, security/privacy regressions fixed, DB/backup compatibility verified, accurate docs, CI green, verified changes merged to main, tested preview APK available, physical acceptance satisfied and separately authorized integrations validated. Separate implementation completion from production readiness; never claim 100% with unresolved mandatory criteria.

END OF MASTER GOAL.

## Owner delivery override — 2026-12-15
Complete all remaining approved implementation on the canonical development branch only. Preserve existing work and reconcile stacked branches into this branch, not into main. Internal checkpoints and necessary local checks are allowed; do not request Resume or report every small batch. Do not merge partial changes or trigger comprehensive CI for each small edit. Once the complete GOAL implementation and required pre-merge safety gates are verified, integrate the complete candidate into main once. Run comprehensive post-merge tests on main and fix verified failures. Branch protection, security, consent and honest external acceptance gates remain binding. This supersedes earlier incremental-main-merge instructions. Report only final delivery or a genuine owner-action blocker.
