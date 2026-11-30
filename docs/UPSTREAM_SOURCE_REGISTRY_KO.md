# 다운로더 원천 소스 등록부 및 업데이트 감시 범위 — 2026-11-30

이 문서는 Maglev에 기능을 가져오는 원천과 업데이트 감시 수준을 구분한다. 기준 SHA/Release가 확인되지 않은 원천을 임의로 고정하거나 자동 병합하지 않는다.

| 원천 | 확인된 저장소 / 기준 | 채택 영역 | 감시 및 반영 정책 |
|---|---|---|---|
| Maglev upstream | Kaos599/Maglev, main | 기존 browser, EngineHost, Rust Direct/Range, HLS/DASH, Torrent, Storage | 커밋·태그·보안·의존성 비교 후 충돌 수동 이식 |
| YTDLnis app | deniscerri/ytdlnis, main | RuntimeManager, packages, YTDLP UX, playlist, subtitles, metadata, processing, PO Token | Stable Release + main diff(개발 변경 탐지용); runtime package compatibility/ABI/license 체크 후 Stable만 이식 |
| YTDLnis packages | deniscerri/ytdlnis-packages, Releases | Python, FFmpeg, NodeJS, Deno 등 helper runtime packages | 각 package의 Stable release/asset digest/ABI/signature/version 비교; prerelease는 감시 참고만, 설치/채택 금지; active process 교체 금지 |
| yt-dlp | yt-dlp/yt-dlp, master/releases | Extractor, YouTube/site support, formats, playlist, subtitle, EJS | Stable release/changelog/compatibility 비교; nightly/master는 진단 참고만, runtime update는 Stable만 적용 |
| Unified Media Downloader | dragonslayers-k/Unified-Media-Downloader, main | Master spec, module contracts, source map, feature catalog, phase gates | 설계/계약 원천으로 상시 비교. Draft PR 코드는 CI 실패 여부와 라이선스 확인 전 통째 이식 금지 |
| Barrel | Barrel 1.1.2 APK SHA-256 ba8da1226de50d0c2b990b0407175799bc140581377258137e8a3d9a5d9afdd1 | Browser UX, Page Tools, Site Settings, Adblock, media detection, HLS/DASH/resume reference | 현재는 APK 정적 분석/실행 화면 증거만 확인. 공개 원본 저장소 URL은 검증되지 않아 코드 자동 감시·복사 금지. 새 APK/버전이 제공되면 DEX/resources/static diff |
| MPMux | UMD source map에서 명칭 확인, upstream repository URL 미확정 | HLS Live, MSE SourceBuffer capture | 정확한 source URL/commit/license를 확인한 후 감시 등록; 지금은 spec 요구사항만 추적 |
| LJ Video Downloader | UMD source map에서 기능 원천으로 확인, repository URL 미확정 | DOM/Fetch/XHR/request context media detection | exact origin/revision/license 미확정 상태. 구현 참고는 설계/기능 수준으로 제한 |
| Media3 | androidx/media, AndroidX releases | ExoPlayer, MediaSessionService, PiP | AndroidX release notes와 API compatibility 감시; MediaSession/PiP instrumentation tests |
| Android platform | developer.android.com, Android API/behavior changes | PiP, foreground media service, SAF, app package install restrictions | targetSdk/API behavior change 감시 및 OS version emulator tests |
| WireGuard | WireGuard/wireguard-android 및 현재 Maglev native/wireguard 코드 | app-local tunnel lifecycle/proxy | upstream + current fork patchset/license/security comparison; client별 route test |

## 정확한 출처 확인이 보류된 항목

- Barrel/MpMux/LJ의 공개 소스코드 저장소 또는 배포 페이지 원본은 현재 UMD 자료만으로 확정하지 않는다. APK 정적 분석 결과는 기능 구조 단서이지 소스코드 사용 허가가 아니다.
- Morphe/BitChord 관련 patch origin 및 재배포 권한은 별도 URL, revision, license를 확보한 다음 등록한다.
- 바이너리/helper APK는 HTTPS 다운로드만으로 신뢰하지 않는다. 공식 release asset, SHA-256, package name, signer certificate, ABI, version, license를 검증한다.

## 월간 및 긴급 변경 감시

- 매월 1일 09:00 KST에 각 Git 저장소 commit/tag/release와 package repo release를 비교한다.
- yt-dlp/YouTube 사이트 지원, YTDLnis runtime packages, AndroidX Media3, 보안 권고는 월간 주기와 별개로 새 stable release 및 보안 공지를 수시로 확인한다.
- 변경 감지 후 source → Maglev destination → compatibility/risk → tests → decision(Port/Defer/Reject)을 한국어로 기록한다.
- 자동 동기화/자동 병합/무검증 APK 배포는 금지한다.
- 각 검토는 commit/tag, release asset digest, dependency/license/security delta, 기존 기능 회귀, CI/device evidence를 남긴다.

## YTDLnis helper APK별 독립 감시 (2026-11-30 기준)

| 패키지 | 릴리즈 | ARM64 APK SHA-256 | x86_64 APK SHA-256 |
|---|---|---|---|
| Python | python-3.14.8 | 073430d0db34333a4a9d6b3e6801c3a00212f1a9632e05182c18165ab1ee1ca4 | 2fb33567ea2996c1e7aa83f6fa04353d7758e7731f90103e6d2bbe8695219e15 |
| FFmpeg | ffmpeg-9.0.2 | 9ddc402add0ca19c17ef562c025215bb3dd022d01f547b75bc3f6379bfd49066 | 41a1432c6cf5d2285b3c185053d70b17a5b9513fa5e9ea231b6a7019538b1d51 |
| Node.js | nodejs-26.12.1 | 57d6928e5ae7f715b6ac2ba9b15795fba1901d114c9125844bfbfb9d35b53ac6 | 59732f645404da8eab408bd1c9a9502acf450155bda125ff598cbc5ad095c596 |
| Deno | deno-2.7.7 | 835568431693dd49f210bb7e82592692fd82940696fe892f9ebcee1fe859e614 | bf5dcf7e1f4c116e0bba0ebe76aad34784f1fee6265be5386f9c40def942aae5 |
| aria2c | aria2c-3.1.0 | a28767b6588ffee767362e7d70e5cd3a212303f2ce6ac8a8e1e694ab765154e8 | a29c9298a53905147a9e3892cd6aa9a4aa6e511846c6da9e10525d168643b3bf |

릴리즈 태그가 새로 바뀌지 않아도 같은 태그의 ARM64/x86_64 APK digest가 달라지면 변경으로 판정한다. 릴리즈 목록의 최신 항목 하나만 비교하지 않고 Python/FFmpeg/Node.js/Deno/aria2c 각각의 prefix를 찾아 비교한다. 위 digest는 GitHub Releases API의 asset digest 값이다.

## youtubedl-android wrapper

Maglev가 현재 의존하는 `JunkFood02/youtubedl-android` 저장소와 배포 버전도 독립 감시 대상으로 등록한다. 이 wrapper 업데이트는 YTDLnis helper package 업데이트와 별개다.


## youtubedl-android Maven dependency check

- Current Maglev dependency: `io.github.junkfood02.youtubedl-android:library:0.18.1`.
- Maven Central metadata URL: `https://repo1.maven.org/maven2/io/github/junkfood02/youtubedl-android/library/maven-metadata.xml`.
- The source HEAD and Maven published version are monitored independently; a Git commit without a published dependency is not silently treated as an available artifact.

## Stable-only 원천 채택 규칙

- Registry의 main/master HEAD는 upstream 개발 변경을 감지하고 분석하기 위한 비교 기준일 수 있으나, 해당 HEAD를 앱 runtime으로 직접 배포하지 않는다.
- Runtime/helper APK, yt-dlp, youtubedl-android, Media3, WireGuard 등 버전 선택이 가능한 모든 원천은 Stable 정식 Release/정식 Maven artifact만 채택한다.
- Nightly/Beta/Master/Preview/snapshot은 업데이트 UI에서 선택 불가하며, stable release가 없으면 기존 검증 버전을 유지한다.
- YTDLnis helper package는 Python/FFmpeg/Node.js/Deno/aria2c 각각의 Stable tag와 ABI asset digest를 확인한다. 한 패키지의 stable update만 검증됐다고 전체 runtime bundle을 무조건 교체하지 않는다.
- Source monitor는 prerelease/branch commits를 변경 분석용으로 기록할 수 있지만, update recommendation/auto package selection must resolve to the latest compatible Stable release only.
