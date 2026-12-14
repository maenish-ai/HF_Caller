# Master feature matrix
| Workstream | State | Evidence / next gate |
|---|---|---|
| Existing PRs #10/#11 | Merged | CI #83/#82 and main #84 green |
| Goal persistence | Implemented | GOAL.md |
| Networking / delivery retry | Merged; Android CI verified | PR #12, runs #85/#86 |
| Local search/history | Merged; Android CI verified | PR #13, run #87 retry passed |
| Media/files and rich messaging | Small-file and draft implementation merged | PR #18 #90 green; large files/rich messages pending |
| Private groups | Pending | Reviewed authorization and group key design |
| Voice improvements/video/group calls | Outgoing audio mute implemented on stacked branch | Unit/Android CI and physical audio acceptance pending; video/groups remain pending |
| Membership service and admin | Local account/device APIs merged; Android integration coded | PR #14/#15/#17/#20/#21/#22; Android CI, admin API and deployment pending |
| Local storage/backup | Drafts and HFB2 merged | PR #18 #90 green; large backups pending |
| Security/privacy | Existing partial | Threat model, tests and independent audit |
| Localization/UX | Pending | Arabic/English, accessibility and themes |
| Two-device acceptance | Blocked | Requires physical phones and separate networks |
| Live SMS / hosting / Drive / signing | Blocked | Owner configuration and separate approval |
| Cloud relay | Not approved | Direct model remains default |

| Local authenticated administration | Merged; backend CI passed | PR #24 #16; administrator UI and deployment pending |

| Per-chat message notification mute | Implemented; CI pending | PR #25 #94; schema v3 and local preference only |
| Admin member browsing and role discovery | Merged; backend CI passed | PR #26 #18; Android admin UI pending |
