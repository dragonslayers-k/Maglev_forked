# YTDLnis 런타임·패키지·다운로드 UX 증분 이식 구현 기준 — 2026-11-30

## 목적

YTDLnis의 화면만 흉내 내거나 `yt-dlp` CLI 옵션만 노출하지 않는다. YTDLnis가 사용하는 앱/런타임/패키지/추출/옵션/작업 UX를 기능 단위로 Maglev에 이식한다. 기존 Maglev UI shell, Browser, EngineHost, Rust Direct/Range/HLS/DASH/Torrent, Storage/Library를 통째로 교체하지 않는다.

## 원천 소스와 주요 코드 경계

| YTDLnis 원천 | 책임 | Maglev 증분 대상 | 통합 원칙 |
|---|---|---|---|
| `core/RuntimeManager.kt` | Python·yt-dlp·FFmpeg·Node·Deno·QuickJS·aria2 초기화, PATH/LD_LIBRARY_PATH/SSL/TMPDIR, 프로세스 취소·초기화 latch | `YtdlpRuntimeManager`, `YtdlpProcessExecutor` | 기존 `YoutubeDownload`에 설치/환경변수 로직을 몰아넣지 않는다 |
| `core/packages/PackageBase.kt` | bundled/helper APK, ABI별 package release 조회, 추출 위치 결정, 설치 상태·삭제·진행률 | `RuntimePackageCatalog`, `RuntimePackageProvider` | helper APK 원본 패키지·서명·SHA·ABI·버전·라이선스 검증 후 도입 |
| `Python.kt` | CPython 런타임 | Python provider | curl-cffi 및 Android ABI 호환 확인 전 필수로 강제하지 않는다 |
| `FFmpeg.kt` | FFmpeg/FFprobe binary | 현재 후처리와 병합 엔진에 연결 | 기존 FFmpegKit 의존성과 충돌·용량·codec을 비교 후 교체/공존 결정 |
| `NodeJS.kt`, `Deno.kt`, `QuickJS.kt` | yt-dlp EJS JS challenge runtime | JS challenge runtime selector | 페이지별 필요성 및 최신 yt-dlp compatibility로 선택 |
| `YTDLUpdater.kt` | yt-dlp 자체 버전 업데이트 | `YtdlpVersionUpdater` | stable/nightly 채널, digest, rollback, 실행 중 업데이트 방지 |
| `YTDLPUtil.kt` | JSONL metadata, playlist, formats, subtitle, chapters, options, progress | typed DTO 및 YTDLnis-style UX | 문자열 CLI UI가 아니라 typed model과 검증된 옵션 |
| `BgUtilsPoTokenGeneratorService` | YouTube PO Token 생성 | 별도 provider adapter | token/cookie/header는 저장소·로그에 절대 노출하지 않는다 |

## 런타임 데이터 모델

- `RuntimeComponent`: id, version, source, ABI, packageName, bundled/installed/active, digest, signerDigest, minimumAppVersion, license.
- `RuntimeRelease`: componentId, tag, assetName, ABI, size, sha256, publishedAt, sourceUrl.
- `RuntimeInstallState`: bundled, installed, active, updateAvailable, incompatible, signatureMismatch, digestMismatch, failedRollback.
- `ExtractorCapability`: python, ytDlp, ffmpeg, ffprobe, node, deno, quickjs, curlCffi, poTokenProvider, playlist, subtitles, merge, aria2.

## 보안·업데이트 규칙

1. GitHub Release API에서 package tag/asset/ABI를 읽되 asset 목록의 첫 항목을 무조건 다운로드하지 않는다.
2. 공식 source repository 및 package repository allowlist만 허용한다.
3. SHA-256를 다운로드 전후 확인하고 package APK signer certificate digest와 expected package name을 검증한다.
4. Android PackageManager visibility와 install source를 고려하며, helper APK 설치가 필요한 경우 시스템 설치 승인 화면을 명시적으로 사용한다. 앱 업데이트 뒤에 사용자 동의 없이 임의 APK를 설치하지 않는다.
5. 현재 active process가 사용하는 runtime을 덮어쓰지 않는다. 새 버전을 별도 staging 경로에 준비하고 self-test 후 atomic active pointer 변경, 실패 시 직전 버전 rollback.
6. Runtime package update와 전체 Maglev APK update를 분리한다. 앱을 재설치하지 않고 패키지 개별 업데이트 가능하도록 한다.
7. 업데이트가 실패하면 기존 bundled/last-known-good runtime이 계속 사용되며 metadata/download 기능 전체를 비활성화하지 않는다.
8. 실행 중인 yt-dlp worker는 task cancellation과 자원 해제가 확인된 뒤 종료한다.
9. runtime env(PATH, LD_LIBRARY_PATH, SSL_CERT_FILE, TMPDIR)는 provider가 한 곳에서 구성하고, 각 extractor마다 중복 환경 설정을 금지한다.
10. Cookie, PO Token, 서명 URL, Authorization, Referer 전체를 로그/analytics에 남기지 않는다.

## 다운로드 및 UI 연결

- YouTube와 지원 사이트에 한해 YTDLnis-style 화면·옵션·playlist 선택·subtitle/metadata/thumbnail/chapter/processing/work controls를 제공한다.
- 직접 파일, HLS/DASH, yt-dlp 추출 형식은 CapabilityResolver가 판정한다.
- 실제 파일 전송은 가능한 경우 기존 EngineHost/Rust 엔진을 사용한다. 엔진이 지원하지 않는 yt-dlp fragment/protocol은 별도 capability로 드러내고, 동일 Transfer ID/queue/progress/cancel contract를 만족하는 backend adapter를 추가하기 전에는 지원 완료로 표시하지 않는다.
- 사용자 선택한 format/client/codec/bitrate/container를 enqueue 시점까지 유지하고, silently downgrade하지 않는다.
- Playlist: flat metadata → user-selected entries → bounded queue fan-out → per-item error/progress. `--no-playlist`는 단일 항목을 명시적으로 요청한 경우에만 적용한다.
- Audio-only: direct URL 또는 정확히 매핑된 DASH audio representation만 선택. 임의의 video/audio muxed 형식을 audio-only처럼 표시하지 않는다.
- 한국어 자막은 manual/automatic, SRT/VTT/ASS, 언어 우선순위, subtitle-only export 및 mux track을 구분한다.

## 성능·정확성 acceptance

- 동일 기기·동일 네트워크·동일 URL에서 YTDLnis와 Maglev의 cold/warm metadata latency median/P95를 비교한다.
- YouTube: public video, Shorts, playlist, age/region/login 제한 오류, format inventory, audio-only, A/V merge, subtitle retrieval.
- 지원 사이트: 최소 10개의 실제 사이트 fixture를 Direct/HLS/DASH/yt-dlp generic/unsupported로 분류한다.
- 파일: size, container, codec, duration, playable probe 및 checksum sample.
- 전송: speed/ETA, cancellation (child process tree 포함), retry, resume and postprocess failure.
- Runtime package: update, reinstall, rollback, corrupted/wrong ABI/wrong signer/digest mismatch.

## 최종 승인 금지 조건

- CLI 실행 성공만으로 YTDLnis 이식 완료로 보지 않는다.
- 단순 format sheet만으로 YTDLnis UX 완성으로 보지 않는다.
- CI build success, app process launch, browser page detection을 실제 media download/PiP/background proof로 간주하지 않는다.
- 기능별 E2E와 실제 output validator가 실패/미구현인 경우 사용자에게 설치 검증을 넘기지 않는다.


## 2026-11-30 source-level package architecture confirmation

The exact upstream source was inspected (not inferred from the UI):

- YTDLnis RuntimeManager.kt initializes Python, FFmpeg, aria2c, NodeJS, QuickJS and Deno; builds a single process environment including PATH, LD_LIBRARY_PATH, SSL certificate path, Python home, npm paths and temp directory; tracks cancellable child processes and serializes runtime initialization/update.
- YTDLnis PackageBase.kt first resolves bundled libraries, then checks an installed helper APK by package name. It reads that helper APK's nativeLibraryDir, looks for lib<executable>.so, and extracts the matching lib<executable>.zip.so payload into app-private storage. The installed helper package takes precedence over bundled package data.
- The package repository app/build.gradle.kts defines app IDs com.deniscerri.ytdl.python, com.deniscerri.ytdl.ffmpeg, com.deniscerri.ytdl.nodejs, com.deniscerri.ytdl.deno, and com.deniscerri.ytdl.aria2c; package releases are ABI-split. This source architecture is the implementation reference, not the YTDLnis app identity/UI branding.
- YTDLnis exposes package-specific update/install state independently from its main APK; helper packages are installed/updated through Android's package installer and then selected by RuntimeManager. Maglev must not merely update the youtubedl-android bundled yt-dlp executable and claim package parity.

### Maglev incremental implementation order

1. Runtime package catalog/status: known package IDs, current ABI, installed version, executable/payload presence, bundled-vs-helper active selection.
2. Release resolver: select official repository release and exact ABI asset; require GitHub asset SHA-256, expected package name, expected signer certificate and size limit.
3. Download/stage APK in app-private cache with HTTPS host allowlist, redirect validation, cancellation and digest verification.
4. Explicit Android package-install approval; after user returns, re-read PackageManager state and verify version/signer/native libraries. Never silent-install or bypass Android install permission.
5. Extract helper payload to versioned private staging directory; self-test executable/runtime environment; atomic active version switch and rollback to last-known-good.
6. RuntimeManager/ProcessExecutor: one environment builder, cancellable process tree, JSONL metadata, format/playlist/subtitle/options/progress. Use the current youtubedl-android path only as a compatibility fallback while tests compare behavior.
7. Connect YTDLnis-style download screen to typed extraction DTOs and existing EngineHost; preserve one Transfer ID/state/queue.
8. CI: package catalog unit tests, release metadata fixture tests, ABI/signer/digest negative tests, runtime self-test on emulator, actual public test URL download and output validator. APK upload blocked until all mandatory tests pass.

### Current state

The existing Maglev page app/settings/ytdlp-runtime.tsx only updates yt-dlp stable/nightly/master via youtubedl-android 0.18.1. It does not yet install/update helper packages and those packages are not yet the active extractor runtime. This is an explicit gap, not a completed feature.
