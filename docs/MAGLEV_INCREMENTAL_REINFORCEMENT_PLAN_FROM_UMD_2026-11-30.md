# Maglev 증분 보강 설계 — Unified Media Downloader v0.1.1 대조 결과

- 기준일: 2026-11-30 KST
- 대상: dragonslayers-k/Maglev_forked / PR #10 Draft
- 보호 기준선: recovery/2026-11-28-user-baseline-702 / #702
- 결정: 기존 Maglev 제품·엔진을 보존하고 UMD v0.1.1의 모듈 경계·데이터 계약·수용 기준을 adapter/DTO로 증분 적용한다. 대규모 코드 교체나 신규 앱 전환은 승인하지 않는다.

## 1. 최신 자료 대조

첨부 MASTER_DEVELOPMENT_SPEC_KO.md는 v0.1.0 초안이다. UMD main에는 이를 보강한 v0.1.1과 Architecture Contracts, Feature Catalog, Source Porting Map, Phase Gates, YTDLP Android Integration Decision, WP1/WP2/WP12 상태, Barrel UX 및 Maglev/Smart Connect reference가 존재한다.

UMD main 확인 커밋: 6a3801ced60a7bb4d1b6927289df6b9fdc706ee5.
UMD PR #20 work/final-candidate-mainline은 Draft/미병합, head e1e34589e4e517ff291c4281edbef8434cc53134, 115개 파일 변경. 현재 CI #424는 FAIL: src/core/dash/manifestParser.ts(17,1) TS1005 '}' expected. Android native tests와 APK build는 skip됐다. PR 설명의 과거 #280 성공은 이전 SHA의 결과로 현재 head의 증거가 아니다.
따라서 UMD는 구조·feature catalog·UX·일부 코드 패턴을 참고하되, Draft PR을 완성 구현으로 취급하거나 통째로 이식하지 않는다. root license도 저장소 metadata에 지정되지 않아 코드/바이너리 재사용 전 출처·기여·의존성·재배포 권리를 확인해야 한다.

## 2. 채택할 구조적 개선

Intake → MediaCandidate / DownloadIntent → CapabilityResolver → TransferCoordinator → EngineAdapter → OutputValidator → Storage / Library

이 경계를 기존 Maglev 위에 얹는다. UI, EngineHost, Rust 실행 엔진, WireGuard, Storage 경로를 대체하지 않는다.

### 보존할 기존 Maglev 자산

| 영역 | 소스 | 결정 |
|---|---|---|
| UI/브라우저 | app/, components/, app/browser.tsx, TabWebView, MaglevBrowserView.kt | 유지, Barrel Page Tools만 단계적으로 보강 |
| 미디어 발견 UI | FoundTray, StreamSheet, FoundDownload, MediaMenu | 유지, candidate/capability 정보 추가 |
| Transfer authority | EngineHost.kt, MaglevTorrentService.kt | 단일 canonical owner로 유지 |
| Direct/Range/Resume | native/maglev-core/src/http_dl/, segments.rs, sidecar.rs | 재사용, Kotlin Range 복제 금지 |
| HLS VOD/DASH VOD | Rust stream/hls.rs, stream/dash.rs, StreamMuxer.kt | 기존 parser/segment/mux 유지 |
| Torrent | Rust/librqbit + bridge | 유지, 두 번째 엔진 금지 |
| YouTube | YoutubeDownload.kt, NewPipeYoutube.kt, app/youtube-download.tsx | 기존 format→EngineHost handoff 유지 |
| Network/WireGuard | NetworkRouteProvider.kt, WireGuardController.kt, profile store | 유지, Smart Connect만 별도 policy |
| Storage/SAF | StorageManager.kt, SafStorageManager.kt, FileProvider | 유지 |

현재 YoutubeDownload.add()는 선택 포맷과 request headers를 구성한 뒤 EngineHost.addDownload(mediaUrl, options)에 전달한다. 별도 queue로 옮길 이유가 없다.

## 3. 신규 논리 모듈을 기존 구현에 연결

| 논리 모듈 | 책임 | Maglev에 적용하는 방법 |
|---|---|---|
| IntakeNormalizer | URL/share/clipboard/browser source 정규화 | 기존 parser/intent 위 얇은 facade |
| MediaCandidate | evidence/source/protocol/confidence/expiry/capability | 기존 FoundItem의 mapper 또는 optional 확장 |
| RequestContextRef | page URL/origin/tab/UA/Referer/허용 헤더 참조 | secret 원문은 DTO/일반 DB/log 금지 |
| CapabilityResolver | direct/HLS/DASH/yt-dlp/torrent/unsupported 판정 | 기존 probeUrl, probeStream, YouTube parser |
| EngineAdapter | validate/probe/enqueue/pause/resume/cancel/event | EngineHost 호출 중계, task state 중복 금지 |
| TransferProjection | EngineHost/Rust snapshot을 공통 UI 모델로 변환 | 기존 task ID/event 유지 |
| OutputValidator | 파일 존재/크기/extension/container/codec/playability | Library 등록 전 검증 |
| NetworkPolicyResolver | global/site/task/client route | 기존 NetworkRouteProvider/WireGuard 위 policy layer |

MediaCandidate와 DownloadIntent는 작업 전 모델이다. Transfer ID·상태·이력은 EngineHost/Rust가 계속 소유한다. UMD의 AsyncStorage DownloadManager/Expo FileSystem DirectFileEngine를 가져오면 두 번째 canonical queue가 생기므로 금지한다.

## 4. 실기기 실패를 해결할 기능별 보강

### 미디어 인식
- 기존 WebView observer/FoundTracker/mediaHitScript 유지.
- DOM video/audio/source의 src/currentSrc/lazy 속성과 동적 변경, SPA navigation, MutationObserver lifecycle, shadow DOM/iframe 범위를 fixture로 검증.
- Fetch/XHR/Resource Timing URL에 응답 MIME/status 등 비민감 metadata를 결합.
- extension 없는 URL도 WebView 응답 MIME으로 후보화.
- HLS/DASH는 suffix만으로 확정하지 않고 probe/parser 결과와 구분.
- dedupe는 page/tab/source identity와 evidence를 반영.
- 후보 표시, protocol 인식, 실제 다운로드 가능 bytes 확보를 별도 상태로 관리. Blob/MSE는 byte capture 전 download-ready 금지.

### YouTube / yt-dlp / YTDLnis
- runtime readiness/version/오류 원인 진단.
- 전체 format inventory(codec/container/fps/bitrate/filesize exact/estimated).
- audio-only, video-only, separate A/V merge, playlist item selection, batch enqueue.
- subtitle language/auto subtitle/thumbnail/metadata/chapter/filename 옵션.
- 실제 progress bytes/speed/ETA, task cancel/retry/terminal reason.
- post-process 후 output container/codec/playability 검증 및 민감 로그 차단.

현재 Maglev adapter는 metadata/format resolution과 NewPipe fallback은 있지만 YTDLnis RuntimeManager/패키지 관리·worker/options 전체와 동등하지 않다. UMD PR #20의 YtDlpModule은 initialize/extract/download/cancel, task ID, progress/state event, continue, playlist/subtitle 옵션을 참고할 수 있으나 Draft/CI 실패 상태다. Maglev 0.18.1과 UMD 2.0.4-cancel runtime을 같은 URL/네트워크/Galaxy에서 비교해 EJS/JS runtime, FFmpeg merge, playlist, subtitle, cancel, APK footprint를 확인한 뒤 선택한다. 어느 runtime이든 Transfer는 EngineHost 하나로 유지한다.

### Player / MediaSession / PiP
- MediaSessionService가 ExoPlayer와 재생 상태의 단일 소유자가 된다.
- Activity는 MediaController로 service에 연결하고 PlayerView를 표시한다. Activity가 ExoPlayer를 직접 소유·해제하지 않는다.
- PiP는 같은 controller/player surface/playback state를 유지한다.
- Background는 mediaPlayback foreground lifecycle, audio focus, notification, lock-screen/Bluetooth control로 별도 검증한다.
- Browser handoff는 page-scoped Referer/UA/허용 헤더와 NetworkPolicy를 적용한다.
- Blob/MSE는 실제 비DRM capture/finalize 이전까지 재생·다운로드 가능으로 가장하지 않는다.

기존 MaglevMediaPlayerActivity 단독 prototype은 MediaSessionService가 빠졌고 mock bridge 누락으로 #901 typecheck를 실패시켰으므로 철회한다.

### Network / Smart Connect
- Smart Connect Off/Auto/Always는 NetworkPolicy로 둔다. DNS/Proxy/WireGuard transport와 같은 기능으로 취급하지 않는다.
- WebView, yt-dlp/Python, Rust direct/HLS/DASH, Media3, subtitle/API, Torrent client별 route coverage를 독립 검증한다.
- Auto는 eligible failure만 bounded retry. 401/403/404/TLS/5xx를 차단으로 일괄 분류하지 않는다.

### HLS Live / MSE
- HLS Live는 VOD와 별도 recorder state machine.
- MSE metadata detection과 실제 appendBuffer bytes capture를 분리하고 bounded queue/backpressure/finalize/hash/playability test를 둔다.
- DRM/EME/Widevine/FairPlay 우회 금지.

## 5. UMD에서 가져올 것 / 가져오지 않을 것

| UMD 항목 | 결정 |
|---|---|
| Module contracts / ownership | 채택 |
| MediaCandidate / DownloadIntent | FoundItem mapper로 흡수 |
| Feature Catalog / evidence grades | 채택 |
| OutputValidator | 채택 |
| DirectRange Kotlin module | 코드 복제 보류, test reference만 활용 |
| UMD TypeScript DownloadManager / AsyncStorage | canonical queue로 채택 금지 |
| UMD DirectFileEngine | Maglev Rust direct 대체 금지 |
| UMD yt-dlp runtime | isolated compatibility spike 후 adapter로 선택 |
| UMD detectorScript | fixture/metadata contract 참고 |
| Barrel Page Tools/Settings IA | 기존 components/settings owner에 항목별 연결 |
| Activity-only Media3 prototype | 채택 금지 |

## 6. 증분 실행 순서

A. 기준선/빌드 복구: #702/PR #10 보호, Activity-only prototype 철회, #901 typecheck 오류 제거.
B. Intake/MediaCandidate adapter: 기존 parser/share/browser event를 facade에 연결. 새 DB/queue 금지.
C. 감지→선택→Transfers E2E: direct MP4, extensionless MIME, lazy DOM, SPA, shadow player, HLS, DASH fixture와 실제 사용자 사이트.
D. YTDLnis capability closure: runtime 비교, formats, playlist, subtitle, merge, progress/cancel, output validation.
E. Player: MediaSessionService → MediaController/PlayerView → foreground/background → audio focus/notification → PiP 순 검증.
F. Audio throughput: 206/Content-Range/validator/active parts/bytes per sec/proxy/retry를 관찰한 후 원인별 수정.
G. Network/Barrel/Capture: client route matrix, Smart Connect, HLS Live, MSE, subtitles, SAF, Page Tools/Adblock/Userscripts를 각각 별도 gate.

## 7. DoD / 사용자 acceptance

상태를 SPECIFIED → IMPLEMENTED → UI_CONNECTED → ENGINE_CONNECTED → UNIT_TESTED → INTEGRATION_TESTED → EMULATOR_VERIFIED → DEVICE_VERIFIED → ACCEPTED로 분리한다. CI green, APK upload, Activity PiP entry, visible button, detected URL은 완료 증거가 아니다.

#893 사용자 실패 acceptance: (1) PiP 실제 frame/audio/resize/exit/return, (2) 누락됐던 사이트의 candidate→probe→download 또는 정확한 unsupported reason, (3) YTDLnis format/playlist/subtitle/merge/cancel/progress/output integrity. 테스트 APK SHA-256와 설치 APK SHA-256가 일치할 때만 해당 결과를 그 source head에 귀속한다.

## 8. 즉시 결정

- #702 불변, PR #10 Draft 유지.
- UMD v0.1.1과 PR #20은 구조/feature catalog/reference로 사용. PR #20 current head는 CI #424 실패이므로 wholesale port 금지.
- 기존 Maglev working path 삭제/교체 금지.
- 다음 기능 변경은 Gate B MediaCandidate/Intake adapter. 기존 UI·Transfer path 위에 mapper/facade만 추가.
- Player는 MediaSessionService 설계/검증 전 Activity-only 코드 추가 금지.

## 9. 사용자 승인 추가사항 — YTDLnis UX / Barrel Browser / Media Player (2026-11-30)

사용자 승인: 제안한 세 방향(① YTDLnis/yt-dlp 주력 + NewPipe fallback, ② Barrel 기능 대폭 이식, ③ Player/MSE/HLS Live/WireGuard 분리 모듈)을 모두 승인. 단, YouTube 및 지원 사이트 다운로드 UX는 yt-dlp CLI/단순 포맷 선택 UI가 아니라 **YTDLnis 앱의 실제 UI/UX와 기능 흐름**을 목표로 한다.

### 9.1 YTDLnis 전용 다운로드 UX (YouTube 및 지원 사이트에 한정)
- 기존 Maglev browser/download UX 전체를 바꾸지 않는다. YouTube/support site 판별 후 해당 source에 한해서 YTDLnis-style flow를 연다.
- UX target: URL/source intake → media info/extractor → format picker (video/audio, codec/container, resolution/fps/bitrate/filesize) → merge/postprocess options → subtitle/metadata/thumbnail/playlist selection → queue/progress → cancel/retry/error detail → completed output validation.
- Must match functional behavior, not merely visual skin. Include adaptive/format availability, audio-only extraction, separate video+audio merge, playlist item selection, subtitle language/manual+auto where supported, filename/template, metadata, thumbnail, chapter, progress/speed/ETA and actionable extractor/runtime errors.
- Existing Maglev EngineHost remains the one transfer/task authority. YTDLnis-like screen and extractor adapter feed its canonical task; do not add a second independent queue/history.
- NewPipe is secondary fallback only, used when yt-dlp runtime/extraction is unavailable or unsupported and when its returned media can be reliably handed to the same task owner. Show source/fallback reason; do not silently downgrade selected format/quality.
- Acceptance must compare against installed YTDLnis on same device, same URL, same network: detection latency, supported formats, audio-only, playlist, subtitles, merge, cancel, output validity. Record cold/warm detection median and P95 from reproducible test set; no unsupported speed claims.

### 9.2 Browser: Barrel as primary reference
- User explicitly approves broad adoption of Barrel browser composition and useful features. Barrel becomes primary browser UX/feature reference, not merely a few settings cards.
- Inventory and port by feature group: navigation/tab/session UX; page tools; download/media detection; site-specific settings/permissions; adblock/allowed sites/hidden elements; userscripts and script manager if source/permissions allow; search/settings information architecture; Smart Connect controls; download panel and media selection affordances.
- Preserve Maglev browser host, existing WebView lifecycle, security boundaries, tab model, and working functions. Map each Barrel feature to an existing owner or a bounded new module; do not wholesale replace browser core.
- For each feature, specify source path/reference, Maglev destination, user-visible entry point, permission/privacy impact, engine connection, tests, and acceptance. Implement actual behavior before marking UI complete.

### 9.3 Media PiP / background / Korean subtitles
- Add native media player capability with MediaSessionService as the sole ExoPlayer owner; Activity/PlayerView uses MediaController. PiP must keep the same player/session/surface and preserve video frame/audio through enter, resize, exit, return and rotation.
- Background playback: foreground media service, audio focus, notification/lock-screen controls, headset/Bluetooth, screen-off, task removal and service restart policy. Validate audio and video separately.
- Korean subtitle capability is a first-class requirement: external SRT/VTT/ASS where supported, embedded tracks, track/language selection, Korean encoding/UTF-8/CP949 handling, timing/offset, style/size/position, and subtitle persistence across PiP/background/rotation. Never claim Korean subtitle support from a visible menu alone.
- Player source handoff must preserve allowed page context (Referer/UA and explicitly permitted headers) without exposing credentials in logs or persistent general DTOs. Blob/MSE remains unavailable until a real non-DRM capture/finalize path exists.

### 9.4 #902 user-installed acceptance result
- CI run #902 (46408036423, source 1570f26b95c20d1f435c67e812fc39d37e8186e0) completed success: JS checks, Rust tests, contracts, ABI plan, ARM64 native build and APK build passed; PR APK reuse was skipped as expected.
- User installed #902 and reported: YouTube download broken again; audio download unavailable; media PiP/background playback still fail; browser recording unsupported with message “브라우저 녹화는 아직 지원되지 않습니다. 직접 미디어 주소나 HLS/DASH를 확인하세요.”
- Therefore CI/build status = PASS, user feature acceptance = FAIL. #902 is not a final candidate. Do not attribute the failures to the user or ask them to reinstall the same build.
- Release gates now explicitly require restored YouTube/audio path and YTDLnis-like end-to-end behavior; real PiP/background playback; browser capture/recording path or explicit supported capability completion. Detection-only or HLS/DASH manual URL instructions do not satisfy browser recording requirement.
