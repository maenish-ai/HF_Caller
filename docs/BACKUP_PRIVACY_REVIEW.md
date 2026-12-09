# Backup privacy hardening — source review

Reviewed main commit `2fce880dbc567f972fc10ce73668ab3796b62526` on 2026-12-09.

- Android's system backup must not export the chat database, shared preferences or other app data outside the application's explicitly encrypted export. The manifest already disables automatic backup and cleartext transport. The previous XML explicitly excluded only the root domain; the new rules exclude all nine documented storage domains for legacy backup, modern cloud backup and device transfer.
- Source: https://developer.android.com/identity/data/autobackup (XML config syntax and domain definitions).
- No change to BackupCodec, file format, KDF, Drive appData scope, or local export/restore.
- Source verification of the three XML sections passed: each contains exactly the nine expected explicit exclusions and no include entries.
- Added BackupPrivacyTest instrumentation checks against packaged resources and application flags. Android CI Run #68 passed on PR #6 head `09c363c6b17b5610a167c578d1dc2037e89c6f83`; physical-device/OEM transfer tests remain pending. This is defense in depth, not evidence of an actual prior disclosure or an independent audit.

Merged via PR #6 at `573ab186d09d68558b71a54aedf9389de8ea3ca1`. Post-merge CI and physical transfer acceptance remain separate gates.
