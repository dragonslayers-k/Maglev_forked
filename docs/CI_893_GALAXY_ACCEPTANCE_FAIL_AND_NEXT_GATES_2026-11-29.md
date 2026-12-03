# CI #893 Galaxy acceptance failure + V3/latest-plan reconciliation — 2026-11-29

## User device verdict

User installed CI #893 and reported:
- PiP still does not work.
- Video/media recognition still misses some videos.
- YouTube download does not provide the expected YTDLnis feature set; user reports no meaningful functional difference from prior APKs.

**Galaxy acceptance: FAIL.** This overrides CI green. Do not ask the user to reinstall #893 or any already-rejected #881/#893 candidate as a fix.

## Actions #893 record

- Run: https://github.com/dragonslayers-k/Maglev_forked/actions/runs/46229618294
- Run ID: `46229618294`; run number #893; exact head `87ea89db51a38ed24835e2261ffd2142807be28e`.
- Conclusion: SUCCESS. Rust/WireGuard tests, JS typecheck/unit/contract/assistant eval, ABI plan, ARM64 native build + 16 KB LOAD alignment, Android APK build, signing verification, versionCode verification and artifact upload succeeded. Conditional PR APK reuse and Accrescent APK-set steps were skipped by workflow conditions.
- #892 run `46229576976`: CANCELLED/superseded, not a code test failure.
- APK artifact `apks` ID `15298031438`, 59,190,160 bytes; ZIP SHA-256 `59eb28e2e23b9de6fa026d464d88b37e002de9a22c1a9d17fb3a0a6b6f00bf91`.
- Extracted ARM64 APK: 63,702,587 bytes; SHA-256 `208a765b19e16ece6280b01c10359da1ba3fb14245925e3320d97a8cc8094568`.
- CI verifies build/tests/signing/version only; it does not pass Galaxy PiP, media recognition, or YTDLnis parity.

## What #893 actually changed

The functional PiP source correction in the candidate ancestry was commit `0f456bd42f565f98ae890bc255bae9585bc5aa92`: it serialized the browser-menu PiP transition after the fullscreen surface layout and avoided the duplicate Activity PiP call. The later #883/#889/#893 work primarily added privacy-safe PiP lifecycle/geometry logs and fixed their compile/test assertions (`53d84f0`, `8c9bd3d`, `e4e7cc9`, `a544629`). These changes improve diagnosis and CI reliability; they do **not** replace the WebView surface with a proven playback player or demonstrate successful PiP on Galaxy. User rejection confirms the browser-WebView PiP path remains functionally broken.

## Requirements authority comparison

- User-linked V3: `docs/MASTER_INTEGRATED_REQUIREMENTS_GAP_ANALYSIS_PLAN_V3_2026-11-28.md` remains the integrated requirements/gap master and safety baseline.
- Newer/additive 2026-11-29 records reviewed: `docs/BARREL_UI_BENCHMARK_ADOPTION_MATRIX_2026-11-29.md` (Page Tools/settings/filter/site permissions/Smart Connect status), `docs/FINAL_PRODUCT_REFERENCE_AND_IMPLEMENTATION_MASTER.md` (durable product/reference/acceptance order), plus `docs/YTDLNIS_SOURCE_PORTING_AUDIT_2026-11-28.md`, `docs/FINAL_SOURCE_IMPLEMENTATION_MATRIX_KO.md`, and `docs/RELEASE_ACCEPTANCE_MEDIA_VPN_BARREL_KO.md`. No newer replacement integrated master was found in this branch's docs listing. The newer matrix/reference docs refine V3; they do not supersede its release gates.
- V3/latest plan P0-4: real player/video Surface retention, audio focus, rotation, background continuity, and actual PiP playback/return E2E. Activity PiP entry or diagnostic logging is not completion.
- V3/latest plan P0-3 and acceptance: browser DOM/network/manifest detection must create real media candidates, preserve scoped request context, and reach selection → existing Transfers queue. Current observer/hit paths are partial; user's missed videos mean this gate fails.
- YTDLnis audit: Maglev has yt-dlp metadata/format extraction, NewPipe secondary fallback, format selection UI and a Transfers handoff. It does **not** yet port YTDLnis's full RuntimeManager package set (Python/FFmpeg/aria2/Node/Deno/QuickJS), persisted task/worker model, playlist/batch, complete options and verified post-processing pipeline. Current output-container choices and converter code are not parity evidence; conversion must verify actual codec/container.
- The 2026-11-29 Barrel matrix marks Page Tools, site rules, Smart Connect, filter management and site permissions partial/unimplemented. These are not considered delivered merely because UI elements or docs exist.

## Correct next implementation gates (runtime-first)

1. **P0 playback foundation:** stop treating the WebView fullscreen popup as the player. Implement a selected-media playback path using a real native/Media3 Player surface for supported direct MP4 first; keep source URL and scoped request headers safely, render frames/audio, and provide Player lifecycle. Then add MediaSession/foreground playback service, audio focus, notification controls and screen-off/background survival.
2. **PiP only after native playback:** enter PiP from the actual Player surface, preserve player instance/surface and playback state, test resize/rotation/exit/return. Do not rework only Activity flags or add another diagnostic-only patch.
3. **Browser detection E2E:** add deterministic fixtures for direct MP4/WebM, lazy DOM, shadow/custom players, HLS and DASH. Ensure candidate refresh/merge → quality sheet → existing queue preserves page-scoped Referer/UA/auth context. If no extractable URL/segment, show an honest capability reason; do not call it recognized/downloadable.
4. **YTDLnis parity as a separate integration gate:** runtime/JS challenge dependencies and licenses; playlist/batch; task persistence/retry; format inventory/codec/container correctness; FFmpeg post-processing with real output validation; subtitle/metadata options. Preserve Maglev Transfers and the #702 working YouTube-video path.
5. Full CI and exact APK hashes after each scoped source gate; device acceptance is required before promotion. Keep #702 immutable, PR #10 Draft, no release yet.

## Decision

#893 is a **successful CI build but rejected runtime candidate**. Do not advertise a final APK or promote this head. Next work must introduce a visible, user-facing playback/detection/YTDLnis capability change, not another diagnostics-only PiP commit.
