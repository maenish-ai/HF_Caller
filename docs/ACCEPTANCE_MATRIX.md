# HF_Caller — Acceptance Matrix

| Capability | Acceptance evidence | Status |
|---|---|---|
| Android build / lint | GitHub Actions Run #57 completed successfully for PR head `0e5509c7d4529c4c4796db1450058c04a324150f`; Run #58 post-merge build/lint/unit stage also succeeded | Passed |
| HFC1 manual pairing | Android instrumentation test pairs two isolated identities and rejects an untrusted identity | Emulator passed; physical phones pending |
| Direct text/image transport | Instrumentation test verifies Arabic text, image bytes, acknowledgement/queue drain and incoming-message event | Emulator passed (Runs #66, #67, #68, #74, #75, #78, #80); physical phones pending |
| Voice calling | Direct mutual-TLS audio implementation and permission/foreground-service path exist | Physical two-phone audio test pending |
| Session encryption | Android Keystore AES-GCM storage instrumentation test verifies ciphertext does not expose access/refresh tokens and clear removes it | Emulator passed |
| SMS registration | HTTPS client, challenge expiry/resend policy and session handling exist | Client foundation only; live provider/backend not approved or deployed |
| Selected-number discovery | User-triggered single-contact lookup, E.164 validation and maximum-ten-number policy exist | Client foundation only; live backend not deployed |
| Device publication/unpublication | Authenticated publish/delete client, fingerprint/port binding, host validation and explicit UI | PR #3 merged after passing CI; live staging service validation pending |
| Background calls/messages | Foreground service, separate call/message notifications, no message preview and post-accept microphone activation | PR #4 Run #65 and receiver policy regression Run #67 passed; PR #9 Run #78 and main Run #80 passed; physical-device acceptance pending |
| Encrypted local backup | Existing authenticated backup codec and compatibility tests | PR #7 corrected full-backup omission; Run #74 and post-merge #75 passed emulator tests; physical restore pending |
| System backup privacy | PR #6 Run #68 passed packaged XML/manifest checks on Android emulator | Emulator passed; OEM device-transfer test pending |
| Google Drive backup | Drive appData integration and authorization flow exist | Owner OAuth project and signed-client verification pending |
| Cross-network reachability | Direct TCP transport requires reachable endpoint; no relay | Two-network physical test pending |
| Production signing/release | Owner-managed signing key and release process documented | Pending owner-controlled key and release approval |
| Independent security review | No independent audit report recorded | Pending |

| Automatic queued delivery | PR #12 runs #85/#86 passed build and emulator checks | Emulator passed; physical acceptance pending |
| Local membership, session and verification | PRs #14/#15/#17 backend test runs succeeded | Local policy only; no deployed service |
| Local history and search | PR #13 build/unit/lint succeeded; emulator dependency failure, rerun pending | Partial verification |
| Persistent drafts | PR #18 includes PR #16; Android CI #90 passed | Emulator passed; physical acceptance pending |
| Direct small files and HFB2 backup | PR #18 exact-head CI #90 passed | Emulator passed; physical acceptance pending |

| Trusted device proof and directory | Backend PR #20 CI #9 and main #10 passed real ECDSA and policy tests; PR #21 local JSON adapter CI #12 passed | Local backend merged; Android proof/HTTPS integration pending |
| Android device registration and call controls | PR #19 source and tests added | Android CI and physical tests pending |

| Local account API | PR #22 CI #14 passed invitation/pending/login/refresh/logout integration tests | Local backend merged; Android client and deployed service pending |

| Local authenticated administration | PR #24 CI #16 succeeded; merged | Local API verified; UI and deployment pending |

| Per-chat message notification mute | PR #25 migration and persistence tests passed #94 | Emulator verified |
| Admin member browsing | PR #26 backend CI #18 passed | Local API merged; UI/deployment pending |

A successful build is not equivalent to product acceptance. Do not promote any pending row to Passed without reproducible evidence tied to a commit and test run.

- Local service integration: PR #29 CI #20 passed, merged. Android client administration and draft failure regression awaiting Android CI. Physical acceptance not performed.

- PR #23 and #28 passed required Android CI and merged. Voice notes PR #30 and group roster PR #31 are source implementations with tests pending; physical acceptance and full group workflow remain unverified.

- PR #27, #30, #31 required Android CI passed and merged. Voice recording/playback and multi-device group acceptance remain untested physically. PR #32 durable roster, #33 packet and #34 interaction targeting tests awaiting CI; no live group messaging.

- PR #34 and #32 passed required Android CI and merged. #33, #35, #36, #37 staged group text and large file foundations await exact-head tests; no live group/large-file transport or physical acceptance yet.

- #33 and #36 required Android CI passed and merged; codec foundation only. #35/#37 CI pending; #38 wire adapter and #39 outgoing storage not yet tested. Live group/file feature and physical acceptance not complete.

- Group delivery storage #35 passed CI and merged. Initial group/file runtime source and UI exist in #41/#42, not yet tested/merged. #37/#38 CI pending; #39/#40 staged. No physical or production acceptance.

## Consolidated delivery acceptance
- Historical exact-head preview [#120](https://github.com/maenish-ai/HF_Caller/actions/runs/49466753415) passed; #119/#121 and main #118 also passed. These precede the new source changes and do not certify the current development tree.
- ChatStore v4–v6, conversation actions, authenticated edits/deletion, account privacy/device administration, individual video, call history/routes and group conference are implemented as development source with new tests authored but not yet executed. Current exact-head build, backend checks, Android unit/lint/instrumentation and physical acceptance remain pending.
- Mandatory feature implementation is still incomplete (see FEATURE_MATRIX.md). No final merge, production deployment, signing or full acceptance has occurred.
- New message signal/reply/receipt/pin and HFB3 identity-aware restore source with tests authored; not executed. Latest build and exact-head consolidated verification pending.
- File/group/chat content encryption and storage/gallery with automatic group delivery retry are implemented as unverified development source. Pending migration, integrity, key-loss, search/storage performance, background notification and physical-device tests. Full metadata confidentiality and complete backup coverage are not claimed.
- Ten media/privacy changes staged on canonical development branch; only pure Kotlin policy smoke executed (45 assertions), not Android acceptance. Hardware switching, permission revocation, rotation/crop and reconnect require Android tests and devices. No final merge.

- Dedicated direct screen sharing (HFC1 op13) source implemented with Android MediaProjection consent and recipient review. Pure framing/consent/runtime tests passed; synthetic paired TLS instrumentation authored only. Actual Android capture, permission, resize, screen lock/off, notification stop, decline, revocation, legacy interoperability and two-device tests remain pending.

- Local encrypted per-group history export/import, source-scoped read-only archives and explicit deletion source added. Codec and integrated encryption passed standalone JVM tests. Android migration, key loss, archive conflict rollback and SAF UI still need execution. No membership reactivation, combined Drive/group or large-file backup acceptance claimed.

- Local completed received-file HFLA export/import up to 32 MiB implemented in development source, isolated historical storage, no transfer replay. JVM codec passed; actual Android migration, provider, memory and device testing remain pending. Outgoing payloads already discarded at completion cannot be recovered; combined Drive backup remains pending.


- Local group message retention (development schema v10): per-device 1/7/30-day setting for future group texts; incoming deadline starts at receipt, outgoing deadline only after all recipient ACKs; bounded replay tombstones and local-only UI disclosure. Standalone Kotlin policy harness passed 532 assertions; reduced SQLite schema/history/ACK/expiry/cleanup fixture passed 14 assertions, including ciphertext-sized encrypted replay-witness storage; bilingual resource check found all seven new keys in both locales with no duplicates or placeholder mismatches. Android migration/delivery/replay/cap and bounded 25-row scan instrumentation tests are authored but not executed. Full Gradle build, lint, emulator and physical acceptance remain pending.


- 2026-12-17 HFGA/HFLA hardening: JUnit and Android test source added for strict UTF-8, fixed-field length bounds, v1/v2 archive compatibility, canonical order, authenticated tampering, device-key isolation, restore rollback, idempotence and the 129-chunk HFLA section boundary. Authored only; not executed. Full Gradle build, Android instrumentation, lint, Drive OAuth/provider and physical acceptance remain pending.
