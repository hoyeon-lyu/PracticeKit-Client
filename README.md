# PracticeKit Client

> **이 클라이언트는 Claude(Anthropic의 AI)가 만들었습니다.**
> hoyeon-lyu의 요청으로 Claude가 소스 수정, 아이콘(픽셀아트), 내장 모드(PracticeKit), 리소스팩 재구성, 빌드 설정까지 작성했습니다.
>
> **Made by Claude (Anthropic)** for hoyeon-lyu.

PracticeKit Client는 [Prism Launcher](https://github.com/PrismLauncher/PrismLauncher)를 바탕으로 만든 개인용 마인크래프트 런처입니다.
Prism Launcher의 모든 기능(모든 릴리스·스냅샷·만우절 버전 실행, Fabric/Forge/NeoForge/Quilt, 버전별 Java 자동 설치)을 그대로 쓰고, 아래 기본값을 더했습니다.

## Prism Launcher와 다른 점

| 항목 | 내용 |
|---|---|
| 이름·아이콘 | PracticeKit Client, Claude가 LibreSprite로 그린 32×32 픽셀아트 아이콘 |
| 데이터 폴더 | `~/Library/Application Support/PracticeKitClient` (Prism과 따로 저장) |
| 첫 실행 | 내장된 `PracticeKit-26.2.mrpack`·`PracticeKit-26.3.mrpack`으로 26.2·26.3 Fabric 인스턴스를 자동 생성 (이전 버전 사용자는 26.3 인스턴스가 없을 때 한 번만 추가) |
| 내장 모드 갱신 | PracticeKit이 들어 있는 인스턴스는 실행할 때, 앱에 든 PracticeKit·Screen Recorder jar가 더 새 버전이면 그것으로 바꿔 주고 Screen Recorder가 없으면 넣어 줌 (26.2·26.3). 직접 넣은 더 새 버전 jar는 그대로 둠 |
| 리소스팩 | 모든 인스턴스(1.6 이상)에 `VT_26.2.zip`, `NoHUD_by_1qmik_fixed.zip`을 넣고, options.txt가 없으면 NoHUD > VT_26.2 순서로 켬 |
| JVM 기본 인수 | Java 8~25 모두에서 동작하는 클라이언트용 G1 인수 (힙을 미리 잡아 두지 않고, 안 쓰는 메모리는 30초마다 시스템에 돌려줌). 기본 최대 메모리: RAM 8 GB 이하 2.5 GB, 16 GB 이하 3 GB, 그 이상 4 GB. 예전 설정 마법사가 저장해 둔 4096 MiB는 한 번만 이 기본값으로 바꿈 (그 뒤에 직접 정한 값은 그대로) |
| 자동 업데이트 | 꺼짐 (Prism 업데이트로 덮어쓰이지 않도록) |
| Microsoft 로그인 | 기본 Client ID 내장 (Mojang 승인 완료) |

## 26.2 / 26.3 모드팩 구성

- 사용자의 기존 26.2 모드 14개 (Sodium, Sodium Extra, Lithium, Entity Culling, Fabric API, Carpet, Flashback, WorldEdit, Mod Menu, Cloth Config, Gamma Utils, WI Zoom, BetterCommandBlockUI, Placeholder API)
- 최적화: FerriteCore, ImmediatelyFast, ModernFix, Dynamic FPS, Krypton, BadOptimizations
- CIT Resewn (Hypixel 아이템 텍스처)
- **PracticeKit 2.8** (Claude 제작): 모든 명령어를 한 메뉴로(`/pk`, 오른쪽 Shift; 실제 스킨 머리, 스킨 추가·검색·정렬, 봇 이름·타겟, 새 대결장 마법사), F7 조준선 토글, 싱글플레이 PvP 연습 봇 `/practicebot` (레벨 0~1000·티어 이름, 키트별 영상 59편 + 디스코드 PvP 커뮤니티 클립 44편에서 잰 키트별 조작·기술, 플레이어 움직임을 보고 맞춰 가는 발놀림, Unstable SMP 주인공 `as <캐릭터>`(캐릭터별 레벨), 최대 100마리, MCPVP 기준 키트 25종(2026-11 MCPVP 키트 편집기에서 칸 그대로)과 MCPVP 모양 `/kit` 메뉴·배치 편집, 불붙은 크리퍼·2초 TNT, 석궁·디버프 포션·겉날개 비행까지 쓰는 봇, 메이스·스피어, 하이픽셀 모양 황금 머리, 사람다운 조준·반응, 위험에서 벗어난 뒤 회복, 플레이어와 같은 배고픔·내구도(경험치병 수선), 물·용암 진주 탈출, 틈 점프·사다리·기둥 쌓기 길찾기, 물·돌풍구·진주 낙법, 진주로 산·협곡 추격, 공허 회피, 갇히면 블록을 부숴 탈출, 키트별 실전 기술·정박기·학습·유튜버 스킨, /kit·/ping), **대결장 `/battlefield`**(대결마다 새 차원, 봇 또는 다른 플레이어와 1:1, 바닐라 생성기로 만든 자연 세계 맵 25종(최대 2048×2048, 시드 지정, 바다 없음, 네더 요새 포함, 안전한 출발점, 맵 이탈 방지)과 지은 맵 3종, PvP 서버식 원형 맵 3종, 봇 1~10마리(봇마다 레벨·캐릭터·스킨·타겟), 카운트다운 설정, N판 K선승, 저장한 키트로 참가, 끝나면 원래 상태로), 봇 속성은 `/data`로 변경
- **Screen Recorder 1.2** (Claude 제작, [screenrecorder-mod](screenrecorder-mod/README.md)): F9 화면·소리 녹화, F10 최근 장면 저장(최대 10분), Esc 메뉴의 녹화 설정 화면(실시간 미리보기, HUD·메뉴 녹화 여부, 녹화 시간·키 입력·CPS·FPS 등 화면 표시), 오디오 트랙 최대 4개, AI 잡음 제거(RNNoise), FFmpeg 자동 재시작·끊긴 녹화 복구
- 26.3 모드팩: 위와 같은 모드의 26.3 버전. 26.3 버전이 없는 ModernFix와 Modrinth에 없는 WI Zoom은 빠졌습니다.

## 빌드

`main` 브랜치에 push하면 GitHub Actions(`.github/workflows/practicekit-macos.yml`)가 macOS(arm64) 앱을 빌드해 `PracticeKitClient-macOS` 아티팩트로 올립니다. 서명은 ad-hoc이라 처음 열 때 우클릭 → 열기가 필요합니다.

## 라이선스

Prism Launcher와 같은 GPL-3.0입니다. 원본 저작권 표시는 [LICENSE](LICENSE), [COPYING.md](COPYING.md), [README.PrismLauncher.md](README.PrismLauncher.md)에 그대로 있습니다.
