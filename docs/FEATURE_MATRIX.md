# Master feature matrix
| Workstream | State | Evidence / next gate |
|---|---|---|
| Existing PRs #10/#11 | Merged | CI #83/#82 green; main #84 pending at checkpoint |
| Goal persistence | Implemented | GOAL.md |
| Networking / delivery retry | Implemented; local policy smoke passed | aec19b25d3c0c0ee0498b34e3ff0eae2bc2c0bcd; Android CI pending |
| Local search/history | Implemented on stacked branch; local SQLite smoke passed | 3b0e33dd46fc0630ec9502ac80eb6458e0d1d81f; Android CI pending |
| Media/files and rich messaging | Pending | Versioned protocol + compatibility |
| Private groups | Pending | Reviewed authorization and group key design |
| Voice improvements/video/group calls | Pending | Reviewed direct transport and physical tests |
| Membership service and admin | Local policy core merged and CI verified | PR #14; API/session/SMS/device integration pending |
| Local storage/backup | Existing partial | Preserve current backup; expand and test |
| Security/privacy | Existing partial | Threat model, tests and independent audit |
| Localization/UX | Pending | Arabic/English, accessibility and themes |
| Two-device acceptance | Blocked | Requires physical phones and separate networks |
| Live SMS / hosting / Drive / signing | Blocked | Owner configuration and separate approval |
| Cloud relay | Not approved | Direct model remains default |
