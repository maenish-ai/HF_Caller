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

## Current branch
- Branch: `codex/hf-caller-device-publication`.
- Current changes: authenticated device publish/unpublish client, explicit endpoint UI, host/fingerprint/port/lease validation, documentation and CI dependency-cache ordering.
- Validation: pending CI for the current branch. Do not mark this batch passed until its run completes.
