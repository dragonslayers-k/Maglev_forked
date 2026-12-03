# Media3 Activity prototype 철회 기록 — 2026-11-30

상태: 철회 / 제품 구현으로 채택하지 않음

2026-11-29에 추가했던 MaglevMediaPlayerActivity + openNativePlayer + 브라우저 메뉴 액션은 Android Activity가 ExoPlayer를 직접 소유하는 prototype이었다. MediaSessionService, MediaController, 지속 재생 service lifecycle이 빠져 있었고, MaglevMockEngine의 새 API 구현도 누락되어 CI #901 TypeScript typecheck를 실패시켰다.

- #901 run: https://github.com/dragonslayers-k/Maglev_forked/actions/runs/46233505338
- 정확한 원인: MaglevMockEngine이 MaglevEngineApi.openNativePlayer를 구현하지 않아 TypeScript TS2420/TS2741 오류. Kotlin/Android APK job은 typecheck 실패 때문에 skip됨.
- 이 prototype은 background playback/PiP 완성 구조가 아니므로 코드에서 제거했다. #893 사용자 실기기 실패는 여전히 FAIL이다.
- 올바른 후속 구조는 MediaSessionService가 ExoPlayer를 소유하고, Activity는 MediaController로 연결된 PlayerView를 표시하며, PiP는 같은 controller/player surface를 유지하는 방식이다.
- Background playback과 PiP는 별도 acceptance gate로 운영한다.
- 상세 채택/보류와 증분 구현 순서는 docs/MAGLEV_INCREMENTAL_REINFORCEMENT_PLAN_FROM_UMD_2026-11-30.md를 참조한다.

#702 baseline 보호, PR #10 Draft 유지, 릴리즈 승격 금지.