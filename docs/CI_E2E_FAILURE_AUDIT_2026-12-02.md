# CI / Emulator E2E failure audit — 2026-12-02

## Baseline and scope
- Repository: `dragonslayers-k/Maglev_forked`
- Working branch: `recovery/youtube-selection-reconcile-ci`
- Protected baseline: #702 (`45e685603a3a23507b61cb49398a78380d5db7a5`); do not merge or release from this audit until the full gate passes.
- Latest audited run: CI #1033, run ID `46671664059`, commit `0222843ea45f9d9e0aebe41cac6fd0e82c4c3466`.
- Run: https://github.com/dragonslayers-k/Maglev_forked/actions/runs/46671664059

## Verified CI result
- Contract tests, JS/typecheck/unit/assistant tests, Rust tests, both Android native ABIs: PASS.
- Release APK assembly, signing verification, and versionCode checks: PASS.
- APK installed on API 34 x86_64 emulator: PASS.
- Blocking Maestro suite: FAIL, 10/18 passed and 8/18 failed. The release APK was not uploaded because the E2E gate correctly blocked it.
- Failure evidence artifact: `emulator-evidence`, artifact ID `15504956365`, SHA-256 `a561d1ff0b8320f455c290d61f0afcc71d831201dc1a02b28fa5ae2f66a9333e`.

## Root causes from the actual hierarchy/report
1. `search-watch`: UI exposes `이 검색을 관심 등록` / `관심 등록`, not the old expected label. Existing watched state is exposed as `Sintel, added`; the flow assumed a new-watch toast unconditionally. The flow now accepts both the fresh-watch message and the already-added state.
2. `transfers-filters`: status chip's visible label is `완료 · 시딩`; count is a separate accessibility label, not appended to visible text.
3. `browser-clear` and `browser-blocking`: URL field contains the full URL. Domain-only regex was treated as a full text match, so it did not match the complete address string and stopped before submitting the URL. Update selector to match the domain within the full string.
4. `search-add`: the add button successfully changed the result to `Sintel, added`; the short-lived toast assertion was brittle. The durable assertion is the transfer card after opening Transfers.
5. `search-filters`: actual count text is `55 개 결과` (space before 개), unlike the previous no-space regex.
6. `settings-screens`: About page no longer displays the old `Kaos 제작 / Built by Kaos` string. Actual page contains `Maglev+ 정보` and the open-source licence row.
7. `transfers-detail`: the priority sheet close accessibility node had full-screen bounds, so the generic center tap did not reliably dismiss it. Use Android Back to dismiss the modal, then tap the detail header’s hard-coded `Go back` control.

## Follow-up correction from hierarchy bounds inspection\n- The priority sheet close node was confirmed to report `[0,0][1080,1920]`; a label tap therefore targeted the screen center rather than the close icon. The flow now dismisses the modal with Android Back and then uses the app header control.\n- The already-watched search state is now accepted; the status filter taps only the Korean chip text, avoiding accidental matching of a torrent card status.\n\n## Changes made in this commit
- Corrected the above Maestro selectors and added state-based waits.
- Kept the E2E gate blocking APK publication.
- This is a test reliability correction based on #1033 evidence, not a declaration of E2E success.

## CI #1038 follow-up\n- The Maestro preflight rejected a selector spelling in the detail-flow fix because it no longer matched the existing explicit-back contract. Keep the modal Back dismissal, restore the accepted `Go back|뒤로` header selector, and rerun the full gate on the updated head.\n\n## Remaining acceptance gate
Run the complete CI on this commit; inspect every failed flow's report/hierarchy; repeat evidence-driven corrections until all 18/18 flows pass. Then verify final signed APK artifact, SHA-256, package/version/versionCode and ABI set. No release/merge before the full gate passes.
