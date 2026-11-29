# CI #889 APK build audit — 2026-11-29

- Actions run: https://github.com/dragonslayers-k/Maglev_forked/actions/runs/46227708209
- Workflow run ID: `46227708209`; run #889; source commit: `a5446293e7c72532b582f478fb002a143b4c96b9` (`Fix PiP privacy contract regex`).
- Overall conclusion: **SUCCESS**. Contract tests, JS typecheck/unit/contract/assistant eval, Rust/WireGuard tests, ABI plan, ARM64 native build, Android APK build, signing verification, versionCode verification and APK upload all passed. Conditional PR APK reuse and Accrescent APK-set steps were skipped by workflow conditions.
- `apks` artifact ID `15297136224`, 59,190,157 bytes; Actions digest and locally confirmed ZIP SHA-256: `3293e7a6558102176756206c708e27ab8ae0973b08f186a106a75fcb6353fe43`.
- Extracted `app-arm64-v8a-release.apk`: 63,702,587 bytes; SHA-256 `6f54b479141ffa6a0f6520f1d521f18b4bd164250584d86711936f83c2ea34a3`. Artifact contents confirmed ARM64 native libraries. CI reports APK signing verification and versionCode verification successful.
- Artifact is available in the Actions run. CI pass means build/test/signing gates passed; it does **not** prove Galaxy runtime PiP, MediaSession/background playback, audio-only throughput, browser recording/capture or complete V3/P5 acceptance.
- Preserve #702 baseline; PR #10 remains Draft; do not promote/release until user runtime gates pass. User already rejected #881 for PiP; do not request its reinstall or retest.
