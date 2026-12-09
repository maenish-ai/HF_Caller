# Backup privacy hardening — source review

Reviewed main commit `2fce880dbc567f972fc10ce73668ab3796b62526` on 2026-12-09.

- Android's system backup must not export the chat database, shared preferences or other app data outside the application's explicitly encrypted export. The manifest already disables automatic backup and cleartext transport. The previous XML explicitly excluded only the root domain; the new rules exclude all nine documented storage domains for legacy backup, modern cloud backup and device transfer.
- Source: https://developer.android.com/identity/data/autobackup (XML config syntax and domain definitions).
- No change to BackupCodec, file format, KDF, Drive appData scope, or local export/restore.
- Source verification of the three XML sections passed: each contains exactly the nine expected explicit exclusions and no include entries.
- Added BackupPrivacyTest instrumentation checks against packaged resources and application flags. Android CI and physical-device/OEM transfer tests are pending. This is defense in depth, not evidence of an actual prior disclosure or an independent audit.

Next: verify PR CI and merge only after build, unit tests, lint and emulator tests pass. Then record merge/CI in DEVELOPMENT_STATUS.md and TEST_EVIDENCE.md. Existing PR #5 is independent; avoid overwriting its checkpoint changes.
