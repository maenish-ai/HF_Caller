# HF_Caller — Test Evidence

## PR #2 product-foundation batch
- Tested commit: `0e5509c7d4529c4c4796db1450058c04a324150f`.
- GitHub Actions Run #57: [workflow](https://github.com/maenish-ai/HF_Caller/actions/runs/48001938027).
- `verify`: Android assemble, unit tests and lint completed with BUILD SUCCESSFUL; preview APK artifact uploaded.
- `android-instrumented`: `:app:connectedDebugAndroidTest` completed with BUILD SUCCESSFUL.
- Exact per-test counts were not captured in the retained job log; do not infer them.

## Post-merge validation
- Main commit: `3fb01ceedf2a6c8993202dda3cfdded4a8a5367c`.
- GitHub Actions Run #58: [workflow](https://github.com/maenish-ai/HF_Caller/actions/runs/48013832615).
- `verify`: build, unit tests and lint succeeded; preview APK artifact uploaded.
- `android-instrumented`: failed during dependency resolution because Maven Central returned HTTP 429 for multiple dependencies. The log does not show an instrumentation assertion failure; emulator tests could not complete in this run.
- Workflow cache and job ordering were adjusted in the current branch to reduce repeated/concurrent dependency downloads. Re-run CI before merging.

## PR #3 and #4
- PR #3 head `43d0be65515daeabb7125343b5dd73071876ccf7`: Run #63 passed; merged to main at `9c8e8908f648faefaf7b6da39a96e7d1447d7f38`.
- Post-merge [Run #64](https://github.com/maenish-ai/HF_Caller/actions/runs/48228752999): verify failed on Maven Central HTTP 429 dependency resolution; emulator job skipped.
- PR #4 head `7cee93a9df97530a01f7c9f28c9a7c07b4d3fd4c`: [Run #65](https://github.com/maenish-ai/HF_Caller/actions/runs/48228837134) verify and android-instrumented jobs succeeded; preview APK uploaded; attach-preview skipped. Merged at `2fce880dbc567f972fc10ce73668ab3796b62526`.
- [Run #66](https://github.com/maenish-ai/HF_Caller/actions/runs/48230283427): completed successfully: verify, android-instrumented and attach-preview.

## Receiver regression batch
- Source integration commit `69d4e2d3ec0609a6bb77730791707663e18e07ea`.
- Local standalone Kotlin compiler and smoke harness: all four receiver policy cases passed (START, KEEP, STOP while running, STOP while stopped).
- Added corresponding JUnit tests. [Run #67](https://github.com/maenish-ai/HF_Caller/actions/runs/48230513465) completed successfully on PR #5 head `b43c8b579033c5e0241d323e6959b3ea2f8a3bcc`; merge `6c469c89fcf1920610379e262aa775c02303c278`. Physical device testing not performed.

## Backup privacy batch
- [Run #68](https://github.com/maenish-ai/HF_Caller/actions/runs/48230982855) passed verify and android-instrumented jobs on PR #6 head `09c363c6b17b5610a167c578d1dc2037e89c6f83`; merge `573ab186d09d68558b71a54aedf9389de8ea3ca1`.
- Post-merge [Run #70](https://github.com/maenish-ai/HF_Caller/actions/runs/48231775404) completed successfully.

## Backup restore regression batch
- Test source commit `f8e51bf4de8c7b31df4724a6d02eb5239f8713d0`: added three instrumented restore tests. [Run #71](https://github.com/maenish-ai/HF_Caller/actions/runs/48231912629) passed verify; instrumentation failed one of eight tests (full restore expected 2 messages, got 0). No physical-device acceptance claimed.

- Fix `f7c229d9c9d57106a14d7f5ff2f0343f2e2ab16c`: cast bound backup mode to INTEGER; reject invalid mode. Test `e17b6f58ee437b336c41a9180b1e5f7d1bc1e8f7`: separate export modes. Local Python SQLite reproduced the original failure and passed corrected selection for modes 1, 2, 3. Android retest completed successfully.

- [Run #74](https://github.com/maenish-ai/HF_Caller/actions/runs/48232907423) on PR #7 head `e61e786db2fcae1b19a7ea3f94b08ffadd7001ca`: latest verify and android-instrumented jobs succeeded, including their build and test steps. PR merged at `b08f7f9dc5fa4f84849282a845e844dffbbf9a91`.
- [Run #75](https://github.com/maenish-ai/HF_Caller/actions/runs/48241914376) on that main commit: verify, android-instrumented and attach-preview succeeded. Physical acceptance remains pending.


## PR #8 documentation CI and PR #9 delivery retry
- PR #8 merged at main commit `126486669b034c51fc6a0efaf8c74ebcf7caf035`; workflow path filters now include `docs/**` and `AGENTS.md`.
- PR #9 test commit: `6961823ee7f14dfb1f0cd5363d7084735a58f4f8`; merged at `08ef6433028947d09a439ef8cb3fbafaae97be86`.
- [Run #78](https://github.com/maenish-ai/HF_Caller/actions/runs/48420613505) on PR #9: `verify` and `android-instrumented` succeeded; `attach-preview` was skipped.
- The instrumented delivery retry test exercises a failed TLS connection retaining the queued message, then a retry when the receiver already stores the message ID (simulated lost ACK); it verifies queue drain, delivered state and no duplicate. It does not replace a physical interrupted-network test.
- [Run #80](https://github.com/maenish-ai/HF_Caller/actions/runs/48485521429) on main `126486669b034c51fc6a0efaf8c74ebcf7caf035`: `verify`, `android-instrumented` and `attach-preview` all succeeded.
- No two-physical-phone test or independent security audit is claimed.

## Master development kickoff
- [Run #83](https://github.com/maenish-ai/HF_Caller/actions/runs/48633734536) (PR #10 head `698dc8ca8172b960634219f877a5acdebe9c7d33`) and [Run #82](https://github.com/maenish-ai/HF_Caller/actions/runs/48633260187) (PR #11 head `4ac9f856e3099e2d9022bf0390572b2526471f03`): verify and instrumentation successful; attach-preview skipped as expected. PR #10 and #11 merged. New source batch `aec19b25d3c0c0ee0498b34e3ff0eae2bc2c0bcd`: local standalone Kotlin retry smoke test passed; exact-head Android CI pending. No device acceptance claimed.

- Local SQLite smoke for history source `3b0e33dd46fc0630ec9502ac80eb6458e0d1d81f`: 65 messages sharing a timestamp paginated 30/30/5 with no duplicate; peer isolation, Arabic literal and ASCII-case-insensitive search, percent literal and injection-like input passed. Instrumented Android tests added; not yet run. Cleanup runs [1](https://github.com/maenish-ai/HF_Caller/actions/runs/49370904616) and [2](https://github.com/maenish-ai/HF_Caller/actions/runs/49371569380) completed successfully (55 old runs removed).

- Main Android [Run #84](https://github.com/maenish-ai/HF_Caller/actions/runs/49370762998) passed on PR #11 merge. Backend [PR CI](https://github.com/maenish-ai/HF_Caller/actions/runs/49372217184) and [main CI](https://github.com/maenish-ai/HF_Caller/actions/runs/49372357178) succeeded; no production or physical acceptance asserted.

- [Run #85](https://github.com/maenish-ai/HF_Caller/actions/runs/49371383598) and [#86](https://github.com/maenish-ai/HF_Caller/actions/runs/49372970218) succeeded for #12 and post-merge main. [Session PR](https://github.com/maenish-ai/HF_Caller/actions/runs/49373208350), [session main](https://github.com/maenish-ai/HF_Caller/actions/runs/49373467640), [verification PR](https://github.com/maenish-ai/HF_Caller/actions/runs/49373706564), [verification main](https://github.com/maenish-ai/HF_Caller/actions/runs/49373835913) succeeded. [Run #87](https://github.com/maenish-ai/HF_Caller/actions/runs/49373032899) initial instrumentation did not run tests due to unresolved UTP dependency; rerun requested. Integrated Android changes #16/#18 have tests written, not yet verified.

- [Run #88](https://github.com/maenish-ai/HF_Caller/actions/runs/49374745754) passed build/unit/lint and instrumentation on original #18 head; branch reconciliation preserved tree; [Run #90](https://github.com/maenish-ai/HF_Caller/actions/runs/49376300457) pending. [Device policy CI](https://github.com/maenish-ai/HF_Caller/actions/runs/49376201398) passed initial synthetic policy tests; updated proof implementation and Android Keystore instrumentation tests not yet verified.

- [Backend PR #20](https://github.com/maenish-ai/HF_Caller/actions/runs/49376595742), [main](https://github.com/maenish-ai/HF_Caller/actions/runs/49376837816), and [PR #21](https://github.com/maenish-ai/HF_Caller/actions/runs/49377184422) passed. Main Android #89 initial emulator job was blocked by Maven 429 before assertions; failed job rerun requested. Android proof source `45ed15a167c570754ffd775a782012fea2766be6` has tests written but not yet run.

- [Android Run #90](https://github.com/maenish-ai/HF_Caller/actions/runs/49376300457) passed exact-head PR #18, merged. [Main #89](https://github.com/maenish-ai/HF_Caller/actions/runs/49375314962) rerun passed; [backend main #13](https://github.com/maenish-ai/HF_Caller/actions/runs/49377375843) passed. [Account API CI #14](https://github.com/maenish-ai/HF_Caller/actions/runs/49378199634) passed. PR #19/#23 Android tests still pending at checkpoint.

- [Account backend main #15](https://github.com/maenish-ai/HF_Caller/actions/runs/49378501306) passed. [Admin API CI #16](https://github.com/maenish-ai/HF_Caller/actions/runs/49378905168) and [Android #92](https://github.com/maenish-ai/HF_Caller/actions/runs/49378648150) pending at checkpoint.

- [Admin API CI #16](https://github.com/maenish-ai/HF_Caller/actions/runs/49378905168) passed exact head and PR #24 merged. Main post-merge: completed/success [CI](https://github.com/maenish-ai/HF_Caller/actions/runs/49379031585).

- [Main Android #91](https://github.com/maenish-ai/HF_Caller/actions/runs/49377931518) passed. [#92](https://github.com/maenish-ai/HF_Caller/actions/runs/49378648150) had one failing test (StackOverflowError) out of 16 emulator tests; build/unit/lint passed. Fixed verifier helper; [#93](https://github.com/maenish-ai/HF_Caller/actions/runs/49379994413) and [#94](https://github.com/maenish-ai/HF_Caller/actions/runs/49380204830) pending. [Admin browsing CI #18](https://github.com/maenish-ai/HF_Caller/actions/runs/49380331709) succeeded; PR #26 merged.

- PR #19 [Android #93](https://github.com/maenish-ai/HF_Caller/actions/runs/49379994413) and PR #25 [Android #94](https://github.com/maenish-ai/HF_Caller/actions/runs/49380204830) passed all required checks and merged. [Backend main #19](https://github.com/maenish-ai/HF_Caller/actions/runs/49380465752) passed. #23 exact-head CI pending.

- [Android #98](https://github.com/maenish-ai/HF_Caller/actions/runs/49382072921) and [#97](https://github.com/maenish-ai/HF_Caller/actions/runs/49381930710) pending. PR #27 tests written, not yet executed. [Backend #20](https://github.com/maenish-ai/HF_Caller/actions/runs/49382235167) passed full lifecycle and existing regression tests; PR #29 merged.

- [Android #97](https://github.com/maenish-ai/HF_Caller/actions/runs/49381930710) and [#98](https://github.com/maenish-ai/HF_Caller/actions/runs/49382072921) passed, #28/#23 merged. [Main #96](https://github.com/maenish-ai/HF_Caller/actions/runs/49381675279) and [backend main #21](https://github.com/maenish-ai/HF_Caller/actions/runs/49382331272) passed. Main #100, admin #103 and voice #101 pending. Group latest head 6e7fad98ac8676afff6e94a31881300de7fda315 requires new CI after immutable snapshot hardening. No physical audio/group tests performed.

- Main #100 passed. PR #30 [#101](https://github.com/maenish-ai/HF_Caller/actions/runs/49389661095) passed; merged. PR #27 [#103](https://github.com/maenish-ai/HF_Caller/actions/runs/49390103571) and PR #31 [#104](https://github.com/maenish-ai/HF_Caller/actions/runs/49390152753) failed instrumented dependency resolution on first attempt, then passed rerun of failed jobs; merged. PR #32/#33 tests not yet run; #34 [#106](https://github.com/maenish-ai/HF_Caller/actions/runs/49399033699) pending. Physical acceptance not performed.

- PR #34 [#106](https://github.com/maenish-ai/HF_Caller/actions/runs/49399033699) passed and merged. Main [#108](https://github.com/maenish-ai/HF_Caller/actions/runs/49399439399) passed. PR #32 [#109](https://github.com/maenish-ai/HF_Caller/actions/runs/49399648180) verify passed, first emulator failed on HTTP 429, failed-job retry succeeded; merged. #33 [Android #113](https://github.com/maenish-ai/HF_Caller/actions/runs/49460116211) in_progress/pending; #36 [Android #111](https://github.com/maenish-ai/HF_Caller/actions/runs/49459770730) in_progress/pending. PR #35/#37 tests authored, not run. Physical acceptance not performed.

- PR #33 [#113](https://github.com/maenish-ai/HF_Caller/actions/runs/49460116211) and PR #36 [#111](https://github.com/maenish-ai/HF_Caller/actions/runs/49459770730) exact-head verify and instrumented passed; merged. Main #112 passed. Main #115, PR #35 #116 and PR #37 #117 pending. #38/#39 tests authored, not run. No physical tests.

- #35 [#116](https://github.com/maenish-ai/HF_Caller/actions/runs/49463310065) exact-head required checks passed on retry, merged. #37 [#117](https://github.com/maenish-ai/HF_Caller/actions/runs/49463327426) first two emulator attempts failed external Maven 429 before assertions, third requested. [Android #117](https://github.com/maenish-ai/HF_Caller/actions/runs/49463327426) in_progress/pending attempt 3; [Android #118](https://github.com/maenish-ai/HF_Caller/actions/runs/49466144643) in_progress/pending attempt 1; [Android #119](https://github.com/maenish-ai/HF_Caller/actions/runs/49466273541) in_progress/pending attempt 1. #40/#41/#42 integration and loopback tests authored but not run. No physical tests.

## Latest verified historical runs before consolidated development
- [#118](https://github.com/maenish-ai/HF_Caller/actions/runs/49466144643) completed/success on main `f04cb41e634381790a56974f804dcbd19e431db1`.
- [#119](https://github.com/maenish-ai/HF_Caller/actions/runs/49466273541) completed/success on `53d56d37226997b755f5b415ad4624277b32a0d9`.
- [#120](https://github.com/maenish-ai/HF_Caller/actions/runs/49466753415) completed/success on combined preview `1c3825fd26761617ea414d9ab6b23bc5fa64285b`.
- [#121](https://github.com/maenish-ai/HF_Caller/actions/runs/49466948615) completed/success on `e8716a85ab7082c59de77eb3c9d67bd1b57de207`.
- Intermediate PRs #37–#43 were closed without merging after verifying all heads were ancestors of canonical development. Evidence retained. New canonical changes through `fb7504a1911ab513481866aa233b7518aeca5fd7` have not been run through comprehensive CI. No physical-device tests claimed.
- Message signal and HFB3 restore/version authentication regression tests authored. No current-turn CI/test success claimed; historical runs unchanged.
- New record encryption, key-loss, migration, decrypted search, media/gallery, group retry eligibility and duplicate file-offer regression source authored; no current exact-head Android/CI execution. Prior successful historical runs do not verify this newer candidate.
- Group notification mute persistence, duplicate silence, history retention and schema v3→v4 ciphertext-preserving migration instrumentation tests authored; not executed. No new comprehensive CI.

- Local SQLite group mute smoke: 5 assertions passed; not an Android test. Added remote file cancellation store and pinned-TLS loopback regression tests; authored only, not executed. No consolidated CI.

- Group roster encrypted outbox persistence/removal fan-out and wire ACK source tests authored, not executed. Local SQLite mute smoke rerun: five assertions passed. No Android or physical device results for current tree.

- Standalone Kotlin/JVM smoke of GroupRosterWire from `bf4393300edd1b874c3d8d92efb03747f6f58da4` with PendingRoster/codec-limit stubs passed framing, commit-before-ACK, exact ACK digest, corrupted ACK rejection. Independent-group retry instrumentation source added, not run. No Android CI.

- Actual local Kotlin/JVM compile and standalone execution of CallMediaPolicy source (Git blob 0398840509c38762eba71c3373bea263a6c958d1): PASS 45 assertions (32 front/back rotation combinations, invalid rotation, crop validation, short transfer, cancellation/authorization). JUnit source added; Android integration, lint, emulator and physical tests not executed. Prior mute/roster smoke statements have no independently reproduced execution log in this session; do not use them as current acceptance evidence.

- Account profile/privacy/recovery integration and Kotlin policy regression tests authored; not executed at this checkpoint. No Android CI or deployment.

- Actual local verification: 44 standalone Kotlin profile policy assertions (previous blob 755c121fac6dfe80942626042af564407a9ea7c1); 37 isolated SQLite ProfileApi cases with stubbed dependencies (blob 937f391bd1f592d6be19965db25d729381d386e8). 44 standalone JVM BackupCodec checks (blob 1fc8aa0bc2806f314a137adaddfc00cea8094bd7), plus all six old/new version cross-reads against blob db38fc2f377539248d0952bc82b7108020e9066b, passed. Full backend integration, latest Android code, Drive and physical tests remain pending. No consolidated CI.

- Latest AccountProfilePolicy blob `9eec85235d8545d88eceba030e6e1873cef581d9` passed 50 standalone JVM cases; supersedes earlier 44-case profile policy result. BackupCodec and ProfileApi exact source checks above unchanged. JUnit legacy repair regression authored; Android CI not executed.

- Actual local Kotlin/JVM compile/run: AccountTrafficGrant blob c5d08e63418933ad6fcdca84b94a1104b7341b2c passed 118 assertions (expiry boundaries, monotonic clock rollback, renewal, explicit offline, bounded lifetime). JUnit and Android integration source changed; no Android SDK/Gradle in local environment, GitHub direct network unavailable in container, no full Android CI or device acceptance.

- GitHub read-back matched actual tested AccountTrafficGrant blob c5d08e63418933ad6fcdca84b94a1104b7341b2c. Added Android lost-key, duplicate receive/tombstone and paired TLS grant/foreground gate tests; source only, no execution.

- Local actual Kotlin/JVM execution of GroupRecoveryPolicy blob 43353118932071f780aaa849692dbc3233378a6e: PASS 3586 generated boundary/boolean combinations, including no implicit activation. Android signed recovery/migration/UI regressions authored, not executed.

- HFB4 pure Kotlin/JVM smoke: PASS 32 assertions (metadata round trip, bounds/order/duplicate/tail rejection, all four encrypted header versions, HFB4 tampered version and wrong password before parser); BackupCodec 7df634426c2958a32dc969a9cecd42ba64572731, BackupMetadataCodec 3863e432bba72a81187d2c725054371b05feca44. Transactional Android restore regression authored only. GroupRecoveryPolicy read-back hash matched actual local test. No CI or device tests.

- Additional actual local evidence on HFB4: six HFB1–HFB3 old/new cross-read directions against original blob db38fc2f377539248d0952bc82b7108020e9066b passed; ten isolated SQLite metadata merge assertions passed. Read-back matched both HFB4 tested source hashes. 20 new Arabic/English resource keys and formatting placeholders matched and both XML files parsed; no Android resource build claimed. Current session cumulative pure/isolated results are not full app tests. No main change or consolidated CI.

- Actual local standalone Kotlin/JVM run: RetryWorkPolicy blob `7ae4573953850395c13d6ed997d9376db8f69aaf`, 4296 generated assertions passed including concurrent admission, rotation and capped backoff. Android occupied-port retry regression authored only; no full Android build or CI.

- Actual isolated SQLite 1600-row paging/index fixture: PASS 12 assertions (deleted page anchors, page sizes 8/30, three query plans and idempotent index migration). Android-specific encryption and migration regression authored only; no Android build. RetryWorkPolicy read-back SHA matched tested source.

- Actual local standalone Kotlin/JVM execution: AdaptiveVideoPolicy blob `88fcf0748ef8d3aede5298764de523b945dd964a`, PASS 2130 generated assertions (hysteresis, thresholds, fast audio-only, group conservative profile); unit regression authored. No Android camera/network integration execution.

- Actual local standalone Kotlin/JVM CameraConsentPolicy blob `47d2e7252a255ebdaf1e58bd31c49b7f69fdf9d7` passed 256 generated session/permission combinations. AdaptiveVideoPolicy read-back blob verified. Android permission dialog, hardware and consolidated CI not executed.

- Actual local kotlinc/JVM run: BackupExport blob `38b7abe163fe696193eed40da339b3635b6cd76e`, 30 assertions passed (bounds, producer failure before publish, cleanup after failures and success). Android SAF and Drive OAuth not executed.

- Local actual Kotlin/JVM BackupStreamWriter blob `10f355bbc49af32c59d136f79b16ea3c5befd459`: 64 assertions passed, exact 24 MiB, varied chunking, byte-for-byte equivalence to one-shot AES-GCM with fixed test key/nonce/AAD, decrypt, failed producer/overflow. Integrated HFB4 JUnit test authored, not yet executed; Android/provider/OAuth pending.

- Actual integrated HFB4 JVM staging/crypto: PASS 29 assertions, BackupCodec `f86d22394e09bc61fac3fb162a3efade55220b4e`, writer `10f355bbc49af32c59d136f79b16ea3c5befd459`, export `38b7abe163fe696193eed40da339b3635b6cd76e` all read-back matched. HFB5 BackupExpiryPolicy `53d8b779228219920a73ffd89d097dcc998ed2c2` PASS 352 generated policy combinations. HFB5 integration and Android regression authored only at this checkpoint.

- Actual local HFB5 integration: 801 Kotlin/JVM assertions passed; exact tested blobs BackupCodec `cd4ca6102ed8dfc8b04c3f28419b2c9d42b49e9b`, BackupMetadataCodec `a0090e04eb610b5013adeaebea751fff8c8e287c`, MessageSignalCodec `b0c29af9fa15624ef6df3a18aa07f414e3cdb67a`, BackupExpiryPolicy `53d8b779228219920a73ffd89d097dcc998ed2c2`. 7 isolated SQLite assertions also passed (category, nonpending/identity-scoped signals, historical expiry eligibility). Repeated edited-expiry Android test authored, not executed. No consolidated CI or devices.

- Actual local Kotlin/JVM ScreenShareProtocol/ScreenShareConsent blob `1a782b663b3ecd17f48572aa5f875f81b013b846`: 146 assertions passed; sequence/ACK, size/dimensions, truncated frames and single-use peer-bound consent. No Android capture/transport acceptance yet.

- Actual local Kotlin/JVM ScreenShareRuntime blob `03675778993880e9abcfd36d400414d51c9bda42`: 26 assertions passed, current/stale lease isolation, incoming consent, resource closure, frame clearance and account stop. Android screen-sharing source and UI not executed; physical devices required.

- ScreenShareRuntime actual tested blob `03675778993880e9abcfd36d400414d51c9bda42` matched GitHub. Authenticated sender/recipient synthetic-frame Android instrumentation authored (not run). No MediaProjection/OEM device test performed.

- Actual local standalone Kotlin/JVM BackupReplayPolicy blob `e542d1604e1db67476a57acd12e77a7638ebbe6a`: PASS 288 assertions across versions 3–5 and boolean combinations. Android repeated-import/block/unblock regression authored only.

- Actual local JVM/coroutines ScreenShareRuntime `7c691898610e8a2aea48f8c22808f53c6200a493`: 1,600 assertions in 200 concurrent stop/claim races, stale IDs and inbound lease isolation. Android screen-off broadcast/PendingIntent/FGS behavior not executed.

- Actual local standalone Kotlin/JVM GroupArchiveCodec `548c79d93a0cfda3aee9d5dbf80c736935c69f69`: 501 assertions passed (roundtrips, every truncation offset of sample, ordering, size and identity validation). GroupStore v7 migration and Android encryption/restore not yet executed.

- Actual integrated JVM encrypted group archive, 268 assertions passed (>4 MB, 256 messages, stage cleanup, wrong password/tampered/truncated tag rejected before parser). Exact GroupArchiveCodec/BackupCodec/BackupStreamWriter/BackupExport blobs documented in DEVELOPMENT_STATUS. Android GroupArchiveStoreTest authored only; provider/device/migration tests not run.

- Actual local Kotlin/JVM BackupRequestGuard `5f56f74a56d77aede6680c176c5f2375b9469cee`: 442 assertions passed. UI ticket wiring authored; Android activity recreation/Drive authorization tests not executed.

- Actual standalone Kotlin/JVM HFLA integration: 665 assertions passed with 96 MiB JVM heap; 1 byte, 65537 bytes, 8 MiB+1, 32 MiB; password/tamper/truncation/trailing and failed-stage tests. New codec `bb66a81f6a9fa2d76be646aa50e64b4bff81b4df`; exact dependencies in DEVELOPMENT_STATUS. Android not run.

- HFLA codec exact read-back matched tested `bb66a81f6a9fa2d76be646aa50e64b4bff81b4df`. LargeFileArchiveStoreTest authored for v2→v3, migration across identity, encrypted storage, rollback, duplicate/conflict and explicit export/delete. Android instrumentation not executed.

- Actual isolated SQLite fixture: 11 assertions for archive schema, rollback, live row preservation and composite recipient-scoped delete. Actual JVM/coroutines ScreenShareRuntime `928e4eb9f9c56304ced62eb4fd815ea18786eb62`: PASS 2,000 assertions, 200 stale publisher races. Android UI/store acceptance pending.

- Actual isolated SQLite test: 12 assertions passed for pendingOriginal SQL, not Android/Keystore. New PendingOriginalTest instrumentation authored only. Wire/API changes require consolidated build and regression.

- PhoneSessionStoreTest stale success/error/logout CAS regression authored; Android Keystore/SharedPreferences tests not executed. No new passing count claimed.

- Actual local Kotlin/JVM CameraFrameSlot `85014e90368b46bbf6a5268c001e11b56a30ffc4`: 2,400 assertions across 200 concurrent stale-publisher exercises; Android media/preview not executed.

- Actual local Kotlin/JVM GroupReconnectBudget `8e27537d7ed752e3379fb8670a0f3e08710d263c`: 2,700 assertions passed; isolated SQLite group_calls fixture 6 assertions passed. No Android group history migration/media acceptance.

- GroupConference audio-only CameraOff emission and stale link/camera state fixes added. Android integration validation pending; no executed test claimed for this batch.

- Static call-history locale resource verification: 96 checks across 27 pairs and source references passed; Android aapt/Compose not run.

- Static camera locale verification: 34 checks across 17 pairs/references passed; Android aapt/Compose not run.

- Static screen-share localization: 77 checks over 25 bilingual resource pairs/references passed. Android aapt/Compose not run.

- Actual local Python/SQLite ProfileApi avatar extension `f40f514b75c4396c1be5b98b6ea41db5586ad855`: 60 assertions passed (37 prior, 23 new; stubbed auth/store dependencies). Full backend integration/Android not executed.

- Actual standalone Kotlin/JVM AccountProfilePolicy avatar update `744252ba7c563dd4e1dda60cfb3b2dab5b2ac90f`: 95 assertions passed; 16 static bilingual resource checks. Android UI/full backend integration not run.

- Static source/resource verification: 122 checks for 61 new bilingual pairs. No Android tests executed in this batch.

- Static archive/storage/transfer source and resource verification: 302 checks over 90 new pairs; Android aapt/Compose not run.

- Actual standalone Kotlin/JVM NetworkChangePolicy `e231f83a90febbdb4b72cb5541e423695315e749`: 1300 assertions passed (duplicate callbacks, stale loss and replacement). Android callback/manifest not compiled here.

- Actual local JVM HFGA v2 codec `3510879d49921aa1f1f57e7a0c0d40accbbadcfe`: 626 assertions passed, including legacy v1, 500 calls, truncation, invalid metadata and duplicate/order checks.

- GroupStore v9 encrypted archive-call migration and idempotent/conflict/delete/re-export instrumentation regression authored. Android test not executed.

- Actual rerun of standalone HFB6 integration under 96 MiB JVM heap: PASS 30 assertions, max 24 MiB, boundary, wrong password/tamper/truncation/splice/final EOF. `SegmentedBackup.kt` exact local blob `a0fada5a2080ecc2fe527f8639661264aa5df616`. JUnit regression authored; Android not run.

- Actual standalone Kotlin/JVM HFB1–6 dispatcher `3f68ff1bced9c8b0406326bd7fe6491ae1ee3603`: PASS 62 checks, 96 MiB heap. Android DB/Drive integration not run.

- Actual standalone Kotlin/JVM encrypted stage/exact copy/legacy payload reader regression: PASS 118 checks. Exact BackupExport `6219756f20d809c7a0ef2bbf5a40a2c32ae3143d`, BackupCodec `450cf875fb6932327749d7117b73a315e7fbea02`. JUnit additions authored; Android not run.

- Archived-call viewer resource references verified: 90 static checks passed. Android UI not executed.

- Actual Kotlin/JVM coroutine fixture: 300 assertions over 100 already-cancelled scope launches with undispatched cleanup, no IO execution and zeroed char arrays. Android lifecycle not executed.

- Static localization verification: 241 checks over 76 new pairs and references. Android aapt/Compose not run.

- Group panel/conversation static localization verification: 177 checks over 48 new pairs/references. Android Compose not executed.

- Actual Kotlin/JVM pending-work restore policy: PASS 96 combinations, exact blob `bd8340cf77245b184fe0982e937a1dd749c6532c`; Android transaction integration pending.

- Actual isolated SQLite fixture: PASS five assertion statements for archive part count/scoping/rollback/recovery. Android corruption/reimport/re-export test authored, not executed.

- Actual Kotlin/JVM VoicePayloadScope `f316cfdec96013fbc21244c3f27fa72f64b5311e`: PASS 700 copy/failure/cancellation assertions. Android MediaRecorder/MediaPlayer not run.

- Actual standalone JVM Drive target/location validation `d4a497ea9a2f4a8985decac9aa13847b9cb9c96c`: PASS 72 assertions. No live Google service or Android integration exercised.

- Actual standalone JVM DriveDownloadInput `826d434a697b8703f95f6f507769557148dc9ef9`: PASS 390 assertions for declared/unknown lengths, bounds, EOF, malformed stream and latched failure. No live service test.

- Shared Drive launcher: four static scope/stage checks passed; Android ActivityResult/Google authorization not run. Existing guard regression retained.

- Group archive Drive UI/transaction wiring authored; static resource references validated. Actual OAuth, Android build and provider integration pending.

- Completed-file Drive UI source and 30 static resource checks passed. Actual Android build, Google authorization, provider transfers and restore not executed.

- IdentityPolicyTest actual local `python -m unittest -v`: 3 tests passed, exact Git blobs `6a16e18f696295f874c57f54462a282069c5a233` and `ec353c47968ab6ade0bdea107dc5d561880ed4b9` verified after upload. Covers 5 valid values, 7 invalid values and 237 control/surrogate placements. New verification and local-service integration regressions authored only; no full backend, Android, physical or OAuth test claimed for this batch. Implementation head `3b46aafd3c1e48015888a076d6b070e7bd7fe550`.

- Implementation `05cec219466a1ca8ba886e10aac096cd2e8403b1`: local Python/SQLite reduced-schema fixture PASS (10 assertions for role-trigger scoping, consumed-record preservation, no resurrection, proof deletion on rotation/revocation, stale/expired/duplicate logout and unrelated-session isolation; 1 IPv6 classification assertion). New full backend regression tests authored but not run; local Git checkout blocked by DNS. No Android/physical/production testing claimed.

- Implementation head `1e8d61a9bd47524c88cb0a0dd90dc6db33f01a6b`, ten commits from `699cf8542851fff7e8a4708691e9b219061a0f01`. Shared strict JSON decoder limits requests to 16 KiB, 16 levels, 2048 nodes and signed 64-bit integers; rejects duplicate keys, floats/nonfinite numbers, malformed UTF-8 and isolated surrogates. All four account/device/admin/profile API adapters use it; local dispatch rejects ambiguous paths. Verification challenge replacement for the same number remains possible at challenge capacity without bypassing phone/IP/resend budgets. Three new regression test commits. Actual local `python -m unittest -v` passed three RequestJsonTests methods (30 cases/assertions); exact local Git blob hashes match readback: source `561bce8f9403e9ea622752865aa22fbc749b8e59`, tests `29cf9f33a472a7ad7996b696f256e626a261f4fe`. New cross-route and verification integration regressions were authored, not executed. No Android build, live service, physical test or main merge. Next: consolidated backend tests and remaining GOAL implementation.

- Implementation head `be8d824a7032ff24daac6e13f86522d4881b574a`. Owner-scoped paginated session inventory and explicit individual revocation are implemented in local API and Android client/privacy panel; current session is protected, expired/revoked or foreign IDs cannot be revoked, and successful revocation invalidates targeted proofs and conservatively clears the account's publication leases. No conversation data or credentials exposed. Added index, 12 localized resources per language, Android response validation and regressions. Actual local Python SQLite fixture: 3 unittest methods passed (source `5406f5bc2b332fd59fe89cbe180a8abc8a8f1639`, test `e1a8c8964840e711d20bbee4e42dad16ee63bbd1`); standalone Kotlin/JVM 20 checks passed (exact source `be785e975c6663ea941ec81bf94598c5f8ecf0ed`); static readback verified all 15 referenced string keys in both locales and matching placeholders. Full backend integration, Android build/unit/lint/emulator and physical testing not executed: direct git clone unavailable (DNS) and no Android SDK checkout. No deployment or merge to main.

- Implementation head `0cec1847e29d45d09af36c18a520f26d415ce370` (11 source/test commits from `4851e15dc56b874352faf70e7213cf7b5ee258fc`). ExactTransferInput rejects truncated, zero-progress and invalid-count reads, zeroes partially filled buffers on failure, and is used in manifest creation, transactional outgoing staging and wire frame/ACK reads. Temporary plaintext staging and outgoing chunk buffers are cleared. TransferRunGate binds the capacity-two admission and pause state to individual leases; DirectConnection releases admission on job completion even if cancelled before execution, checks leases before exchanges, and pauses all transfers on traffic shutdown/close. Existing wire format, pinned TLS, storage schema and manual resume semantics unchanged. Actual isolated Kotlin/JVM executable checks: 518 for ExactTransferInput (`46a813eb3643c1b90d2d07963759f8d94ec9ee30`) and 1000 for TransferRunGate (`e28563792801097012b702ac94dcc9ccc0bcc462`), both source blob hashes match GitHub readback; 100 concurrent duplicate-admission exercises. JUnit and Android transactional rollback tests authored but not run. Full Android build/lint/emulator and physical tests pending: direct Git checkout failed DNS, no Gradle/Android SDK in local environment. No main merge, no production deployment. Next: execute exact-head Android regressions and continue remaining transport reliability work.

- Implementation head `3e7cbdaaf595a0adf6b2f074bd00b7f24a33ee5c`, ten source/test commits from `fe9dcdc73056734ecd81853ad6ef18b06269dc5e`. Explicit outgoing large-file send now has a single global budget of six transient socket/EOF retries, with 250 ms–4 s backoff, fresh pinned TLS exchanges, fresh peer lookup, and authorization/lease rechecks before every retry. No retries of TLS errors, invalid protocol input or generic I/O/storage errors; no automatic background transfer or protocol change. Authenticated exact-manifest remote cancellation of an incomplete send releases its payload and records confirmed cancellation; completed historical sends remain complete. Clear plaintext chunk buffers during codec verification, sender ACK validation, sender/receiver wire processing and duplicate receive handling. Actual standalone Kotlin/JVM policy harness: 3318 checks passed, local source Git blob `f334cd35bfe125e80ee67433a94aad29ca862ffb` matched remote readback. JUnit retry tests and two Android lost-ACK/cancellation regression tests authored, not executed. Direct git clone unavailable due DNS; Android build, lint, emulator, consolidated backend tests and real-device network acceptance pending. Existing wire format, storage schema, manual acceptance/pause, and no-relay boundary preserved by source design, not yet integration-verified. No main merge or deployment. Next: run exact-head consolidated tests and continue unfinished GOAL features.

- Implementation head `9d2e3deaa244e0994e53de37d0bf10aae6ce0f2b`, eleven source/test commits from `29a83952aa4b46af4fff21dcc2e01fcc4c070909`. Incoming sockets, listener and retry scans, typing/signal, message/mutation, roster and group workers release admission in job-completion callbacks, including cancellation before coroutine entry. Group scan exceptions are contained while cancellation propagates. Outgoing message queue selection uses only ID/kind metadata with paired/unblocked/live-row checks and stable ordering; the original payload is decrypted immediately before wire write and cleared afterward. Existing message acknowledgement API delegates to a peer/ID-scoped operation. Delivery backoff uses validated monotonic inputs and saturates deadlines to prevent overflow. Actual standalone Kotlin/JVM test: 284 checks passed, source blob `48b2209f287b50af6e81bc3d97b38b4cc7976c4b` matched GitHub. Actual Python SQLite reduced-schema fixture: 9 assertions passed for queue ordering, type/peer selection, excluded historical/delivered/unpaired/blocked rows, and peer-scoped ACK. Android instrumentation and new JUnit regressions authored, not executed. No full Android build or CI claim: direct git ls-remote failed DNS in this environment. No wire or schema change, main merge or deployment. Next: exact-head consolidated backend/Android verification and remaining GOAL feature work.

- Implementation head `67209cd400b5a56b6e22be44941fea0a165aedcb`, eleven source/test commits from `fe7404bea363d553969f749c231db60c09002df3`. New optional HFC1 operation 14 requests timed expiry for one already delivered authored original, binds canonical frame to both authenticated peer pins, message ID, kind, original SHA-256 and duration (1/7/30 days). Receiver must explicitly opt in per peer; block/unlink revokes consent. Both devices use independent local deadlines and preserve an earlier deadline; exact retries do not extend or re-arm a cleared agreement. Chat schema v12 adds consent/receipt tables and scoped triggers; existing HFB5/HFB6 expiry records carry actual local deadlines without exporting consent or receipt state. No automatic remote wipe, background replay, exact cross-device clock synchronization, or guaranteed deletion of exported/backup copies. One-shot manual request: lost acknowledgement can leave receiver scheduled and sender unconfirmed; same-duration explicit retry allowed if still eligible. Bilingual controls disclose these limits. Actual standalone Kotlin/JVM smoke: 2386 checks passed, exact Git blob hashes verified for SharedExpiryPolicy `c3b29135b42cdce4735d42579a083ddb8e79567a`, SharedExpiryWire `209ffae2d5379bb52f4f4d7ef31eecdb26471cad`, BackupExpiryPolicy `53d8b779228219920a73ffd89d097dcc998ed2c2`, ExactTransferInput `46a813eb3643c1b90d2d07963759f8d94ec9ee30`. Actual reduced-schema Python SQLite fixture passed 10 assertions for idempotent migration SQL, consent revocation, receipt scoping and constraints. Static readback confirmed all 13 shared-expiry string references in both locales with matching placeholders. New JUnit and Android two-store/migration tests authored, not run. Full Android build/lint/instrumentation, legacy-device interop and physical expiry acceptance remain unverified: direct git ls-remote failed DNS. No main merge/deployment. Future per-conversation automatic synchronized disappearing mode and group expiry remain incomplete.

- Implementation head `736619172ac3b29dff3bd9c6583e20ba35f6e756`, 15 source/test commits from `89223877b2c1dae664d316af6d29de490c118ac8`. Per-peer outgoing automatic expiry mode (off/1/7/30 days) captures intent only for newly queued original messages. Chat DB v13 adds peer mode and original-scoped state queue; delivered live original is eligible for one durable claim, negotiated HFC1 op14 request only after delivery. Receiver still requires explicit per-peer consent, and earlier deadlines win. Ordinary delivery remains independent. Waiting intents cancel on mode off/block/unlink; in-flight attempts become unconfirmed and are not automatically replayed across restart. Manual and automatic expiry share a bounded peer gate; explicit same-duration retry can reconcile state if eligible. Bilingual settings and per-message status distinguish scheduling from actual deletion. Disabling local retention also stops automatic requests and clears local deadlines; previously confirmed automatic status becomes unconfirmed. Existing backups remain unchanged; consent and queue state are not exported; historical originals excluded. Not a strict synchronized cross-device timer, guaranteed delivery/deletion or group expiry. Actual isolated Kotlin/JVM executable: 495 checks passed, source blobs AutoExpiryPolicy `78b4ce52d2047be0670d24d1b6dcdba35b4e07bb`, SharedExpiryPolicy `c3b29135b42cdce4735d42579a083ddb8e79567a` and BackupExpiryPolicy `53d8b779228219920a73ffd89d097dcc998ed2c2` matched GitHub. Actual reduced-schema Python SQLite fixture: 23 assertions passed using exact migration, trigger and eligibility SQL copied from readback. Static resource readback: 13 keys in both locales with matching format placeholders. New JUnit and Android two-store/restart/v12 migration regressions authored, not executed. Direct checkout still failed DNS (`git ls-remote`); no full Android build, lint, connected tests, physical acceptance or deployment. No main merge. Next: group expiry design and remaining GOAL implementation, consolidated exact-head tests.


## Automatic expiry reliability follow-up — 2026-12-16
Review follow-up head `4e6e0f255b2a37bfc0c28a8ed6abfeb26049e658`, 12 code/test commits after `cb3985ff63481b1295ce4d6bdb9173fa998af6e4` (10 requested batches plus 2 review/regression fixes). Centralized receipt-state transitions and used the claim eligibility policy in the store. A review caught an ordering edge case: an older undelivered message could block a later delivered message's expiry request. Candidate selection now scans delivered originals only, leaving undelivered requests waiting. Added peer/state and delivered-message indexes; status reads are joined to the live outgoing original. Android regression source now covers delayed delivery, out-of-order acknowledgements, explicit manual reconciliation, no re-arm after local timer clearing, block/unlink/delete cleanup and v12-to-v13 index creation. Actual standalone Kotlin compiler harness against exact GitHub policy source blobs: 509 assertions passed; AutoExpiryPolicy blob `3b5be30dba07d287c8af8bdc3f6409c36542c18d`, SharedExpiryPolicy `c3b29135b42cdce4735d42579a083ddb8e79567a`, BackupExpiryPolicy `53d8b779228219920a73ffd89d097dcc998ed2c2`. Actual reduced SQLite schema/trigger/index fixture: 12 assertions passed. These are isolated checks, not Gradle or Android instrumentation. Static bilingual resource checks previously passed; no locale resources changed in this batch. Android JUnit/instrumentation tests are authored but not run. `git ls-remote` still fails DNS; no full build, lint, CI or physical-device validation. Main remains unchanged; no merge.


## Local group message retention — 2026-12-16
- Feature source checkpoint: `c5c480a3650c6ea12bf4ae0d7d78aa9162aafbf7`; 53 commits since `3e4183d8cb0896f2bad4924dec0b79b634efea63`, including the retention implementation, security refinement, tests and documentation. At that checkpoint the branch was 304 commits ahead of main.
- Kotlin policy was compiled with the local Kotlin compiler and exercised by an independent executable harness: 532 assertions passed (valid durations, overflow, incoming/outgoing timer start, pending-delivery protection, expiry boundaries and witness-cap behavior).
- Reduced SQLite fixture ran 14 assertions against the v10 retention tables, indexes, cleanup trigger, history query, due-row query, ACK gating, tombstone insertion/cleanup and ciphertext-sized encrypted-witness storage.
- Static Android resource readback: 420 Arabic / 419 English string entries; the only unmatched existing key is `app_name`; no duplicate keys and no format-placeholder mismatches. All seven new group-retention keys exist in both locales.
- Android `GroupDeliveryTest` regressions authored for final-recipient ACK timing, reopen persistence, incoming replay rejection after restart, conflicting ID reuse, prospective-only settings, full witness-cap fail-safe behavior, 25-row bounded scan and v9-to-v10 migration. These tests were not executed. No Gradle build, Android lint, emulator or physical device run is claimed; this environment has no configured Android SDK.
- Main remains `f04cb41e634381790a56974f804dcbd19e431db1`; the development branch is 281 commits ahead and zero behind. No PR, merge, deployment or release was created.


## Group and file archive parser hardening — 2026-12-17
- Source checkpoint: `bdd465dcdb103f1ce1f53a9e1bf472d239b77bae`; 12 commits after `2228feb68da98004255f45a981eaf172fc511b47`; branch comparison at checkpoint: 319 ahead / 0 behind main.
- HFGA parser source now uses strict UTF-8 decoding, clears temporary byte/char arrays, clears invalid write-side UTF-8 buffers, and length-checks fixed ASCII pins/UUIDs/call tokens before allocating. Existing HFGA v1/v2 formats are retained.
- JUnit source expanded for legacy v1, v2 call records, ordering/duplicate limits, invalid call fields, malformed UTF-8, oversized identifiers, unsupported versions and trailing data. Android store test source expanded for encrypted metadata/body/call storage, AEAD tamper detection, device-key isolation, idempotent restore, transaction rollback and scoped deletion.
- HFLA parser source now clears manifest and digest scratch arrays, validates endpoint pins before allocating, and retains bounded per-section authentication. Added 129-chunk/two-section and oversized authenticated header regression source.
- These tests were authored but not executed. No Gradle build, Android JUnit/instrumentation, lint, CI or physical-device result is claimed. A local standalone parser harness was run against a manually reconstructed source copy, so it is not counted as exact-blob test evidence.
- No main merge, PR, deployment or release. Main remains `f04cb41e634381790a56974f804dcbd19e431db1`. Drive OAuth/provider validation remains pending.


- 2026-12-17 HFGA write-side malformed UTF-16 regression: authored a JUnit test for isolated-surrogate message body and title rejection. **Not executed**; no Gradle/JUnit/Android/CI pass is claimed. This complements the existing strict read-side malformed UTF-8 test and is recorded as source coverage only.


## HFLA recipient endpoint pin regression — 2026-12-17
- Added a regression that constructs authenticated HFB5 archive headers with a valid sender pin and malformed recipient pins (short, non-ASCII and uppercase). The HFLA reader must reject all three.
- Source reviewed: `LargeFileArchiveCodec.readPin` validates exact 64-byte lowercase ASCII hex for each endpoint before decoding the manifest.
- Test execution: **not run**. No Gradle/JUnit/Android/CI result is claimed. This is source coverage only; no runtime or physical acceptance claim.
- Implementation/test write commit: `ba387b5b1f18b8e7808c59c4443a37128720d415`.


- 2026-12-17 HFGA malformed UTF-16 follow-up: expanded write-side regression to isolated high/low surrogates at interior and boundary positions, checking both message bodies and archive titles. **Not executed**; no Gradle/JUnit/Android/CI pass is claimed. Commit `1a1c5d4b06b2b88ad863b9c361ab8f5e64e6f569`.


## HFLA section-length boundary regression — 2026-12-17
- Added source regression for negative, zero, overhead-only, and one-byte-over-maximum section lengths. Each malformed archive contains only the fixed magic/length prefix; the test asserts parser rejection and that no payload bytes are consumed.
- File: `app/src/test/java/com/hfcaller/LargeFileArchiveCodecTest.kt`.
- Execution: **not run**. No Gradle/JUnit/Android/CI result is claimed. This is test-source coverage only; codec and archive format unchanged.
- Test commit: `195ca50dd0bb36b483682474f3a4b2318a748b77`.


## HFLA fixed-prefix read-boundary assertion — 2026-12-17
- Refined `LargeFileArchiveCodecTest.declaredSectionLengthsAreRejectedBeforeReadingSectionPayload`: a counting input includes 32 payload bytes and asserts exactly eight bytes (magic plus declared length) are consumed for each invalid length.
- Commit: `fc731b5eba771dbe007d86623d430948702e00fe`.
- Execution: **not run**. No Gradle/JUnit/Android/CI pass is claimed. This is a stronger source-level regression assertion, not runtime evidence.


## HFLA oversized header boundary regression — 2026-12-17
- Added test coverage for maximum-plus-one and `Int.MAX_VALUE` declared header lengths with a payload sentinel; the parser must reject after exactly eight prefix bytes.
- Source commit: `51694d29c5261de28923cc79aaa0d535b231f2b7`.
- Execution: **not run**. No Gradle/JUnit/Android/CI pass is claimed. This is source coverage only.


## HFLA authenticated-header allocation boundary — 2026-12-17
- Extended `oversizedHeaderSectionLengthIsRejectedFromTheFixedPrefix` with `LargeFileCodec.MAX_MANIFEST + 256 + 48 + 1`, the first length above the codec's actual `MAX_HEADER` bound. This complements the larger section-cap and `Int.MAX_VALUE` cases and asserts rejection after only the fixed eight-byte prefix.
- Changed file: `app/src/test/java/com/hfcaller/LargeFileArchiveCodecTest.kt`.
- Test authored only; not executed. No Gradle/JUnit/Android/CI result is claimed. Runtime codec, HFLA/HFB formats, identity and storage are unchanged.


Checkpoint 2026-12-17: completed-file archive store now clears the temporary whole-file SHA-256 digest byte array in a finally block after integrity comparison. Format/schema unchanged. Regression/build execution pending; no runtime pass claimed.


## HFLA completed-transfer digest cleanup — 2026-12-17
- Changed `LargeFileReceiveStore.scan` to clear the byte array returned by `MessageDigest.digest()` in `finally` after whole-file hash formatting/comparison.
- Implementation commit: `3e3e735d71e6aaee845210b5eb396bea6db1dc68`.
- Tests/build: **not run**. No Gradle/JUnit/Android/CI result is claimed. No archive bytes, schema, identity or transport behavior changed.

## Sender-cancel manifest digest cleanup — 2026-12-17
- `LargeFileReceiveStore.cancelFromSender` now clears the computed manifest digest in `finally` after constant-time comparison.
- Source commit: `e6480cfe7dc46cd2485c906f4b89636243e7d8b8`.
- Test execution: **not run**. No Gradle/JUnit/Android/CI pass is claimed. No protocol, archive format, schema or identity change.


## Drive resumable upload Location validation — 2026-12-17
- Source change: `DriveLocationPolicy.uploadPath` now accepts only the fixed Google upload endpoint and exactly two query parameters: `uploadType=resumable` and a single URL-safe `upload_id` (1–4096 ASCII URL-safe characters). Duplicate, empty, unexpected, wrong-mode and encoded-separator values are rejected.
- Regression source: `DriveBackupTargetTest.onlyExpectedHttpsUploadEndpoint` covers those malformed cases.
- Commits: implementation `51c9aed673aaae27163b5352c939004b57f17822`; tests `87100a1272727aade1d477ee208b2cf20e4fe63d`.
- Execution: **not run**. No Gradle/JUnit/Android/CI or live Google OAuth/Drive test is claimed. No credentials or live service were used.


## Drive bearer credential validation — 2026-12-18
- Source commit `bcc404370fb3957c962876912b3360b881e2d4c2`: validate RFC 6750 bearer-token character grammar and 8192-character maximum in `DriveBackup` constructor, before network use.
- Regression test commit `6237c1bc930dab71629c6a3fbc795be092bc55c1`: malformed empty/whitespace/CR-LF/NUL token cases rejected and valid opaque token accepted.
- Execution: **not run**. No Gradle/JUnit/Android CI, OAuth-provider, or live Drive result is claimed.

- Test-fixture refinement commit `44774a7e33d8d8b49665ba4b7f7dc79da055e6eb` corrected the CR/LF and NUL cases to exercise actual control characters. Execution remains **not run**.


## Automation checkpoint — 2026-12-18 01:49 +0300
- Exact branch head read from GitHub API: `7dbd72d865937277fce08884215b280df503d6b8`; main: `f04cb41e634381790a56974f804dcbd19e431db1` (376 ahead, 0 behind).
- Inspected `DriveBackup.kt` blob `6387f3f32b286c13e310455802a068bfd6194064` and `DriveBackupTargetTest.kt` blob `e506c600692fbfad80e80cb6005a502ae190ab6c`; source contains pre-network bearer-token validation and malformed-token tests, plus fixed-endpoint resumable URL cases.
- GitHub push workflow runs for exact head: none. Combined commit statuses: none.
- Tests executed in this checkpoint: **none**. Gradle/JUnit/lint/instrumentation/backend/physical tests are not claimed. No OAuth credential or live Drive service was used.

## Backend CI development-branch trigger — 2026-12-18
- `.github/workflows/backend-tests.yml` push branch filter now includes `codex/hf-caller-master-development`; the job runs `python3 -m unittest discover -s backend -p 'test_*.py' -v` after installing the pinned backend requirements.
- Workflow commit: `4ef92742411ac1adeb100ca32a9630ed8cfda8ee`; workflow source read back from the branch. At initial post-push query, no workflow run or status was returned. **No backend test execution/pass is claimed.** Recheck exact commit on next checkpoint.

## Backend policy CI result — 2026-12-18
- GitHub Actions run `50186130541` (`Backend local policy tests`, push event) for workflow commit `4ef92742411ac1adeb100ca32a9630ed8cfda8ee` completed with conclusion **success**.
- Job `membership` completed successfully: pinned `cryptography==51.0.1` dependency installed, then `python -m unittest discover -s backend -p 'test_*.py' -v` ran **62 tests in 1.785s; OK**. Logs were fetched and inspected; all listed account, admin, device API/crypto, directory, identity, local-service, membership, strict JSON, session inventory/session, and verification tests passed.
- This validates the offline Python backend policy suite only. It does not validate Android/Gradle/JUnit, app integration, live SMS/OAuth/Drive, deployment, or physical devices.
- Workflow run: https://github.com/maenish-ai/HF_Caller/actions/runs/50186130541


## Android candidate CI trigger — 2026-12-18
- Updated `.github/workflows/preview.yml` push filter to include `codex/hf-caller-master-development` so the exact candidate can run the existing JDK 17 Android build, unit tests, lint and API 35 emulator instrumentation.
- Workflow commit: `4fa7b295ec17bfc819ddee15a758dbee9c7a3487`.
- Safety: `attach-preview` remains guarded by `github.ref == 'refs/heads/main'`; this development-branch workflow cannot attach an APK to the draft release.
- At documentation checkpoint, the workflow result is not yet available/verified. No Android build, JUnit, lint or emulator pass is claimed. Recheck the exact workflow commit's push event before promoting any test status.


## Android candidate CI failure and resource fix — 2026-12-18
- Run [50196223475](https://github.com/maenish-ai/HF_Caller/actions/runs/50196223475), workflow commit `4fa7b295ec17bfc819ddee15a758dbee9c7a3487`: JDK 17 and Android SDK setup succeeded; `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug` stopped at `:app:mergeDebugResources` because AAPT rejected `app/src/main/res/values-en/strings.xml:416` (`group_retention_note`, invalid unicode escape sequence). Instrumentation and preview artifact steps were skipped. No unit-test, lint, assemble or emulator pass is claimed for this run.
- Corrected the English sentence from "members' copies" to "copies held by other members". Commit `c1c3700ed1e6636d2ef7a1b52c6ce464abcafa1d`. Awaiting a new exact-head CI run; no runtime result for this fix yet.


## Android CI lint failure and correction — 2026-12-18
- Run [50203618482](https://github.com/maenish-ai/HF_Caller/actions/runs/50203618482), head `c1c3700ed1e6636d2ef7a1b52c6ce464abcafa1d`: JDK 17/SDK setup succeeded; `:app:assembleDebug` and `:app:testDebugUnitTest` completed successfully. `:app:lintDebug` failed with exactly one error: `MissingTranslation` for `app_name` in `values/strings.xml`; 23 warnings were reported. Instrumentation and artifact steps were skipped. Overall workflow conclusion: failure.
- Correction commit `ad1f4723cd470230aca8b7728e98f90f7ee9a1ac` marks the constant product identifier `HF_Caller` as `translatable="false"`. This is a resource metadata correction, not a translation or runtime behavior change. No result for the correction is claimed until a new exact-head workflow completes.


## Group archive instrumentation compile failure and correction — 2026-12-18
- Android workflow run [50212556020](https://github.com/maenish-ai/HF_Caller/actions/runs/50212556020): `verify` job succeeded, including assembleDebug, unit tests and lint, and preview APK artifact upload. `android-instrumented` failed during `:app:compileDebugAndroidTestKotlin` before test execution because `GroupArchiveStoreTest.kt` used an undefined `context` in `archiveRowsRequireTheOriginalDeviceKey` (four unresolved references).
- Fixed by initializing the test-local target context from `InstrumentationRegistry`; source commit `50597e2d2662d38af22ec3b74b207e226ff81ea0`.
- No instrumentation assertion ran in the failed job. The correction has not yet been rerun; no emulator pass is claimed. Physical acceptance remains unperformed.

## Android instrumentation recovery — 2026-12-18
- Tested commit: `50597e2d2662d38af22ec3b74b207e226ff81ea0`.
- GitHub Actions [Run 50219547647](https://github.com/maenish-ai/HF_Caller/actions/runs/50219547647) completed with conclusion **success**.
- `verify` job: JDK 17 and Android SDK setup succeeded; `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug` succeeded; preview APK artifact upload succeeded.
- `android-instrumented` job: API 35 emulator setup and `:app:connectedDebugAndroidTest` step succeeded. Exact test count was not captured in the job summary and is not inferred.
- `attach-preview` was skipped as intended on the development branch. This run does not establish physical-phone acceptance, Drive OAuth/provider acceptance, live service deployment, or production readiness.


## Exact-state automation review — 2026-12-18 10:45 +0300
- Live branch head: `a38c5faf6de648fcc186d79d4b81b7d1979bc0fc`; main: `f04cb41e634381790a56974f804dcbd19e431db1`; compare 405 ahead / 0 behind.
- Android run [50219547647](https://github.com/maenish-ai/HF_Caller/actions/runs/50219547647), tested SHA `50597e2d2662d38af22ec3b74b207e226ff81ea0`, completed success. `verify` job succeeded including JDK17/SDK setup, assembleDebug, testDebugUnitTest, lintDebug and preview APK artifact upload. `android-instrumented` succeeded with API 35 emulator and `connectedDebugAndroidTest`. `attach-preview` skipped by main-only guard. Exact test count was not inferred. This is not a run on the current docs head and not physical-device evidence.
- Backend run [50186130541](https://github.com/maenish-ai/HF_Caller/actions/runs/50186130541), tested workflow SHA `4ef92742411ac1adeb100ca32a9630ed8cfda8ee`, completed success; 62 Python backend unittest cases passed in 1.785s. This does not validate Android integration or live services.
- Current head status API returned `pending` with zero status contexts; no workflow run exists for `a38c5fa` at review time. No tests executed during this review.
- Drive implementation/test source was inspected but not executed here; no OAuth credential, live Drive call, physical phone, or external security audit used.


## Group expiry temporary-buffer cleanup — 2026-12-18
- Source change `f10ed736a96b9a84c588ba80f0826ce8e6ad7c3b` adds `finally` cleanup for the encrypted body BLOB copy and protected tombstone ciphertext created during `GroupStore.expireDue`; existing cleartext and digest cleanup is retained.
- Tests executed for this change: **none**. This is source-level hardening only; Gradle, JUnit, lint, instrumentation and physical-device results are not claimed. Trigger exact-head CI and record its actual outcome.


## Android CI dependency-rate-limit retry — 2026-12-18
- Rechecked exact implementation commit `f10ed736a96b9a84c588ba80f0826ce8e6ad7c3b` via GitHub Actions run [50260995058](https://github.com/maenish-ai/HF_Caller/actions/runs/50260995058).
- `verify` job succeeded, including the Android assemble/unit-test/lint command and preview APK artifact upload.
- `android-instrumented` compiled the app and instrumentation APK, booted the API 35 emulator, then failed before test execution because Maven Central returned HTTP 429 while Gradle resolved `org.jetbrains.kotlinx:kotlinx-coroutines-core:1.6.4` for the Android device provider. This is dependency infrastructure throttling, not a test assertion failure; no instrumentation pass is claimed.
- Requested a retry of the failed job only. GitHub accepted the retry; the run returned to queued state. Await its actual result before promoting emulator verification.
- No source changes or local tests in this checkpoint. Physical-device acceptance, live Drive OAuth/appData, and independent security review remain unverified. Next: inspect retry logs/results, then continue the highest-priority uncompleted implementation item.


## Android retry result — 2026-12-18 13:50 +0300
- Rechecked run [50260995058](https://github.com/maenish-ai/HF_Caller/actions/runs/50260995058) via GitHub Actions API. Latest attempt: **2**; overall conclusion: **success**.
- Job `verify`: success. Steps `Build and verify` and `Upload preview APK artifact`: success.
- Job `android-instrumented`: success. Emulator setup and `Run Android instrumented tests`: success. Exact test count was not captured; none is inferred.
- Job `attach-preview`: skipped, as required for development branch.
- Tested implementation SHA: `f10ed736a96b9a84c588ba80f0826ce8e6ad7c3b`. This is not evidence for later documentation commits or physical devices. The prior attempt's Maven Central HTTP 429 was transient and cleared on retry.
- No live OAuth/Drive, two-physical-device, production service, or independent security-audit result is claimed. Next: author focused group-retention expiry/rollback instrumentation coverage and execute it on an exact new head.


## Group expiry transactional rollback regression — 2026-12-18
- Added Android instrumentation regression `expiryWitnessInsertFailureRollsBackMessageAndExpiryMetadata` in `app/src/androidTest/java/com/hfcaller/GroupDeliveryTest.kt`.
- The test injects a SQLite `BEFORE INSERT` abort for the protected replay-witness row, verifies the expiry transaction leaves the original encrypted message and expiry metadata intact with no witness, then removes the trigger and verifies a subsequent expiry succeeds and records exactly one witness.
- Source commit: `781872ba038dfaa5a4f8b061ac2edd4b1f40b56d`.
- Execution: **not run**. No Gradle, Android instrumentation, CI, or physical-device pass is claimed. Push-triggered workflow lookup for this exact commit returned no run at checkpoint time. The test is authored only; validate on an exact branch-head Android CI run before marking tested.
- No production Kotlin, database schema, archive format, HFC1, mTLS, identity, or API compatibility changes. Next: run the Android unit/lint/emulator suite on the current branch head, fix any verified failures, then continue remaining implementation and external acceptance gates.


## Group expiry rollback Android instrumentation result — 2026-12-18
- Tested SHA: `781872ba038dfaa5a4f8b061ac2edd4b1f40b56d`; regression: `expiryWitnessInsertFailureRollsBackMessageAndExpiryMetadata` in `app/src/androidTest/java/com/hfcaller/GroupDeliveryTest.kt`.
- Run [50289691865](https://github.com/maenish-ai/HF_Caller/actions/runs/50289691865), event `push`, head SHA exactly matches the test commit, conclusion **success**.
- Job `verify`: **success**, including `Build and verify` (workflow command `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug`) and preview APK artifact upload.
- Job `android-instrumented`: **success**; step `Run Android instrumented tests`: **success**. Exact instrumentation test count was not captured and is not inferred.
- Job `attach-preview`: skipped by the main-only guard, as intended for the development branch.
- Scope: API 35 emulator/CI only. This is not physical-device acceptance, Drive OAuth/appData validation, deployment evidence or an independent security audit. The later docs-only commits are not represented as tested by this run.


## Group expiry replay-witness capacity regression — 2026-12-18
- Source commit `8b0c60cbd7e15947c3dae139df48ea31d5a67272` adds `expiryStopsWithoutDeletingWhenReplayWitnessCapacityIsFull` to `GroupDeliveryTest.kt`.
- The regression fills `GroupRetentionPolicy.MAX_EXPIRED_ROWS` and checks `expireDue` returns zero while preserving the original body and expiry deadline. This is a test-source addition only. No test execution or pass is claimed yet; await the push-triggered workflow for this exact commit.


## Replay-witness capacity regression — verified 2026-12-18
- Exact test SHA: `8b0c60cbd7e15947c3dae139df48ea31d5a67272`; test: `expiryStopsWithoutDeletingWhenReplayWitnessCapacityIsFull`.
- Run [50307829196](https://github.com/maenish-ai/HF_Caller/actions/runs/50307829196), push event on the exact SHA, conclusion **success**. `verify` succeeded (workflow build/unit/lint command and preview APK artifact upload); `android-instrumented` succeeded, including `Run Android instrumented tests` on API 35 emulator. `attach-preview` skipped as intended on the development branch. Exact instrumentation count is not inferred.
- No physical-phone, live Drive OAuth/appData, production deployment, or independent security-audit result is claimed.


## Drive resumable URL adversarial cases — 2026-12-18
- Added negative fixtures in `DriveBackupTargetTest.onlyExpectedHttpsUploadEndpoint` for non-default port, encoded parameter-name/delimiter tricks, empty trailing parameter, encoded slash/underscore in upload ID, extra `=`, and dot-segment path.
- Commit: `c11c1259a607741ecdb3a036f84a2f7d60feaa2c`.
- Execution: **not run at checkpoint**. No JUnit, Gradle, lint, emulator, or live OAuth/Drive pass is claimed. Await push-triggered CI for this exact source commit.


## Drive resumable URL adversarial regression — exact CI result (2026-12-18)
- Tested source commit: `c11c1259a607741ecdb3a036f84a2f7d60feaa2c`; workflow [50331494969](https://github.com/maenish-ai/HF_Caller/actions/runs/50331494969), push event, exact head SHA, conclusion **success**.
- `verify`: success, including assembleDebug, testDebugUnitTest, lintDebug and preview APK artifact upload.
- `android-instrumented`: success; `Run Android instrumented tests` step success on API 35 emulator.
- `attach-preview`: skipped by the development-branch guard. Exact test count is not inferred.
- No live Google OAuth/Drive appData, two-physical-device acceptance, deployment, or independent audit is evidenced by this run.


## Drive URL/file-ID boundary tests — 2026-12-18
- Source commit `0a39a21f18c395bdebfddc994d619d600d4b47c0` adds `acceptsOnlyCanonicalGoogleUploadVariants` in `DriveBackupTargetTest`.
- Test execution is pending. No Gradle/JUnit/lint/emulator or live Google Drive test is claimed for this commit. Verify the push-triggered workflow on this exact SHA before marking tested.

- Exact-source push workflow [50353268523](https://github.com/maenish-ai/HF_Caller/actions/runs/50353268523) was created for `0a39a21f18c395bdebfddc994d619d600d4b47c0`; last observed state: `verify` in progress during Android SDK setup. No test result is claimed until completion.
