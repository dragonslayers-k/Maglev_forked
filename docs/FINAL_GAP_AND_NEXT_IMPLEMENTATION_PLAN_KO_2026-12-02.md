# 최종본 잔여 기능 구현 백로그 및 실제 수용 기준 (2026-12-02)

> 목적: CI 성공과 실제 제품 기능을 분리하고, #702 기준선을 보존하면서 사용자가 요청한 최종 기능을 실제 구현·검증한다.
> 상태: **미완성 / 사용자 실기기 #1078·#1079 피드백으로 기능 수용 FAIL**.
> 보호 기준: CI #702 SHA `45e685603a3a23507b61cb49398a78380d5db7a5`. PR #10 draft / recovery branch only. main, base #702, releases are not to be promoted without explicit approval.

## 1. Latest action truth

- #1078 run 46864874147, head `fa5e234a98a4bc3c660bfb078eb09a399e2cab6c`: overall SUCCESS; emulator Maestro 18/18.
- #1079 run 46872085010, head `bef604e77408477659179bb7dee9473a451a2383`: overall SUCCESS; emulator Maestro 18/18.
- #1079 was triggered by audit-document update after #1078; it did not add app feature code. Therefore #1078 and #1079 do not demonstrate functional improvement over each other.
- User installed both and reports no observable improvement in YTDLnis UX/runtime, PiP, background playback, or Korean subtitle-source integration. Product acceptance: **FAIL**, regardless of CI green.
- #1079 APK build log says `No release keystore secret; APKs stay debug-signed`, and apksigner reports the Android debug certificate (SHA-256 `fac61745dc0903786fb9ede62a962b399f7348f0bb6f899b8332667591033b9c`). User says all GitHub secrets are registered; investigate why the PR job does not receive `MAGLEV_KEYSTORE_B64`. Do not ask user to re-enter secrets without first checking secret scope/event/job environment and workflow references.
- #1077 was 17/18 due Korean UI/accessibility selector mismatch. #1078 corrected selector and 18/18 passed. This is test maintenance, not product feature implementation.
- #1078/#1079 artifacts are CI/test builds; debug-signed APK is not a production release and may not update an installation signed with the release key.

## 2. Implementation status — source reviewed on recovery branch

### P0 — YouTube/YTDLnis runtime and extraction parity (release blocker)
Current: `YoutubeDownload.kt` still initializes bundled `youtubedl-android 0.18.1`; `YtdlpRuntimePackageCatalog.kt` is read-only inventory. `app/settings/ytdlp-runtime.tsx` explicitly says helper packages are not installed/updated/connected. Active extractor is `youtubedl-android`, helper packages unused.

Required work, in order:
1. Stable-only package release resolver for official `deniscerri/ytdlnis-packages`; choose exact package + current ABI asset, never arbitrary first asset/prerelease.
2. Verify official package ID, release channel/tag, ABI, APK signer certificate, published SHA-256/digest, size, HTTPS origin/redirect. Add positive and negative tests.
3. Download to app-private staging with cancellation/resume; launch Android PackageInstaller user-consent flow; after return re-query installed package/version/signer/nativeLibraryDir.
4. Extract `lib<executable>.so` and `lib<executable>.zip.so` to versioned private staging, validate executable/payload, self-test, atomically activate; retain last-known-good and rollback.
5. Implement one RuntimeManager/ProcessExecutor: environment PATH/LD_LIBRARY_PATH/SSL/TMPDIR, JSONL typed metadata, process tree cancellation, timeout, safe stderr redaction, no token/cookie/signed URL logs.
6. Connect Python + yt-dlp stable runtime first; FFmpeg/FFprobe next; only add Node/Deno/QuickJS/curl-cffi/PO token packages when their capability is required and compatibility-tested. Existing transfer queue/EngineHost remains sole task/ID/state owner.
7. Repair YouTube media-kind partial extraction and audio-only enqueue/output path; exact selected format/client/codec/container must survive to task execution. No silent downgrade.
8. Add real tests: package catalog, stable tag/ABI selection, digest/signer/package mismatch, install return/state, corrupt payload, rollback, extractor process and actual public test URL output validation.

### P1 — YTDLnis-style download experience (YouTube and supported sites only)
Current: `app/youtube-download.tsx` is a basic format selection screen; it is not full YTDLnis UX.
Required: typed media info; video/audio inventory with codec/container/size certainty; audio-only and A/V merge; playlist single/selected/all; manual/automatic subtitle selection and subtitle-only; metadata/thumbnail/chapter/filename template; post-processing and output format only when runtime supports it; progress/speed/ETA/cancel/retry; runtime package/version status. Use existing EngineHost queue, no parallel transfer DB. Stable-only source policy.

### P2 — Native playback, PiP, background and subtitles
Current: PiP request/compact UI is not successful native PiP; earlier standalone Activity prototype was withdrawn because it lacked MediaSessionService/Controller lifecycle. User reports PiP and background playback still fail.
Required:
1. Media3 ExoPlayer owned by MediaSessionService; Activity PlayerView attaches via MediaController; foreground media notification, audio focus, task/process lifecycle and stop semantics.
2. PiP uses the same live Player/controller/surface, native mode callbacks (not optimistic JS flag), correct active video aspect ratio, restore on exit; browser video should route to native player when WebView PiP is unreliable.
3. YouTube captions: enumerate manual and auto captions, Korean language preference, SRT/VTT conversion, subtitle-only output and mux track; show source/language/format accurately.
4. Extend external Korean subtitle sources only after live provider test, source licensing/availability review, parser fixtures and settings enable/disable integration. Existing generic subtitle providers are not proof YouTube captions work.
Acceptance: emulator E2E plus Galaxy test: start video, home/background for 5+ minutes, lockscreen controls, enter/exit PiP, continue audio/video, subtitle sync and Korean track selection.

### P3 — Browser media detection, download-while-playing and recorder/live
Current: browser detection/basic candidate tests exist; user still sees unsupported recording behavior. Not complete.
Required: DOM video/audio/source/currentSrc and dynamic MutationObserver; request/response metadata and manifest candidates with scoped Referer/session headers; HLS/DASH master/representation/audio/subtitle parsing; candidate dedupe/confidence; MSE SourceBuffer/append observation where accessible; blob URL must not be treated as ordinary HTTP. Download while playing; HLS Live recording state machine (start/stop/segment ledger/discontinuity/recovery/finalize/mux/validate); storage/time/concurrency limits; DRM/EME must be rejected, never bypassed. Route candidates into existing transfer coordinator. Test several real non-YouTube sites on device.

### P4 — WireGuard/Smart Connect and integration stability
Preserve the app-local userspace WireGuard proxy design, separate from Android system VPN/AdGuard and never route all phone traffic accidentally. Validate browser + downloader same intended route, reconnect/timeout, auth, proxy/site rules and no leak. This is not considered done by tunnel toggle alone; test handshake and actual egress/blocked-site behavior.

### P5 — full localization, UX and regression
Full Korean audit of all routes, settings, dynamic/native errors, permission/share/install states, empty/loading/failure states; remove mixed-language UI except provider names/user data. Keep exact selectors/accessibility labels aligned with Korean UI. Add localization coverage gate.

## 3. Required work order (do not skip)
1. Establish stable release signing availability in CI; verify PR job sees configured repository secrets. #1079 did not.
2. P0 runtime package installation/update/activation + safe rollback; tests and real public URL extraction.
3. P0 YouTube audio/video regression and exact format enqueue; public URL audio-only + video output tests.
4. P1 YTDLnis typed workflow and playlist/subtitle/processing controls.
5. P2 MediaSessionService + MediaController + PiP + YouTube Korean subtitles.
6. P3 browser observer/MSE/HLS live recorder and download while playing.
7. P4 Smart Connect/WireGuard real route acceptance.
8. P5 localization sweep, full UI test, final signed APK and upgrade install.

## 4. Release gate and reporting format
For each feature report four independent states: **Implemented / CI-tested / Emulator-tested / Galaxy-tested**. Never infer one from another.
Final candidate requires:
- all blocking unit/contract/native tests pass;
- feature-specific E2E for runtime install/update/rollback, YouTube audio/video, playlist/subtitle, background/PiP, browser detection/recording, transfer resume/cancel;
- install and actual output validation on emulator; then Galaxy real-device validation;
- signed ARM64 APK with intended release certificate, package `com.maglev.plus`, version/versionCode/ABI and SHA-256 verified;
- update-from-existing-install tested with same signing identity;
- Korean docs/status/changelog updated;
- user approval before merge, baseline #702 promotion or release.

## 5. Current next task
Start P0-1: inspect the #1079 workflow secret context and fix the mismatch without exposing secret values; then implement the stable helper package resolver/install-consent/verify pipeline. Do not trigger repeated long emulator runs for documentation-only commits unless they are explicitly needed to validate workflow behavior.
