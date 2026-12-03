# YouTube / YTDLnis 재통합 코드 감사 — 2026-11-30

## 감사 범위

- Maglev: YoutubeDownload.kt, NewPipeYoutube.kt, app/youtube-download.tsx, Android module Gradle dependencies, AppUpdater.kt, app/settings/updates.tsx
- YTDLnis: RuntimeManager.kt, YTDLUpdater.kt, core/packages/PackageBase.kt, Python.kt, FFmpeg.kt, NodeJS.kt, Deno.kt, QuickJS.kt, YTDLPUtil.kt, packages UI, BGUtils PO Token generator
- YTDLnis package repository: deniscerri/ytdlnis-packages
- UMD source map: docs/SOURCE_CODE_PORTING_MAP_KO.csv; Android integration decision: docs/YTDLP_ANDROID_INTEGRATION_DECISION_KO.md

## #902 / #904 왜 동일하게 고장났는가

#904 run 46412336070은 CI 전체 성공이지만 source commit 4546103은 tracker 문서만 변경했다. APK의 앱 코드가 #902와 같았으므로 새 기능 수정은 없었다. CI green은 실행 가능 기능 증거가 아니었다.

Maglev current YouTube path:

1. prepareYtDlp()는 현재 앱에 번들된 youtubedl-android 0.18.1만 초기화한다.
2. requestFor()는 모든 조회 요청에 --no-playlist를 붙인다.
3. info()는 YouTube player client를 순차적으로 조회한다.
4. NewPipe는 yt-dlp 전체 결과가 비었을 때만 사용되고, helper 자체도 video와 audio가 모두 있어야 결과를 반환한다.
5. format dedup은 provider/client가 아니라 formatId만 사용한다.
6. 화면은 format selector의 단순화된 흐름이며 YTDLnis의 패키지 설정, playlist selection, processing, subtitle/metadata options, worker controls와 동등하지 않다.

특히 4번의 결합 때문에 yt-dlp가 video format은 반환하고 audio-only format은 반환하지 않는 경우, NewPipe가 오디오 형식을 제공할 수 있어도 fallback이 호출되지 않았다. 사용자의 오디오 다운로드 실패와 일치하는 구조적 결함 후보이며, 실제 사이트별 재현은 이번 CI + emulator test 이후 확인해야 한다.

## YTDLnis에서 이식해야 할 원천 구조

| YTDLnis 원천 | 기능 | Maglev 대상 | 금지/주의 |
|---|---|---|---|
| RuntimeManager.kt | Python + yt-dlp process, PATH/LD_LIBRARY_PATH, SSL, killable process, JS runtime 연결 | YtdlpRuntimeManager + native adapter | 두 번째 Transfer DB/queue 금지 |
| core/packages/PackageBase.kt | bundled/downloaded/helper APK, ABI별 release 목록, 설치 상태, 추출 | RuntimePackageManager | raw executable 다운로드/실행으로 Android SDK 정책 우회 금지 |
| Python.kt | CPython 패키지 | Python package provider | curl-cffi / TLS impersonation 호환성 검증 |
| FFmpeg.kt | FFmpeg binary + FFprobe | 기존 후처리/MP4 mux 경로 연결 | FFmpegKit과 실행 파일 경로를 혼동하지 않음 |
| NodeJS.kt, Deno.kt, QuickJS.kt | yt-dlp EJS JavaScript runtime | JS challenge runtime selector | DNS/CA/library path 검증 |
| YTDLUpdater.kt | 별도 yt-dlp version update | background update service | active process 교체 방지 및 rollback |
| YTDLPUtil.kt | JSONL metadata, playlist, format, subtitle, chapter, metadata | typed extraction DTO + parser | raw CLI string UI 금지 |
| BgUtilsPoTokenGeneratorService | YouTube PO Token 생성 보조 | isolated provider module | token/cookie/URL 로그 금지 |
| PackagesFragment.kt | package update/list/install UI | Settings > Downloader Runtime | signature/SHA/ABI compatibility gate |

YTDLnis helper APK는 package binary/libs를 앱이 안전하게 사용하는 방식이다. 이를 무검증 바이너리 다운로드로 축약하면 Android 10+ 실행 제약 및 공급망 보안 문제가 생긴다. helper APK signature, digest, ABI, version, origin, install status, active process handoff/rollback이 있어야 한다.

## 기존 Maglev 자산 유지

- YouTube 형식 선택 UI와 YoutubeDownload.add()가 호출하는 기존 EngineHost.addDownload()를 보존한다.
- EngineHost는 다운로드/전송 작업의 단일 상태·ID·취소·이력 소유자로 유지한다.
- yt-dlp process는 extraction worker로 사용하고, 결과 stream/파일을 같은 task coordinator에 전달한다.
- Direct/Range, HLS/DASH, Torrent, WireGuard, SAF 및 browser shell은 이번 YTDLnis runtime 도입만을 이유로 교체하지 않는다.
- NewPipe는 보조 provider로 남기고, primary yt-dlp의 누락 media kind만 보완한다. 사용자 선택한 format을 조용히 낮추지 않는다.

## 이번 좁은 수정

- YoutubeFormatFallback.kt: missingKinds, supplementMissingKinds, deduplicateByProviderAndFormat.
- YoutubeDownload.info(): yt-dlp가 한 종류라도 놓쳤으면 한 번만 NewPipe를 요청하고 missing kind만 합친다. NewPipe의 partial response를 허용한다.
- YoutubeFormatFallbackTest.kt: 4가지 단위 테스트.
- scripts/test-youtube-format-selector.js: 코드 연결 및 provider-aware aggregation 정적 계약 검사.

이 수정은 아직 Actions에서 검증되지 않았다. 실제 audio-only download가 사용자 사이트에서 성공한다는 선언도 하지 않는다.

## YTDLnis-style 기능 수용 기준

1. 동일 URL / 동일 네트워크 / 동일 ARM64 기기에서 YTDLnis와 Maglev의 metadata cold/warm latency를 기록하고 median/P95를 비교한다.
2. Video/audio format inventory, codec/container, resolution/FPS, audio bitrate, exact vs estimated size를 일관되게 노출한다.
3. Audio-only, video-only, separate A/V merge, FFmpeg availability, output extension/container 검증.
4. Playlist single item / selected items / full playlist 및 batch enqueue.
5. Manual/automatic Korean subtitles, subtitle-only export, language/format selection.
6. Thumbnail, metadata, chapter, filename/template 및 post-processing options.
7. Progress bytes/speed/ETA, cancel process tree, retry, resumable terminal states, error diagnostics.
8. Runtime package screen: bundled/installed/latest version, release history, ABI-specific package, install/uninstall/rollback, digest/signature checks.
9. yt-dlp/EJS/Python/FFmpeg/Node/Deno/curl-cffi/PO Token provider version compatibility tests.
10. 모든 다운로드 작업은 기존 EngineHost에 등록하고 output validator 이후 Storage/Library에 commit한다.

## Self-verification policy

- CI jobs may build APKs, but an artifact is not user-candidate until APK is installed and core flows run on a managed emulator.
- Emulator tests must run on the same source SHA as the ARM64 APK; report-only/skip is a failed release gate.
- Test at least app cold-start, browser media detection, download add/progress/cancel/complete. YouTube audio-only and PiP/background end-to-end tests will be added as their runtime/player modules land.
- Add a separate integration test for runtime package update; never update an active extractor process.
- If no emulator run is available or tests fail, do not send the APK to the user for manual verification.

## Follow-up: exact audio-only DASH manifest — 2026-11-30

The first fallback patch only repaired a missing audio row in a partial extractor inventory. A second failure existed after selection: format normalization accepts `url` OR `manifestUrl`, while the audio-only enqueue path required a non-empty direct `url`. A manifest-only row could appear selectable and fail at enqueue.

Current patch:
- Keep normal direct audio URLs on the existing Range engine.
- Route a manifest-only audio selection through the existing stream probe.
- Only allow DASH audio-only manifest selection, and require the requested yt-dlp format ID to match a representation whose height is null (audio adaptation only).
- Do not choose a different format, video representation, or approximate bitrate silently.
- HLS audio-only manifest remains an explicit unsupported state until output extension/container is returned from the native resolver and tested.


---

## 2026-12-03 구현 진행 기록 — helper payload 준비 경로

- 기준 브랜치: `recovery/youtube-selection-reconcile-ci`
- 구현 커밋: `71b33dde8cb163836dbb43da3cd4f11b1246b1fd`
- 계약 테스트 수정 커밋: `f2a535be76ed8fc8425ef8653ab2cec65c58d8c5`
- YTDLnis 안정판 소스 기준: `deniscerri/ytdlnis v1.9.1.1` (`2bec7ed`)

### 구현
1. 기존 helper APK inventory만 제공하던 `YtdlpRuntimePackageCatalog`에 명시적 payload 준비 경로를 추가.
2. 설치된 helper APK의 `lib<tool>.zip.so`를 앱 전용 `noBackupFilesDir/ytdlnis/downloaded_packages/<tool>`에 추출.
3. 패키지 버전/버전코드/payload 크기 marker로 불필요한 재추출을 피하고, 기존 rollback-safe extractor를 재사용.
4. Python과 FFmpeg 모두 추출되어야 필수 helper payload 준비 완료로 판정.
5. Android native API `prepareYtDlpRuntimePackages`, typed JS bridge/mock, YouTube 추출기 설정의 사용자 실행 버튼 연결.
6. helper APK 미설치/페이로드 누락/추출 실패는 패키지별 오류로 노출. helper APK 자동 설치·다운로드는 하지 않음.

### 검증 및 한계
- #1087: 최신 helper 준비 코드의 TS typecheck 통과. JS 계약 테스트는 기존 read-only UI 문자열을 고정한 assertion이 신규 버튼/설명과 충돌해 실패. 기능 코드의 타입 오류가 아니라 오래된 테스트 기대값 문제로 확인.
- #1088: 해당 계약 테스트를 신규 명시적 payload 준비 동작과 일치하도록 변경한 후 재검증 중.
- Python/FFmpeg 프로세스 실행 self-test, yt-dlp Python 모듈 공급/호출, FFmpeg 실행 검증은 아직 미구현.
- 기존 다운로드 엔진은 계속 `youtubedl-android`; `executionReady=false`, `helperPackagesUsed=false`. 추출만 된 payload를 작동하는 런타임으로 오인하거나 기존 YouTube 경로를 전환하지 않는다.
- YTDLnis 원본은 Python/FFmpeg/Node/Deno/aria2 패키지 위치·환경변수·프로세스 생명주기를 `RuntimeManager`에서 함께 관리한다. 다음 단계는 해당 환경 초기화 및 실행 smoke test를 포팅하고, Python에 yt-dlp 모듈을 공급한 뒤 metadata/format extraction을 실제 실행해 기존 EngineHost queue에 연결하는 것.


---

## 2026-12-03 구현 진행 기록 — helper 프로세스 환경 계획기

- 기준 HEAD: `5849c0316c67626ac999813300e11c9529faadff`
- 구현: `YtdlpRuntimeEnvironment.kt`
- 테스트: `YtdlpRuntimeEnvironmentTest.kt`
- 원천 참조: YTDLnis stable `v1.9.1.1`, `RuntimeManager.kt` 및 `PackageBase.kt`

### 반영 내용
1. YTDLnis의 Python/FFmpeg/Node/Deno 런타임 환경 구성을 Maglev의 독립적인 계획기로 분리.
2. Python 실행 파일, FFmpeg 실행 파일, payload의 `usr` 디렉터리와 경로를 실행 전 검증.
3. `LD_LIBRARY_PATH`, `PATH`, `PYTHONHOME`, `HOME`, `TMPDIR`, Python CA 파일, Node OpenSSL 설정을 준비.
4. Node/Deno/QuickJS가 있을 때 yt-dlp에 전달할 JS runtime 옵션을 구성.
5. 실행 커맨드 prefix와 FFmpeg 경로를 typed 결과로 반환해 향후 기존 EngineHost 경로에 연결할 수 있게 분리.
6. 기본 환경, 선택적 JS runtime/TLS 파일, 실행 불가능 helper 거부 테스트 추가.

### 안전 게이트와 미완료
- 이 변경은 프로세스 실행을 시작하지 않는다.
- helper APK 서명 인증서 pinning과 ZIP Unix symlink 보존/검증이 해결되기 전에는 외부 helper 코드를 실행하지 않는다.
- yt-dlp Python 모듈/플러그인 자산 공급, 실제 Python import/metadata/format smoke test, FFmpeg 실행 테스트는 여전히 미완료.
- 기존 `youtubedl-android` 경로와 EngineHost queue는 변경하지 않았다.
- CI는 새 Kotlin 테스트와 Android 빌드를 통해 검증해야 한다. 통과하더라도 실제 YouTube 다운로드 기능 완료로 간주하지 않는다.

### 다음 구현 순서
1. 공식 helper APK signer fingerprint를 검증 가능한 배포 근거로 고정하고, 설치 APK signer를 검사.
2. ZIP symlink/권한/ABI 검증을 보완한 뒤 위 환경 계획기를 실제 프로세스 supervisor에 연결.
3. stable yt-dlp Python entrypoint와 plugin assets를 고정 공급하고 JSONL metadata/format 결과를 typed DTO로 변환.
4. 실제 실행 smoke test를 통과한 뒤에만 YouTube metadata/format 요청을 기존 EngineHost 단일 queue에 연결.


## 2026-12-03 후속 구현 기록 — helper APK 서명 지문 인벤토리

- #1090: 전체 성공. JS/계약/Rust 검사, Android arm64-v8a 및 x86_64 빌드, APK 빌드 성공. 실행: https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47029446261
- 후속 코드: `YtdlpRuntimePackageCatalog`에서 Android PackageInfo의 현재 APK signer 인증서 SHA-256 지문을 읽어 helper 패키지별 상태 결과에 포함하도록 추가.
- 보안 상태는 명시적으로 `signerIdentityVerified=false`로 반환한다. 공식 배포처에서 확인된 신뢰 지문을 고정하지 않은 상태에서 패키지 ID/설치 여부만으로 helper 코드를 실행하지 않도록 하기 위함이다.
- 이 변경은 서명 지문을 수집하는 감사/진단 단계이며, signer pinning 또는 실행 허용 기능은 아니다.
- 다음: 공식 YTDLnis helper 배포물의 인증서 지문을 독립된 신뢰 가능한 배포 근거와 대조해 고정한다. 확인 불가능하면 실행을 차단한 채 upstream helper 대신 검증 가능한 자체 패키징 경로를 검토한다.
- ZIP Unix symlink 처리도 여전히 미완료다. 현재 Java ZipInputStream 추출 결과는 symlink 의미를 보존하지 않으므로 실제 Python/FFmpeg 실행 연결 전 반드시 별도 해결해야 한다.


## 2026-12-03 후속 구현 기록 — Unix symlink-aware helper payload extraction

- 기준 HEAD: `c4f8ef39e552582aea4c7efcb8a0bfb7bbbdf469`
- 최신 CI 확인: #1091 성공 (Contract tests, Rust tests, JS checks, Android ABI plan, arm64-v8a/x86_64 builds, APK build 모두 성공). APK 재사용 job은 조건부 skip.
- YTDLnis stable `v1.9.1.1`의 `ZipUtils.kt`와 비교해 기존 Maglev extractor가 Unix symlink metadata를 버리고 regular file로 기록하던 차이를 확인.
- Apache Commons Compress `ZipFile` 기반으로 central-directory Unix mode를 읽고 symlink를 `android.system.Os.symlink`로 복원하도록 변경.
- symlink target의 절대경로/드라이브/역방향 root escape를 차단하고, ZIP entry traversal·중복·파일/디렉터리 충돌·entry count·expanded size 제한 유지.
- 일반 파일은 ZIP Unix mode에 실행 비트가 설정된 경우에만 owner execute를 복원. 기존의 `.so/.bin/.sh` 확장자 기반 일괄 실행 권한 부여 제거.
- helper payload는 파일 단위 read permission만 보장하며, 실제 실행 파일은 YTDLnis와 동일하게 helper APK의 nativeLibraryDir에 있는 `libpython.so` / `libffmpeg.so`를 사용.
- 추가 테스트: payload 내부 상대 symlink 허용, 절대/탈출 symlink 거부.
- 이 변경은 ZIP 보존 정확도를 높이는 기반 작업이며, helper signer pinning·실제 Python import·yt-dlp metadata/format 실행·FFmpeg smoke test가 완료된 것은 아님. `executionReady=false` 및 기존 extractor 유지.


## 2026-12-03 CI 실패 원인 및 R8 수정 기록 — #1092

- 실행: https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47039891311
- 실패 job: Build APK, task `:app:minifyReleaseWithR8`.
- Rust tests, JS checks, contract tests, Android ABI plan, arm64-v8a/x86_64 native builds는 성공.
- R8 누락 클래스:
  - `com.github.luben.zstd.BufferPool`, `ZstdInputStream`, `ZstdOutputStream`
  - `org.objectweb.asm.*` (Commons Compress Pack200)
  - `javax.script.ScriptEngineFactory` (Rhino JSR-223 adapter)
- 원인: `consumer-rules.pro`에서 Commons Compress 전체 패키지를 `-keep`해 ZIP 추출과 무관한 Zstandard/Pack200 구현까지 R8 보존 대상으로 강제한 설정.
- 수정: keep 범위를 실제 사용 API인 `org.apache.commons.compress.archivers.zip.**`로 제한. Android에 없는 JSR-223 API는 Maglev에서 외부 JS runtime 프로세스를 직접 호출하므로 `javax.script.**` 참조만 경고 제외.
- `zstd-jni` 또는 ASM을 앱에 불필요하게 추가해 APK 용량과 네이티브 ABI 리스크를 키우지 않음.
- 별도 로그 경고 `libpython.zip.so`는 helper APK의 ZIP payload가 .so 이름으로 nativeLibraryDir에 배치된 파일이 ELF가 아니라 strip할 수 없다는 경고이며, #1092의 직접 실패 원인은 아님.
- 다음 실행에서는 R8 통과 여부를 먼저 확인하고, 이후 Kotlin unit tests와 emulator E2E까지 도달해야 함. 성공하더라도 helper runtime execution 완료로 간주하지 않음.

## 2026-12-03 CI 실패 원인 및 테스트 픽스 — #1093

- 실행: https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47041630877
- 기준 SHA: `07f3397bc34d1f168438e4fd159a082d38d50af0`
- JS checks, Contract tests, Rust tests, Android ABI plan, arm64-v8a/x86_64 네이티브 빌드 및 APK assemble/sign/versionCode 검증은 성공.
- 실패 job: Build APK → `:maglev-engine:testDebugUnitTest`.
- 실패 테스트:
  1. `rejectsFileDirectoryPathCollisions`: extractor의 경로 충돌 검증은 `require` 기반 `IllegalArgumentException`을 던지는데 테스트가 `IllegalStateException`만 기대해 테스트가 잘못 실패.
  2. `rejectsAbsoluteAndEscapingSymlinkTargets`: `usr/bin/python` 기준 `../../outside`는 payload root 바깥이 아니라 payload root 내부의 `outside`를 가리키는 유효 상대 경로. 테스트 fixture가 실제 탈출 경로가 아니었음.
- 수정 커밋:
  - `6573d4d9540190129784c11443f96b5532006c7a`: 충돌 테스트가 실제 검증 예외 타입을 기대하도록 수정.
  - `3982803c6a46ec591251434e15ebda5747f54119`: symlink 탈출 fixture를 `../../../outside`로 수정해 root escape를 실제 검증.
- 구현 코드 자체의 충돌/심볼릭 링크 검증을 약화하지 않고 테스트의 기대값과 fixture만 바로잡음.
- #1093은 실패 상태이며, 두 수정 커밋의 새 Actions 결과는 별도 확인 전까지 미검증. 에뮬레이터 E2E 및 사용자용 APK 업로드도 실행되지 않았음.
- 다음 단계: 수정 SHA에서 Kotlin 테스트 통과 여부를 확인하고, 통과 후에만 emulator E2E 실행 여부를 판단. 이어서 helper APK의 공식 서명 신뢰 근거를 확보하기 전까지 외부 helper 실행은 차단 상태를 유지한다.

## 2026-12-03 후속 구현 — #1093 테스트 기대값 수정 및 payload 지문 검증

### #1093 실패 교정
- #1093에서 extractor 경로 충돌 테스트가 실제 예외 타입과 맞지 않았고, symlink escape fixture가 실제 root escape가 아니었던 점을 로그에서 확인.
- `6573d4d9540190129784c11443f96b5532006c7a`: 충돌 테스트 기대 예외를 `IllegalArgumentException`으로 정정.
- `3982803c6a46ec591251434e15ebda5747f54119`: symlink target fixture를 `../../../outside`로 바꿔 실제 payload root 탈출을 검사.
- #1095는 새 커밋 도착으로 취소되었고, #1096은 #1093 테스트 수정 검증을 위해 시작되었으나 후속 변경으로 pending 상태. #1097은 payload fingerprint 변경분을 포함해 별도 실행 중이며 결과 확인 전.

### 추가 코드 개선
- `YtdlpRuntimePayloadFingerprint.kt` 추가: helper ZIP payload를 메모리에 적재하지 않고 64 KiB 스트리밍으로 SHA-256 계산.
- `YtdlpRuntimePackageCatalog.prepare()`의 기존 재추출 marker를 버전명 + versionCode + 파일 크기에서 버전명 + versionCode + 실제 SHA-256으로 강화. 파일 크기가 같아도 내용이 달라지면 재추출.
- package status/prepare 응답에 payload SHA-256과 signer fingerprint 진단값을 노출. `signerIdentityVerified=false`는 그대로 유지.
- `YtdlpRuntimePayloadFingerprintTest.kt` 추가: 같은 길이지만 내용이 다른 파일의 지문이 달라지는지, 동일 파일 지문이 안정적인지 검사.
- 이 SHA-256은 로컬 payload 동일성/변경 탐지용이며 공급자 진위 증명이 아니다. 공식 YTDLnis README에 공개된 인증서 SHA-256 `263645cb5272eb290759fe1f59149ae24df6ce171e9f6666eead981d3fc64c95`는 YTDLnis 앱 서명 지문이다. 이를 helper APK 서명 지문으로 간주하거나 helper 실행 허용에 재사용하지 않는다.
- YTDLnis stable `v1.9.1.1` 소스에서 확인한 실제 실행 구조: `R.raw.ytdlp` 스크립트 + Python executable + yt-dlp entrypoint, package별 `usr/lib` 및 nativeLibraryDir를 합친 `LD_LIBRARY_PATH`, PATH/PYTHONHOME/SSL_CERT_FILE/OPENSSL_CONF, Node/Deno/QuickJS 옵션, 취소 시 자식 프로세스까지 종료하는 supervisor, 플러그인 assets 복사.
- 다음 구현은 helper APK 자체의 서명 지문을 실제 배포 APK에서 검증해 고정하고, yt-dlp stable entrypoint/plugin assets를 고정 공급한 뒤 프로세스 supervisor를 Maglev EngineHost extraction 요청에 연결하는 순서다. 서명 검증 전에는 helper executable 실행을 계속 차단한다.

### 후속 최적화 — helper 상태 조회 비용
- `0537cb5b6759a127bf9831ae405e793c1c8ee1b3`: 설정 화면의 read-only runtime status 조회 때마다 대용량 helper ZIP을 다시 SHA-256 해싱하지 않도록 변경.
- 실제 payload 해시는 명시적 prepare 시 계산하고 버전 marker에 저장한다. status는 marker에서 형식이 맞는 SHA-256만 읽어 표시하므로 반복 상태 조회에서 수백 MB 파일을 재독하지 않는다.
- 이 최적화는 helper 실행 허용 여부를 바꾸지 않으며 `signerIdentityVerified=false` 상태도 유지한다.
- #1097 (SHA `790d9aa...`) 및 #1098 (SHA `9731a1f...`)은 더 최신 커밋이 올라오며 취소되었고, 두 run 모두 테스트 성공 증거가 아니다. #1093 테스트 수정 및 fingerprint 추가분을 포함한 최신 코드 SHA `0537cb5...`의 Actions 결과는 아직 확인되지 않았다. 따라서 이 시점의 새 Kotlin 코드도 CI 미검증으로 표시한다.

### CI 재조회 — #1094 / #1100
- #1094 [실행](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47044040748), SHA `6573d4d9540190129784c11443f96b5532006c7a`: JS checks, Rust tests, Contract tests, ABI plan, ARM64 및 x86_64 native builds는 성공. Build APK job `144040071758`는 아직 진행 중이며 Kotlin unit test / emulator / APK 업로드 단계는 아직 완료 확인되지 않았다.
- #1094는 첫 테스트 교정 커밋 SHA의 검증이다. payload SHA-256 fingerprint 신규 코드(`790d9aa...` 이후) 및 status hashing 최적화(`0537cb5...`)까지 포함한 검증으로 확대 해석하지 않는다.
- #1095, #1096, #1097, #1098은 후속 커밋으로 취소된 실행이며 성공/실패 테스트 결과가 아니다.
- #1100 [취소](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47044396142), SHA `0537cb5b6759a127bf9831ae405e793c1c8ee1b3`: 최신 fingerprint/status 코드의 검증 실행이 완료 전에 취소됨. 새 성공 결과는 아직 없다.
- 따라서 최신 helper payload fingerprint 코드의 CI 상태는 UNVERIFIED. #1094 완료 후에도 최신 SHA에서 별도 CI가 필요하다.

## 2026-12-03 CI #1102 성공 및 YTDLnis process supervisor 단계

### Actions 결과 재확인
- #1093 [FAILURE](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47041630877): Kotlin 테스트 2개 실패.
- #1094 [FAILURE](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47044040748), SHA `6573d4d...`: 경로 충돌 테스트는 통과했지만 symlink fixture가 여전히 `../../outside`였기 때문에 line 35 assertion 실패. 이 run은 다음 커밋 `3982803...`보다 앞선 SHA에서 실행된 것.
- #1095 [CANCELLED](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47044056146): symlink fixture 수정 SHA `3982803...` 검증 실행이 최신 커밋으로 대체됨.
- #1100 [CANCELLED](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47044396142): fingerprint/status 코드 검증 실행이 취소됨.
- #1101 [CANCELLED](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47044482520): 문서/상태 갱신 중 대체됨.
- #1102 [SUCCESS](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47044539926), SHA `b3719d176ba51cbffd03f78e1e7e3d7b90298b14`: 모든 JS, Rust, Contract, ABI, ARM64/x86_64 native, APK build/sign/versionCode, Kotlin unit tests, KVM, x86_64 APK install, Maestro emulator E2E, evidence upload, ARM64 APK upload 단계 통과. Artifact `apks` ID `15691678732`, 59,136,136 bytes, SHA-256 `1db0e9e653e9dae927d99895c96cbf8471eac29303802fbb59b46318d802fe61`; emulator evidence ID `15691833441`.
- #1103 [IN_PROGRESS](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47054830990), SHA `af520bec...`: new process-supervisor tests are included; JS/Contract/ABI passed; Rust tests and native builds were still running at audit time. APK job not yet visible.
- #1104 [CANCELLED](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47054873865): superseded by subsequent supervisor compatibility fix.
- #1105 pending trigger for latest source/documentation SHA; do not infer a result until it appears.

### Process supervisor implementation
- `a71d975ffb0046e163b291a9236b50be6af86fa5`: add `YtdlpProcessSupervisor` with merged stdout/stderr capture, bounded output buffer (default 1 MiB), execution timeout, cancellation predicate, process-tree cleanup using Linux `/proc` ancestry and Android process termination, and explicit cancellation/timeout failure codes.
- `af520becbdb9b58eac69eb14037d531821899aef`: add JVM tests for successful output, output cap, timeout, and caller cancellation.
- `418f6fd1fd9271e82caa8f78d29375cb602c0d5a`: use host Linux shell paths in JVM tests.
- `15d54c74b8b1bc25a4cc75817bb2d9480cc47902`: avoid API-26-only Process timed-wait/force-kill calls; preserve minSdk 24 compatibility using exitValue polling and Android process termination.
- This supervisor is not connected to the active YouTube extractor. It must remain isolated until helper signer identity is verified and Python/yt-dlp smoke tests can be run against the actual payload. It is not a throughput or feature completion claim.

### Current state
- #1102 is the first fully green emulator-backed CI after the #1093 test fixes, but validates SHA `b3719d...` only; it does not include the new process supervisor.
- Latest supervisor source SHA `15d54c7...` has not yet received a completed CI result. #1103 was launched before the final host-path and API-24 compatibility commits; #1104 was cancelled. Latest code therefore remains CI-unverified.
- Next gate: run CI on the complete latest SHA; verify process supervisor unit tests and API-24 compilation. Only after that should the supervisor be wired to a signer-verified helper process. The existing `youtubedl-android 0.18.1` remains the active extractor until the new runtime is proven.

## 2026-12-03 최신 재검증 — CI #1108 성공 및 다음 런타임 통합 게이트

### 브랜치/Actions 사실 확인
- 확인 시각: 2026-12-03 17:28 KST
- 작업 브랜치 최신 HEAD: `cdc495589484a8ca524ca590bb633b2b7db5200c`
- PR: #10, Draft 유지, base는 보호 기준선 `recovery/2026-11-28-user-baseline-702`
- #1108 [SUCCESS](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47055228225), run ID `47055228225`, 검증 SHA `cdc4955...`.
- #1108 성공 job: Contract tests, Rust/WireGuard core tests 및 vet, JS typecheck/unit/contract/assistant tests, Android ABI plan, ARM64-v8a/x86_64 native builds, APK assemble/sign/versionCode 검증, Kotlin unit tests, KVM 확인, x86_64 APK 설치, Maestro emulator E2E, evidence 업로드, ARM64 APK artifact 업로드.
- #1107 [CANCELLED](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47055202815)는 후속 커밋이 도착해 대체된 실행이다. #1107을 코드 실패로 계산하지 않는다.
- #1108은 현재 HEAD에서 CI 및 에뮬레이터 기본 회귀검사가 통과했다는 뜻이다. YouTube 실제 네트워크 추출/다운로드, YTDLnis helper 실행, PiP, MediaSession, MSE/HLS 녹화의 검증 증거는 아니다.

### #1108에 포함된 실제 코드 변경
- `YtdlpProcessSupervisor.kt`: 출력 캡처 한도, timeout, 취소 처리, 프로세스 트리 정리.
- JVM 테스트: 정상 출력/종료코드, 출력 상한, timeout, 호출자 취소.
- Android API 24 호환 대기 로직 및 reader 오류 전파 보완.
- #1108에서 위 Kotlin 테스트와 APK/에뮬레이터 경로가 통과했다.
- 기존 활성 추출기는 여전히 `youtubedl-android 0.18.1`; 새 helper supervisor는 아직 연결하지 않았다.

### 다음 개발 단계 및 차단 조건
1. 공식 YTDLnis helper APK 자체의 서명 지문과 ABI/패키지 출처를 독립적으로 확인하고 allowlist 정책을 구현한다. YTDLnis 메인 앱의 공개 서명 지문을 helper APK 지문으로 추정해서는 안 된다.
2. helper ZIP의 symlink/권한/경로 검증 결과를 바탕으로 Python/FFmpeg 실행 파일 경로를 검증한다.
3. stable `v1.9.1.1`의 yt-dlp entrypoint 및 plugin assets를 고정 공급하고, 프로세스 환경 계획기와 supervisor를 연결한다.
4. 실제 기기/에뮬레이터에서 Python import, yt-dlp version, YouTube metadata/format JSON, FFmpeg version/실제 mux smoke test를 각각 통과시킨다.
5. 그 다음에만 기존 EngineHost 단일 다운로드 queue에 metadata/format 결과와 선택 형식을 연결한다. 기존 추출기 fallback은 새 경로가 실제 성공할 때까지 유지한다.
6. YTDLnis 스타일 다운로드 UI, 자막 트랙, MediaSession/PiP, 브라우저 MSE/HLS는 각각 별도 기능 테스트를 추가한다.

### 현재 완료도 재분류
- helper payload 추출/지문: 구현됨, CI 검증됨.
- symlink-aware ZIP 추출: 구현됨, 이전 green CI에 포함됨.
- helper 프로세스 감독기/환경 계획기: 구현됨, #1108 CI 검증됨.
- helper APK signer identity: 지문 수집만 됨; 신뢰 pinning 미완료.
- Python/yt-dlp/FFmpeg 실행: 미구현 및 보안 게이트 차단.
- 실제 YouTube audio/video E2E: 미완료.
- 자막, MediaSession/PiP, MSE/Blob/HLS capture, Galaxy 실기기 acceptance: 미완료.
- #1108 APK는 CI 산출물이며 최종본/실기기 승인본이 아니다.

## 2026-12-03 upstream helper 배포 경로 재확인
- YTDLnis README가 공식 패키지 저장소로 연결하는 `deniscerri/ytdlnis-packages`를 확인했다.
- 해당 저장소 README는 helper APK가 실행 바이너리(`lib<tool>.so`)와 압축 payload(`lib<tool>.zip.so`)를 `jniLibs`에 넣는 shell app이며, 앱이 helper APK의 nativeLibraryDir에서 두 파일을 읽고 payload를 앱 내부로 풀어 실행하는 구조라고 설명한다.
- 확인된 정식 package release: Python `3.14.8` (2026-11-07), FFmpeg `9.0.2` (2026-11-23), Node.js `26.12.1` (2026-10-30). Python 저장소 HEAD의 `3.14.10` bump commit(2026-12-01)은 release 목록에서 정식 tag/asset으로 확인되지 않아 stable package로 채택하지 않는다.
- 이 정보로 공식 helper 배포 출처와 package version 후보는 확인했지만, GitHub release metadata의 SHA-256은 APK 파일 해시일 뿐 APK signing certificate fingerprint가 아니다.
- helper APK 바이너리의 signer를 직접 검증할 수 있는 근거는 아직 확보하지 못했다. YTDLnis main APK README에 게시된 signer 지문을 helper APK 지문으로 대체하지 않는다. 실제 helper APK를 받아 `apksigner verify --print-certs`로 signer를 확인하고, helper package마다 동일한 공식 signer인지 검증한 뒤 pinning 값을 확정해야 한다.
- 따라서 `signerIdentityVerified=false`, `executionReady=false`, `helperPackagesUsed=false` 유지. helper process execution 및 기존 extractor 교체는 보류한다.

## Actions #1103–#1110 및 helper artifact trust 구현 (2026-12-03)

### Actions 판정
- #1110 [SUCCESS](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47067331596), 검증 SHA `b07247e20319b5b6fb5a562725ff7277033c3bd1`.
- JS typecheck/unit/contract/assistant eval, Contract tests, Rust/WireGuard tests, ABI plan, ARM64-v8a/x86_64 native builds, APK build/signature/versionCode checks, Kotlin tests, x86_64 emulator install + Maestro E2E 모두 성공.
- artifacts: `apks` ID `15705101457` (59,139,167 bytes), `emulator-evidence` ID `15705485866` (2,345,712 bytes), `gradle-profile` ID `15704445328`.
- #1109 [SUCCESS](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47067200784), SHA `d2e82e1...`. #1110은 후속 HEAD `b07247e...`를 다시 전체 검증.
- #1103 [FAILURE](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47054830990): JS/Contract/Rust/ABI/ARM64/x86_64 native jobs는 통과했으나 Kotlin JVM 테스트 335개 중 `YtdlpProcessSupervisorTest` 4개가 호스트 shell 실행 `IOException`으로 실패. 이후 #1108/#1110에서 프로세스 테스트 harness 보정 후 통과.
- #1104–#1107은 후속 커밋에 의해 대체되어 취소된 run이며, 코드 실패로 계산하지 않는다.

### 새 코드 — 공식 helper APK artifact pinning
- Commit `d54584bfe08b391f4aedd8bd49b00230a073ce94`: helper APK를 payload 추출하기 전에 설치된 base APK 전체 SHA-256으로 검사한다.
- Python 3.14.8 arm64-v8a: `073430d0db34333a4a9d6b3e6801c3a00212f1a9632e05182c18165ab1ee1ca4`.
- Python 3.14.8 x86_64: `2fb33567ea2996c1e7aa83f6fa04353d7758e7731f90103e6d2bbe8695219e15`.
- FFmpeg 9.0.2 arm64-v8a: `9ddc402add0ca19c17ef562c025215bb3dd022d01f547b75bc3f6379bfd49066`.
- FFmpeg 9.0.2 x86_64: `41a1432c6cf5d2285b3c185053d70b17a5b9513fa5e9ea231b6a7019538b1d51`.
- APK artifact SHA pinning은 인증서 signer fingerprint와 다른 검증이다. `signerIdentityVerified`는 계속 false로 둔다. 정확히 pin된 APK 바이트와 package ID/ABI가 일치해야만 payload extraction이 가능하도록 fail-closed 처리했다.
- pin이 없는 Node.js/Deno/aria2c 및 미지원 ABI는 추출을 거부한다. 새 helper release 채택 시 SHA-256 pin과 테스트를 함께 갱신해야 한다.
- Extraction marker에 source APK SHA-256을 포함시켜 helper APK가 교체되면 이전 추출 결과를 재사용하지 않는다. status도 현재 APK pin과 marker 일치 여부를 확인한다.
- 이 구현은 helper APK의 출처·무결성 게이트이며 Python/yt-dlp 실행 기능 자체는 아직 연결하지 않았다.

### 다음 단계
1. #1111에서 artifact trust tests, Kotlin compile, APK/Emulator path를 검증한다.
2. 통과 후 공식 ARM64 helper 패키지 설치 상태에서 artifact hash/payload 준비 결과를 확인한다.
3. Python interpreter `-c` smoke test, `import yt_dlp`, yt-dlp version, metadata/format JSON, FFmpeg version 및 mux smoke test를 실제 Android runtime에서 각각 수행한다.
4. 성공 시 기존 EngineHost queue에 helper-backed extractor를 연결하고 fallback을 유지한다. 그 다음 YTDLnis UI/UX, captions, MediaSession/PiP, MSE/HLS를 단계별 구현한다.

### 현재 상태 재분류
- #1110 CI/APK/기본 에뮬레이터 회귀: PASS.
- Helper APK exact artifact pinning: 코드 반영, #1111 CI 대기.
- Actual Python/yt-dlp/FFmpeg execution: NOT DONE.
- YouTube audio/video E2E, captions, MediaSession/PiP, MSE/HLS, Galaxy acceptance: NOT DONE.
- #1110 APK는 검증 산출물이며 최종 릴리즈가 아니다.


## 2026-12-03 — Helper runtime executable smoke verification

- #1113 succeeded at `ee5e2d74a8a58c377ba4306577e3263fa1d7a9c4`; #1114 succeeded at `3ee767c43b6e0947798bc42e09d2e907fd6a93bc`. Both completed JS, contract, Rust, ARM64/x86_64 native build, and APK build jobs. #1114 artifacts: APK `15721621381`, emulator evidence `15721531345`.
- Added `YtdlpHelperRuntime`: bounded, 10-second process probes for Python `--version` and FFmpeg `-version`; verifies expected executable output and returns sanitized status codes. Added JVM tests for success and unexpected output.
- Integrated the probes into explicit helper-package preparation. Preparation now reports `pythonExecutionVerified`, `ffmpegExecutionVerified`, `runtimeSmokeTestPassed`, per-package execution status, and a stable error code.
- `executionReady` intentionally remains false and the active extractor remains `youtubedl-android`: this smoke test validates only the helper executables and linker environment. It does not validate yt-dlp import, stable script/plugin assets, metadata/format extraction, or a real download.
- Helper APK installation remains explicit; the app does not silently install third-party packages. Exact APK SHA-256 pins are still artifact pins, not signing-certificate identity verification.
- New commits: `4d6ff9159bd3da53d3c1727d9788d2d8607fce47` (runtime verifier), `76cc13cdad1b4aa60939cb422c6fe0a408374f16` (tests), `64976cbf497250b9fc93f8017ea6130a8b8bcc93` (catalog integration).
- Next gate: CI Kotlin/build/emulator validation. After green, add the pinned stable yt-dlp Python module and plugin asset packaging, run `import yt_dlp` and metadata/format smoke tests on Android, then connect the helper runtime to the existing download queue with the current extractor retained as fallback.


## CI follow-up — #1115 / #1118 and nullable PackageInfo correction (2026-12-04)

- #1115 [SUCCESS](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47133307285), source SHA `4d6ff9159bd3da53d3c1727d9788d2d8607fce47`: JS, contract, Rust/WireGuard, Android ABI plan, ARM64-v8a/x86_64 native builds, signed APK build, Kotlin tests, and x86_64 emulator/Maestro E2E all passed. This predates the catalog integration commit and does not validate the full helper-runtime preparation path.
- #1118 [FAILURE](https://github.com/dragonslayers-k/Maglev_forked/actions/runs/47133411278), source SHA `787520c2b38665ef7eead6da5ec9d1c5f48b696b`: JS, contract, Rust/WireGuard, ABI plan, and both native ABI builds passed. Android Build APK failed in `:maglev-engine:compileReleaseKotlin`; signing, version-code validation, APK upload, and emulator E2E were skipped.
- Exact compiler diagnostics: `YtdlpRuntimePackageCatalog.kt:131:71` and `:132:71` — unsafe calls to nullable `PackageInfo.applicationInfo`. Corrected in [commit 27e566a](https://github.com/dragonslayers-k/Maglev_forked/commit/27e566aae8a4dac7f84216a7054cf3ae6f94f441) by validating both nullable nativeLibraryDir values before constructing helper executable paths. Missing ApplicationInfo/native-library paths now prevent smoke-check setup rather than causing a Kotlin compile error.
- The correction is awaiting a fresh CI run. Do not infer APK or emulator success from #1115; it did not include the latest catalog integration. Runtime readiness remains false until the stable yt-dlp module/plugin assets are connected and real extraction is verified. PR #10 remains Draft; #702 and protected baseline remain unchanged.
