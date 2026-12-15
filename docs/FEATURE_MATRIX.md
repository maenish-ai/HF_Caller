# Master feature matrix
| Workstream | State | Evidence / next gate |
|---|---|---|
| Existing PRs #10/#11 | Merged | CI #83/#82 and main #84 green |
| Goal persistence | Implemented | GOAL.md |
| Networking / delivery retry | Merged; Android CI verified | PR #12, runs #85/#86 |
| Local search/history | Merged; Android CI verified | PR #13, run #87 retry passed |
| Media/files and rich messaging | Small files/drafts merged; voice notes implemented | PR #30 CI pending; larger resumable files/rich messages pending |
| Private groups | Signed roster foundation merged; durable store and packet implemented | PR #31 #104 passed; PR #32/#33 pending, group transport/UI pending |
| Voice improvements/video/group calls | Outgoing audio mute merged | Android CI #93 passed; physical audio acceptance pending; video/groups remain pending |
| Membership service and admin | Local account/device APIs merged; Android integration coded | PR #14/#15/#17/#20/#21/#22; Android CI, admin API and deployment pending |
| Local storage/backup | Drafts and HFB2 merged | PR #18 #90 green; large backups pending |
| Security/privacy | Existing partial | Threat model, tests and independent audit |
| Localization/UX | Pending | Arabic/English, accessibility and themes |
| Two-device acceptance | Blocked | Requires physical phones and separate networks |
| Live SMS / hosting / Drive / signing | Blocked | Owner configuration and separate approval |
| Cloud relay | Not approved | Direct model remains default |

| Local authenticated administration | Merged; backend CI passed | PR #24 #16; administrator UI and deployment pending |

| Per-chat message notification mute | Merged; CI passed | PR #25 #94; schema v3 and local preference only |
| Admin member browsing and role discovery | Merged; backend CI passed | PR #26 #18; Android admin UI pending |

| Android membership administration | Merged; Android CI passed | PR #27 #103; no external service deployed |
| Draft enqueue atomic failure handling | Merged; CI passed | PR #28 #97 |
| Integrated local account service | Merged; integration CI passed | PR #29 backend #20; no HTTP listener |

| Invitation registration Android | Merged; CI passed | PR #23 #98; real provider not enabled |
| Foreground voice notes | Merged; Android CI passed | PR #30 #101; physical microphone and playback acceptance pending |
| Signed group roster foundation | Merged; Android CI passed | PR #31 #104; no group content delivery yet |

| Durable private group roster store | Merged; Android CI passed | PR #32 #109 retry; no transport/UI |
| Group text packet codec | Merged; Android CI passed | PR #33 #113; no live transport |
| Media/call request peer binding | Merged; Android CI passed | PR #34 #106 |

| Group text delivery database | Merged; Android CI passed | PR #35 #116 retry; runtime staged |
| Large file manifest and chunk codec | Merged; Android CI passed | PR #36 #111; 32 MiB/64 KiB, no transport |
| Durable large file receive staging | Implemented; stacked CI pending | PR #37; no sender/network/UI |

| Group negotiated wire adapter | Implemented; Android CI pending | PR #38 #119; runtime staged |
| Outgoing resumable file snapshot | Implemented; stacked CI pending | PR #39; no network/UI |

| Large-file negotiated wire exchange | Implemented; stacked CI pending | PR #40; offer/chunk/finish |
| Direct private group runtime and UI | Implemented in development; untested | PR #41; manual invitation/update, text/delivery; physical acceptance pending |
| Direct large-file runtime and UI | Implemented in development; untested | PR #42; manual transfer/accept/pause/export; physical acceptance pending |
