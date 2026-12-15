# Master feature matrix

The 2026-12-15 owner delivery override supersedes incremental main merges. States below distinguish historical verified main/preview code from newer unverified development source. No partial PRs or per-feature comprehensive CI. Main remains `f04cb41e634381790a56974f804dcbd19e431db1` until the complete approved candidate passes required consolidated pre-merge gates.

| Workstream | Current state | Remaining implementation / acceptance |
|---|---|---|
| Direct pairing and authenticated transport | Existing main verified; development expands operations | Cross-network/physical tests; NAT reachability without unapproved relay; recovery and performance |
| One-to-one text, images, voice notes, small files, retry, history/search/drafts/mute | Existing main implemented and CI verified | Full regression and physical acceptance |
| Private groups and large resumable files | Combined runtime preview #120 passed on prior exact head; file staging #121 and group wire #119 passed | Group retry and generic new-message/file-offer notifications added; local group notification mute implemented in development source; authenticated incomplete-transfer remote cancel added with durable ACK; durable automatic signed roster distribution for new changes added; legacy revision gaps/rejoining recovery, storage and backup integration, full latest-tree tests |
| Conversation organization and message actions | Development source: pin/archive/block/unread/local delete, forwarding, quoted reply, authenticated edit/delete with durable revision ACK | Development adds structured replies, reactions, opt-in explicit read receipts and message pinning; foreground typing and local-only retention added; synchronized disappearing messages, latest tests and legacy-peer behavior remain |
| Individual voice/video calls | Existing voice main verified; new foreground direct video, call history, route and continuity source | Latest build/tests; Camera2 orientation/quality, adaptive media and device lifecycle/permission acceptance |
| Group calls | New bounded 2–4-member direct mesh source, explicit invitations, local PCM mixing and optional camera | Latest build/tests, multi-device media acceptance, group history and robust reconnection/quality; screen sharing remains pending |
| Account and administration | Existing local service and Android admin integration verified; new invitation/device proof budgets, own-device list/revocation and logout source | Backend/Android consolidated tests, recovery/profile/privacy completion, owner-approved staging/live service |
| Local storage, encryption and backup | Existing session Keystore; HFB3 source with HFB1/HFB2 compatibility and DB v4–v10 migrations | File/group/chat payload, edit and draft encryption with transactional migrations added; metadata protection, remaining metadata/group/large-file backup migration and restore, logical storage overview and per-chat media gallery added; Drive OAuth and device migration |
| App privacy | Development device-credential lock, FLAG_SECURE, local blocking/logout gate | Lock lifecycle tests, full data-at-rest threat model, review permission/notification privacy; no instant remote revocation claim |
| Localization and UX | Arabic baseline and new system dark theme | Complete English/Arabic strings, LTR/RTL and accessible responsive layouts |
| Quality/reliability | Historical CI evidence preserved, new test sources authored | Consolidated backend/unit/build/lint/emulator/UI/security/performance tests on exact candidate |
| Physical acceptance and production readiness | Not completed | Actual devices/networks, independent review, approved SMS/hosting/OAuth/signing; do not claim complete |
| Cloud relay | Not approved | No cloud media/message relay, TURN or automatic router changes |

Older individual PRs and runs remain historical evidence in TEST_EVIDENCE.md. All remaining implementation belongs to the single canonical branch.