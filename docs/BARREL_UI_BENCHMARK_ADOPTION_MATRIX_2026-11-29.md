# Barrel 1.1.2 UI 벤치마크 채택·구현 매트릭스
- 기준 문서: docs/MASTER_INTEGRATED_REQUIREMENTS_GAP_ANALYSIS_PLAN_V3_2026-11-28.md (2026-11-29 추가수정본, 1,156 lines)
- 범위: 신규 §4.4 보강, §4.6 A–H, §15.1 추가 acceptance.
- 상태 정의: **부분**은 관련 코드/화면이 있으나 요구 전체를 충족하지 않음, **미구현**은 실제 경로 확인 전, **미확인**은 소스만으로 연결을 입증하지 못함.
- 원칙: Barrel 화면은 UI 발견 근거다. 내부 동작·라이선스·실기기 검증의 증거로 대체하지 않는다. 구현 전 기능을 동작하는 버튼으로 노출하지 않는다.

## A. Page Tools / 주소창 도구
| 요구 | 현재 Maglev 근거 | 판정 | 반영/다음 조치 |
|---|---|---|---|
| Find in page | app/browser.tsx, FindBar, MaglevBrowserView.kt | 존재 | 기존 흐름 유지, Page Tools 진입점에서 재사용 |
| Desktop mode / text size / dark page | app/browser.tsx, TabWebView.tsx, browser prefs | 부분 | 현재 사이트 제어와 저장/복구 E2E 확인 |
| History / Bookmark / new tab / incognito | HistorySuggestions, BookmarkSheet, tabs/private session | 부분 | 탭 격리·기록 경계 회귀 테스트 |
| Download / detected media / PiP | FoundTray, MediaMenu, PiP bridge | 부분 | 기존 기능만 연결, PiP는 Galaxy surface test 전 미완료 |
| Smart Connect quick toggle | Network Policy resolver 확인 안 됨 | 미구현 | OFF/AUTO/ALWAYS policy 구현 후 노출 |
| Translate / Reader / QR / TTS / Print-PDF / Offline Save | 현재 동작 경로 확인 안 됨 | 미확인/미구현 | provider/API·권한·저장 형식 검토 전 숨김 |
| eye protection / screen split / shortcut / start-page / add-to-home | 영상으로 동작 상세 미확인 | 미확인 | 플랫폼 지원·UX/권한 확인 전 숨김 |
| Hide element | CSS hide 후보만 있음; selector-rule editor 확인 안 됨 | 부분 | 사이트·selector별 cosmetic rule과 관리 목록 구현 |
| Editable Tool Grid / search / pin-unpin | 전용 모델/UI 확인 안 됨 | 미구현 | 지원 도구만 노출하는 사용자 편집 grid 신설 |

## B. Settings information architecture
| 요구 | 현재 Maglev 근거 | 판정 | 반영/다음 조치 |
|---|---|---|---|
| 검색 가능한 설정 허브 | settings search 관련 코드/테스트 존재 | 부분 | Download/Browser/Display/Network/Torrent/Backup/About owner mapping |
| 단일 설정 소유 화면 + deep link | 페이지별 연결 전수 매핑 미완료 | 부분 | 단일 owner 표와 deep-link tests 작성 |
| 백업/복원 IA | 백업 코드 존재 여부·범위 별도 검증 필요 | 미확인 | settings/data export acceptance 추가 |

## C. Ad-block filter management
| 요구 | 현재 Maglev 근거 | 판정 | 반영/다음 조치 |
|---|---|---|---|
| Hosts/domain blocking | Blocklist.kt, BlocklistStore.kt | 부분 | 기존 matcher 유지 |
| Filter lists / per-list toggles, update state, rule count | blocklist store 일부 | 부분 | 목록 metadata·원자 업데이트·실패 rollback 연결 |
| ABP URL/resource/party/domain options | 제한된 domain 규칙만 확인 | 미구현 | 단계적 ABP subset parser + unsupported counter |
| User rules import/export/validation | complete editor/parser 미확인 | 미구현 | parser validation 후 commit |
| Allowlisted sites | allowAdsHosts, site toggle | 부분 | wildcard/subdomain precedence tests |
| Hidden elements tab / selector CRUD | dedicated registry/UI 미확인 | 미구현 | cosmetic hide와 network block 분리 |
| Categories/presets | source grouping incomplete | 미구현 | 광고/추적/악성/성가심은 허가·품질 점검 후 추가 |

영상에서 보인 AdGuard/Peter Lowe/OISD/EasyPrivacy/uBlock 계열 목록명은 설치됨·최신임·규칙 수·라이선스가 확인됐다는 뜻이 아니다. 검증 전 기본 활성 목록으로 간주하지 않는다.

## D. Privacy / site permissions
| 요구 | 현재 Maglev 근거 | 판정 | 반영/다음 조치 |
|---|---|---|---|
| Third-party cookies | WebView에서 기본 거부 경로 확인 | 부분 | per-site override와 로그인 회귀 테스트 |
| GPC signal | request/header/page policy 적용 확인 안 됨 | 미구현 | 실제 Sec-GPC/request signal 구현 + interception tests |
| Site permission Ask/Allow once/Allow site/Block | WebChromeClient permission request가 거부됨 | 미구현 | host별 decision store와 Android runtime permission |
| Camera/mic/location/notification inventory | current permission centre 없음 | 부분/미확인 | site origin별 revoke/reset UI |
| Clear cookies/cache/history | 일부 clear data flows 존재 | 부분 | 현재 호스트 scope와 private-session 분리 검증 |

## E. Browser settings / userscripts
| 요구 | 현재 Maglev 근거 | 판정 | 반영/다음 조치 |
|---|---|---|---|
| Video detection toggle | detector pipeline 존재하나 end-to-end pref/native binding audit 필요 | 부분 | toggle-to-detector test |
| Desktop/text zoom/dark pages | existing prefs/native props | 부분 | per-site override |
| Auto translate | provider/OS translation E2E 확인 안 됨 | 미구현 | provider/privacy 결정 전 버튼 숨김 |
| Zoom permission | WebView zoom exists; per-site allow/deny unverified | 부분 | site override test |
| Auto close stale tabs | threshold/preference path unverified | 미확인 | opt-in policy + exempt pinned/active tabs |
| Background audio | selected WebView pause policy exists; MediaSessionService absent | 부분 | real background service, not just keep WebView alive |
| Userscript manager/sandbox | manager/runtime isolation not found | 미구현 | sandbox, site scope, permissions, import scan, versioning |

## F. Network / per-site rules
| 요구 | 현재 Maglev 근거 | 판정 | 반영/다음 조치 |
|---|---|---|---|
| Proxy + app-local WireGuard | controller and first client routing exist | 부분 | authenticated proxy coverage matrix |
| yt-dlp/NewPipe route | NetworkRouteProvider.kt, YoutubeDownload.kt, NewPipeYoutube.kt | source integrated, CI pending | #858 contract and Kotlin call-site repair, then run |
| Rust HTTP route | EngineHost proxy code exists | 부분 | GET/Range/redirect/egress runtime proof |
| Subtitle provider HTTP route | Native AppHttpRoute + MaglevEngine.fetchAppHttp now routes utils/search/http.ts text/API requests and utils/subtitles/http.ts binary requests | source integrated, CI pending | Galaxy real-egress test for text + binary providers; native active-abort handle remains open |
| Media3 route | #702 manifest/service does not prove Media3 service | 미구현 | Media3 data source + route integration |
| DNS profiles / Smart Connect / Site Rules | policy resolver not found | 미구현 | keep separate from WireGuard transport |
| UA/Referer/custom headers/connection limit per host | parts exist in browser request context, persistent site rule not shown | 부분 | host-boundary matching + tests |

## G. Torrent settings
| 요구 | 현재 Maglev 근거 | 판정 | 반영/다음 조치 |
|---|---|---|---|
| Peer/connection limit, speed caps, IP filter, proxy | existing network settings fields | 부분 | UI → Rust/engine runtime mapping audit |
| Seeding after completion / duration | settings fields exist | 부분 | actual engine behavior and restart test |
| Tracker list import from URL | no end-to-end import proof in this audit | 미확인 | safe HTTPS download, parse validation, rollback |
| Network auto mode | UI hint only; policy algorithm not proven | 미구현 | explicitly supported network modes only |
| Advanced settings | existing settings groups | 부분 | owner mapping / no duplicate controls |

## H. Evidence boundaries and release gate
- Barrel UI recording supports observed labels/layout only; it does not prove PiP, MediaSession, Smart Connect egress, userscript isolation, filter parser correctness, auto-translation quality, or torrent behavior.
- CI success is not Galaxy acceptance. Every device test needs model, Android/One UI, app SHA/version, network type, expected/actual result.
- Keep the #702 baseline immutable. PR #10 stays Draft; no merge/release promotion from this matrix.
- New acceptance set: Page Tools discover/search/pin and unsupported-tool hiding; settings search/deep links; privacy/GPC/site-permission; userscript sandbox; adblock list validation/rollback/site recovery; site-rule precedence; torrent tracker import/IP filter/seeding/route; full per-client egress coverage.
