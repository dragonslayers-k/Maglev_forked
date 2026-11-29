# Native Media3 Player first implementation — 2026-11-29

## Why this change

User's Galaxy acceptance for #893: browser PiP still fails, some media candidates are still missed, and YTDLnis parity is not present. V3 P0-4 and the newer product implementation master require actual player/surface lifecycle and PiP playback/return E2E. The previous browser path used WebChrome fullscreen custom-view + Activity PiP and was rejected repeatedly on Galaxy.

## Implemented source candidate

- New Android Activity: `modules/maglev-engine/android/src/main/java/com/maglev/engine/player/MaglevMediaPlayerActivity.kt`.
- Uses ExoPlayer + Media3 PlayerView as an app-owned playback surface, not the WebView fullscreen custom view.
- Added Media3 ExoPlayer/UI/HLS/DASH dependencies (1.5.1) in the maglev-engine Android library.
- Registered the Activity with Android PiP support and orientation/screen-size config handling.
- Player supports HTTP(S) sources, scoped Referer and User-Agent passed from the browser, direct progressive media and HLS/DASH media source modules. It does not log source URLs or request headers.
- Exposes native `openNativePlayer` through MaglevEngine TypeScript API.
- Browser long-press media menu now offers **앱에서 재생** for detected direct/HLS/DASH URL candidates; HLS/DASH still have the existing download-to-Transfers action.
- PiP is requested from the actual ExoPlayer activity while playback is active; PlayerView/player instance remains attached to the same Activity through PiP.
- Added JS contract assertions for menu routing and Activity/dependency registration.

## Not yet implemented / not claimed

- This first candidate does not yet include a MediaSession foreground playback service, lock-screen/notification controls, screen-off background playback acceptance, queue persistence, subtitle attachment, or full YTDLnis RuntimeManager/playlist/batch/postprocessing parity.
- It cannot play opaque blob/MSE data that has no accessible HTTP(S) source. It does not bypass DRM/EME.
- HLS/DASH playback source support is compiled in, but device network/session-header compatibility still requires Galaxy E2E.
- Native Player PiP is a new route, not proof that the old WebView PiP path is fixed. The browser PiP menu should be considered separate until it launches/retains this Player for the selected candidate.

## Source commits

- Activity: `dc5fa4edb76fe84dd2c0a3b4a0de36c67058ed11`
- Media3 dependencies: `b4cdec9bc8d1dd7f01bd3a4b0e87b32215cd4cdf`
- Manifest: `d6d7ebdf43229e6fa881c37b7786afe893f97464`
- Native bridge: `7130a553f8e8a284fbaec436dd080f9d03c37044`
- Type/API bridge: `25be8edc3cfd8c4a2cc25ab11fb797eb71d435ec`, `e70a33daa1a16256831f520d65ab95bab4903c74`
- Browser action: `47f672ab7fb066ac5e3319fcd4d00d4b55a2f677`, `bd7b9ac00f238cd8474786e8f993234b52abac2e`, `12141084727f1af2ac45dfee96f9e41a6871aa41`
- Regression contract: `20ca3ae586443764e88b3249bcfa3556db05e37e`

## CI status at this record

- Latest exact source/test head: `20ca3ae586443764e88b3249bcfa3556db05e37e`.
- Actions #900 run `46233470097`: queued/pending when recorded; no jobs/artifact yet.
- Earlier rapid-push runs #895–#899 were cancelled/superseded before complete execution; they are not code passes.
- #894 (documentation audit head) was still in APK build at NDK install when last checked; its result does not validate the new native Player source.
- Next gate: #900 exact head full CI/APK. If Kotlin/Gradle fails, inspect that job log and correct before any device candidate. If CI passes, extract APK hash and then test app-menu playback of a direct MP4 and actual PiP surface; do not claim old browser PiP or background MediaSession fixed.

#702 baseline remains immutable. PR #10 remains Draft. No merge/release promotion until Galaxy acceptance.
