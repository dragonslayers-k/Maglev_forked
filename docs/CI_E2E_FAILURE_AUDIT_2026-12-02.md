# CI / Emulator E2E failure audit — 2026-12-02

## Baseline and scope
- Repository: dragonslayers-k/Maglev_forked
- Working branch: recovery/youtube-selection-reconcile-ci
- Protected baseline: #702 (45e685603a3a23507b61cb49398a78380d5db7a5). Do not merge or release until the full gate passes.
- Latest completed full emulator run audited: CI #1040, run ID 46751111869, commit 9f087d0ee1c16b9a72b99d8f31ad74d09d417acf.
- Run: https://github.com/dragonslayers-k/Maglev_forked/actions/runs/46751111869
- Evidence artifact: emulator-evidence, artifact ID 15543354869, SHA-256 c3fd5e2811a39509f84e5e040f0c582095879ebc30d353e5afe3f4948e80e588.

## Verified #1040 result
- Contract tests, JS/typecheck/unit/assistant tests, Rust tests and both Android native ABI builds: PASS.
- Release APK assembly, signing/versionCode validation and x86_64 emulator installation/package verification: PASS.
- Blocking Maestro suite: FAIL, 12/18 passed and 6/18 failed. APK publication was blocked correctly.
- browser-clear: expected obsolete clear label. Hierarchy/source show actual accessibility label "감지된 파일 목록 비우기"; added stable testID found-clear-list.
- browser-blocking: Browser settings is a lower row in the current-page sheet and was outside the visible hierarchy when tapped. Added stable row testID and scroll-to-visible step; global switch now has its own testID.
- search-filters: visible sort control shows the selected sort label (e.g. "가장 많이 공유"), not "정렬: ...". Added stable search-sort testID.
- transfers-filters: tapping "완료 · 시딩" matched status text inside a torrent card and opened detail. Added testID transfer-filter-done to the actual filter chip.
- search-watch: transient success notice was not a durable hierarchy element. Flow now checks the saved entry under Settings > Watches. Delete confirmation is the app's custom Dialog, not native android:id/button1.
- settings-screens: current Settings row is "목록 업데이트"; its page is list-data settings, not app version. Updated expected row and page title.

## Earlier failure history
- #1033: 10/18 passed; artifact 15504956365 was inspected.
- #1034 and #1040: APK assembly/sign/version and emulator installation succeeded, but blocking E2E failed.
- #1037: preflight rejected a detail back selector; restored Go back|뒤로.
- #1038: contract rejected a changed selector spelling; corrected before #1040.
- #1040 confirms earlier text-only selector edits did not fully resolve the suite. The six flows above were re-inspected from the new evidence ZIP.

## Follow-up changes
- Added stable testIDs for found-files clear, Search watch/sort, Transfers Done filter, Browser settings entry, and global ad-block switch.
- Updated failed flows to use stable controls or persistent state, not ambiguous card text or transient toast.
- Added static contract assertions for those testIDs.
- CI concurrency group v13 lets the latest corrected suite run independently of stale v12 runs.
- Release publication remains blocked until all 18/18 flows pass.

## Acceptance gate
Run full CI on the latest branch head. Inspect any new failure from its own report and hierarchy. Final acceptance requires 18/18 Maestro flows, signed APK artifact, SHA-256, package/version/versionCode and ABI validation. Baseline #702, main and release remain unchanged.


## Run #1055 evidence and corrections
- CI #1055 run ID 46760183761, commit 4fa0a28c84f87025c19abe7c9df7a69f542a0e4f: JS, contract, Rust, both native ABI builds, APK build/signing/version checks and emulator installation passed; blocking E2E failed. Evidence artifact 15549692427 (emulator-evidence).
- Actual E2E failure list: browser-clear expected the obsolete empty-state copy; browser-blocking could not find the current-page sheet's Browser settings entry by testID; search-filters expected a prefixed sort label but UI exposes the selected sort value; transfers-filters expected a Done chip/testID but the current filter UI exposes Seeding; settings-screens expected a removed Assistant row.
- Corrected the flows to assert the actual empty-state copy, navigate to Browser settings through the Settings tab, check the visible sort label, filter Seeding via its actual chip label, and test current Subtitles and YouTube extractor settings instead of the removed Assistant row.
- Updated the static flow contract to reflect the new selectors. These are evidence-based test updates; no product baseline or release was changed.
- Next acceptance run must verify these fixes from its own E2E report. No user-facing APK is publishable until all flows pass.


## Localization / screen-contract audit after #1060
- User feedback accepted: all Korean/English labels and screen navigation must be reviewed before another long emulator run; one-selector-at-a-time CI iteration is not acceptable.
- #1060 result: 15/18 passed; failures were browser-blocking (tried to find Settings inside the current-page sheet, which has no such row), transfers-filters (actual sheet title is localized "정렬 기준" / "Sort by"), and settings-screens (actual search-provider setting label is "성인 사이트를 ‘사용 안 함’ 목록에 표시"; old shorter text was not present).
- Evidence sources: artifact 15555846446, maestro-report.xml and captured screen hierarchies. Confirmed browser sheet items include Close/닫기 and per-site allow/block but no Settings. Confirmed sort hierarchy title and exact search-source label.
- Corrections committed: 2c59ca2b browser-blocking closes the actual sheet and leaves global ad-block preference verification to settings-screens; 804ba6cb uses bilingual sort sheet title; 3c5c692f uses the actual bilingual search-source label.
- Contract updated to lock these exact bilingual strings and prevent regression. This is a targeted verified localization audit for the three #1060 failures, not a claim that every product string across the entire app has been exhaustively translated. Before acceptance, review all 18 flow files' bilingual selectors and run the fast static contract first; run full emulator only after the contract is clean.
- No baseline #702, main, or release changes. Next CI must be judged from the latest branch head and its own E2E artifact.


## Latest CI follow-up: #1061 and #1062 (2026-12-02)
- #1061 run ID 46779526001, commit 3c5c692f: JS checks failed at the static Maestro flow contract; native Rust and both Android ABI builds passed. APK build was skipped because the JS gate failed.
- #1062 run ID 46779584147, commit d1aeddc0: same static contract failure, confirmed from job log. Exact failure: `.maestro/browser-blocking.yaml: browser global ad-block setting must be checked through the settings page`.
- Root cause: the browser-blocking flow was correctly changed after #1060 to close the current-page sheet and defer global ad-block verification to `settings-screens.yaml`, but the contract still required the old global-setting selector to exist in `browser-blocking.yaml`. The contract contradicted the corrected flow and prevented APK/E2E stages from running.
- Corrective action: remove that stale contract assertion. Global ad-block verification remains explicitly covered in `settings-screens.yaml` (Browser page, bilingual `광고 차단|Ad blocking` assertion).
- Next run is a single new CI after the contract and this audit update are committed atomically. Do not merge/release; preserve baseline #702.

- CI trigger note: the atomic Git-data ref update did not create an Actions run; pushed the audit record through the repository contents API so the corrected branch head receives a normal PR synchronize event. The run must target the new head, not #1062.


## #1063 / #1064 emulator evidence (2026-12-02)
- #1063 run 46780467755, commit 547eb7743e6a740175279f02406b3f60f9f84e98: all static/JS/Rust checks, both native ABIs, APK assembly/signing/version checks and emulator install passed; Maestro **17/18**. Only `.maestro/settings-screens.yaml` failed at Watches page assertion.
- #1064 run 46780503794, commit b2b40373fe58fd5b69559aa2b4d71e1db078124b: same single E2E failure, **17/18**. Both evidence artifacts were downloaded and inspected: 15558307953 and 15561292765.
- Exact hierarchy in both runs shows actual Korean description: `Maglev+가 백그라운드에서 새 영상이나 파일을 확인하고 발견하면 알려 드립니다.`; expected text `Maglev+가 새 항목을 확인...` and invented English `Maglev checks for new copies` do not exist in the UI. This was a test selector defect, not an APK/build regression.
- Corrected the assertion to the distinctive actual Korean substring `백그라운드에서 새 영상이나 파일을 확인하고 발견하면 알려 드립니다` (avoids regex special-character issue in literal `Maglev+`). Added the same exact selector to the static flow contract. All other 17 flows passed in both runs.
- Acceptance remains 18/18; no merge/release and no baseline #702 change.

- Validation trigger: final branch contents include the corrected Watches selector, static contract and evidence audit above; this commit exists only to dispatch one fresh CI run on the combined tree.


## #1066 emulator evidence and next correction (2026-12-02)
- CI #1066 run 46791589547, commit 8e6538d9a71868c80950570a3ae56b966541bff2: JS/contract, Rust, both native ABI builds, release APK assembly/signing/version checks and emulator installation passed; blocking Maestro E2E failed **16/18**. Evidence artifact 15564599773 (emulator-evidence), downloaded and inspected.
- Failed flow 1: `.maestro/settings-screens.yaml` Watches assertion. Actual hierarchy text is `Maglev+가 백그라운드에서 새 영상이나 파일을 확인하고 발견하면 알려 드립니다.`; assertion matched only the middle substring, but Maestro's text regex requires the full accessible text. Change to a full-string regex with wildcard prefix and escaped final period; static contract updated to require that selector.
- Failed flow 2: `.maestro/transfers-link-download.yaml` could not reach the ready-to-download phase. Actual app UI says `이 링크를 사용할 수 없습니다` and `The site refused this link...`; no Start button exists. The previous Blender fixture is unreliable from CI. Replace it with a small direct MP4 fixture at `https://loremfile.dev/mp4/sample.mp4` (public sample-file host) and re-run the full suite; do not treat this as a product pass until the probe/download flow succeeds.
- Corrected both test inputs in one atomic branch commit. This is a test-fixture and selector correction only; no app product code, baseline #702, main, or release changes.
- Acceptance still requires 18/18 and a signed ARM64 APK artifact validated from the passing run.

- CI dispatch note for correction commit c0d8e424ed379ac3253ac18d7dc152e89e4bf901: the Git-data branch ref update did not create a PR synchronize run. Updated this audit file via Contents API to trigger a run against the corrected combined branch head; verify the run SHA is the resulting commit before evaluating.


## #1067 / #1068 validation-contract failure and correction (2026-12-02)
- #1067 run 46805151470 and #1068 run 46805178971 both failed before APK/E2E. JS check step `Validate Maestro flow package IDs and suite timeout` rejected the Watches selector. Rust tests, contract tests and both Android ABI native builds passed.
- Root cause: the Maestro YAML double-quoted string stores the regex period as a backslash-escaped sequence (two backslashes in YAML source); the JS contract compared a one-backslash string. The contract therefore rejected the correct YAML selector. This is a static test-of-test defect, not a product APK failure.
- Corrected the contract literal to match the YAML-escaped representation in commit 0699e82b7ab4dbbfc94127b682ad8543607915a1. Trigger one fresh run from the combined branch head; require the static contract to pass before proceeding to APK/E2E.
- No product code, protected baseline #702, main, or release changed. Acceptance remains 18/18 Maestro plus signed APK validation.

## #1070 emulator evidence and chained cleanup defect (2026-12-02)
- CI #1070 run 46814326986, head commit c5964dc272f2d92ad9911888a99a721e5a29bd8a: JS/static contract, contract tests, Rust tests, both native ABI builds, release APK build, signing, versionCode checks and emulator install all passed. Blocking Maestro suite failed **16/18**; user-facing ARM64 APK upload was correctly skipped. Evidence artifact 15576108956 (emulator-evidence), downloaded and inspected.
- Failed flow 1: `.maestro/transfers-link-download.yaml` still asserted the old `sintel_trailer-480p.mp4` name although the CI-safe fixture was changed to `https://loremfile.dev/mp4/sample.mp4`. Hierarchy showed the actual completed DownloadCard named `sample.mp4`; the test stopped before cleanup.
- Failed flow 2: `.maestro/transfers-remove.yaml` saw the leftover `sample.mp4` card from flow 1, so the empty-list assertion failed. The existing `clear-leftovers.yaml` only cleaned torrent cards carrying `transfer-card` testID and did not clean direct-link DownloadCard items.
- Corrections committed on the recovery branch: align all link-download filename/pause/resume/cleanup selectors with `sample.mp4`; extend clear-leftovers to remove direct-download file cards (common media/archive/document extensions) as well as torrent cards. This addresses both the immediate stale selector and the inter-flow cleanup gap.
- Next CI must verify that link-download reaches its cleanup and that transfers-remove starts from a clean list. Inspect the new artifact if either flow fails again; do not relax assertions or publish APK unless all 18/18 pass.
- No product baseline #702, main, or release changes. Branch-only E2E/test maintenance; final acceptance still requires 18/18 and signed ARM64 APK/package/version/versionCode/ABI validation.

## #1071 success and #1073 single-flow regression (2026-12-02)
- #1071 run 46826730046, branch commit d79dc7a7684b9c37a267f35e63ae2d36a3122dd6: overall CI SUCCESS, including APK build/sign/version checks and blocking emulator E2E 18/18. Evidence artifact 15580727283; signed APK set artifact 15580636280. This validates the sample.mp4 filename fix; both transfers-link-download and transfers-remove passed.
- #1073 run 46826781222, audit-triggered head 2031f61985facd39796a236fd32d6d6576fe19f1: all static/JS/Rust/contract/ABI/build/sign/version steps passed, but E2E 17/18. Only transfers-detail failed; all 17 other flows, including the link download and removal cleanup flows, passed.
- #1073 evidence artifact 15581214666 inspected. Failure was at the old test's assertVisible of the bilingual File priority label after tapping file-row text. Actual hierarchy remained on the detail page and showed the file list; the priority sheet never appeared. Source confirms a row tap should set prioTarget, but the text-selector tap did not reliably activate the row action in this emulator. This is an E2E interaction-selector issue; no product crash/build failure was evidenced.
- Revised .maestro/transfers-detail.yaml to exercise the accessible priority workflow deterministically: long-press a file row to enter selection mode, tap the explicit Download these first accessibility action, then assert the resulting First priority chip. This tests the user-visible priority change rather than relying on a nested text tap to open a modal.
- The previous full pass #1071 is not the latest branch head and cannot be called final release acceptance until the corrected combined head passes. #1071's signed APK set is verified as an artifact but must not be promoted from an older branch head.
- No product baseline #702, main, or release changes. Current branch remains recovery-only; next run must pass 18/18 and produce signed ARM64 APK with package/version/versionCode/ABI checks.


## #1074 / #1075 repeated transfers-detail selector failure (2026-12-02)
- #1074 run 46837409971 (head f156230b1a7abf93d8c4574b922dc33fa58593ed) and #1075 run 46837448965 (latest head 99dfe163bf911ef6678289786812f4bd28c3aadd) both completed FAILURE. Build, signing, version, native ABI and 17/18 E2E checks passed; only transfers-detail failed. #1075 evidence artifact 15588156824.
- Exact failure: Maestro could not find text `Download these first`. Source inspection of app/torrent/[id].tsx confirms the selection toolbar button's visible title is `First`; the longer phrase is only its accessibilityLabel. Maestro's text matcher did not resolve that accessibility label as visible text. This was a test selector defect, not evidence of a broken priority implementation.
- components/detail/FileListRow.tsx exposes each file's accessibility label with the priority suffix `download first` after applyPriority succeeds. Updated .maestro/transfers-detail.yaml to tap the visible `First` button and wait for the file row label ending in `download first`. Removed the obsolete modal/back assumption; header Go back returns to Transfers.
- Next run must confirm the row priority state in its own emulator hierarchy. If it fails, inspect that run's screenshot/hierarchy and engine response before changing selectors again.
- No product code, protected baseline #702, main or release changed. #1071 remains historical; latest-head acceptance requires full CI success, 18/18 E2E and signed ARM64 APK artifact.

- CI dispatch: the combined flow+audit commit was installed with a Git-data ref update; to ensure a PR synchronize event, this audit was touched through the Contents API. Evaluate only the new run whose head includes the visible First selector and the row-state assertion.


## #1077 hierarchy-driven correction (2026-12-02)
- CI #1077 run 46849814917, head d97953a05bafc83c8cecbc688449dab7761ffbe5: 17/18 Maestro; build/sign/version/native checks passed, APK upload skipped. Evidence artifact 15594155748 inspected.
- Failure screenshot and hierarchy show selection mode active and one file selected. Actual visible Korean priority action is **우선**; its accessibility label is **먼저 다운로드**. The test searched visible English title **First**, absent in this Korean emulator. Previous claim that First was the visible control was incorrect.
- Corrected selector to bilingual accessible action `먼저 다운로드|Download these first`; retained the post-action row priority assertion. This is a test-selector correction; app behavior was not changed.
- Verify latest full CI from its own report: 18/18 and signed ARM64 APK artifact required. Baseline #702, main and release remain unchanged.

- CI trigger record: localized selector and #1077 evidence audit are committed together on recovery branch; Contents API update dispatched fresh PR validation.


## #1078 full pass and APK artifact verification (2026-12-02)
- Run #1078: https://github.com/dragonslayers-k/Maglev_forked/actions/runs/46864874147; head fa5e234a98a4bc3c660bfb078eb09a399e2cab6c. Overall conclusion SUCCESS. Seven jobs succeeded; the conditional "Reuse pull request APKs" job was skipped. JS/typecheck/unit/assistant eval, Rust tests, contract tests, ABI planning, x86_64 and arm64-v8a native builds, and Build APK all succeeded.
- Downloaded and inspected emulator-evidence artifact 15596809346: maestro-report.xml reports 18 tests, 0 failures. All flows succeeded, including transfers-detail and priority selection. This confirms the #1077 localized accessible selector correction.
- Downloaded APK artifact 15598011956 (ZIP SHA-256 verified against GitHub artifact digest 4db602c6dd4882564f0944537bac2e617525100eb7bff908500627116a511c72). Contains app-arm64-v8a-release.apk, 63,719,935 bytes; APK SHA-256 8f8b42328bdd5a7288d2cf445c277e0ba4b6ff9005deded376b3ed80b824ae81. Native library paths are arm64-v8a only, as expected for this split APK.
- Build APK job verified APK signature via apksigner and versionCode: package com.maglev.plus; app version 0.33; ARM64 versionCode 334 (expected 334). IMPORTANT: logs explicitly state no release keystore secret was available; this APK is signed with the Android debug certificate (V2 signer cert SHA-256 fac61745dc0903786fb9ede62a962b399f7348f0bb6f899b8332667591033b9c). It is installable as a CI/test build, but it is NOT a production/release-signed final APK and cannot be treated as an official update over an APK signed with a different key.
- Recovery branch/PR #10 only. PR remains open and draft; protected baseline #702, main and releases were not merged or modified. Final release acceptance is blocked solely on providing/configuring the intended release signing keystore/password and producing a release-key-signed artifact, followed by verifying that artifact. Do not call this debug-signed CI candidate the official final release.


## #1079 CI green but no product improvement — user feedback and final gap reset (2026-12-02)
- #1079 run 46872085010, head bef604e77408477659179bb7dee9473a451a2383: overall SUCCESS, all static/native/ABI/APK jobs succeeded, blocking emulator E2E 18/18. Evidence artifact 15601603461 and APK artifact 15602222230 downloaded. The head commit after #1078 changed audit documentation only; it did not change product feature code. Thus #1078 and #1079 cannot be described as feature improvements relative to each other.
- User installed #1078 and #1079 and reports no visible improvements: YTDLnis feature integration absent, browser PiP/background playback still unavailable, Korean subtitle source workflow not integrated, and other requested features not implemented. Product acceptance is FAIL despite CI success. This is a valid functional gap report; stop presenting CI green as completion.
- Source audit confirms `app/settings/ytdlp-runtime.tsx` states helper packages are diagnostic-only; `YtdlpRuntimePackageCatalog.kt` only queries PackageManager and reports `activeExtractor=youtubedl-android`, `helperPackagesUsed=false`. `YoutubeDownload.kt` initializes bundled youtubedl-android 0.18.1. No helper package installer/updater/activation/rollback or YTDLnis RuntimeManager/process integration exists yet.
- Current `app/youtube-download.tsx` is a basic format chooser, not YTDLnis parity (playlist selection, package/runtime control, full subtitle/metadata/chapter/post-process/work controls are not integrated). Current subtitle provider settings are generic external subtitle sources; they do not prove YouTube manual/auto Korean caption retrieval and mux/export works.
- PiP/background acceptance remains FAIL. Previous native Activity prototype was withdrawn; correct next architecture is MediaSessionService-owned player + MediaController Activity and native PiP callbacks. Existing browser request/compact UI is not evidence of playback persistence.
- Browser media detection is partial; MSE/Blob source capture, download-while-playing, and HLS live recording state machine/finalization/output validation remain incomplete.
- User states GitHub Actions signing secrets are already registered. However #1079 Build APK log says `No release keystore secret; APKs stay debug-signed`; apksigner reports debug certificate SHA-256 `fac61745dc0903786fb9ede62a962b399f7348f0bb6f899b8332667591033b9c`. Treat as workflow secret-context/scope mismatch to investigate, not as a request to re-enter secret values. Do not expose secrets or ask user to paste them.
- Created `docs/FINAL_GAP_AND_NEXT_IMPLEMENTATION_PLAN_KO_2026-12-02.md` with P0–P5 implementation backlog, required order and independent Implemented/CI/Emulator/Galaxy gates. Next task: verify signing secret context, then P0 stable helper package resolver + Android install consent + signer/digest/ABI verification + safe activation/rollback; then runtime process and YouTube audio/video output tests.
- Protected baseline #702, main and releases unchanged; PR #10 remains draft. No promotion/merge/release.
