# PracticeKit (Fabric mod, Minecraft 26.2)

> **이 모드는 Claude(Anthropic의 AI)가 만들었습니다.** — Made by Claude (Anthropic) for hoyeon-lyu.

PracticeKit Client에 내장되는 모드입니다.

## 기능

- **조준선 토글**: F7 (조작 설정 → PracticeKit에서 변경 가능). 상태는 `config/practicekit-client.properties`에 저장됩니다.
- **PvP 연습 봇** (싱글플레이 전용, 마네킹 엔티티 기반)
  - `/practicebot spawn [개수 1-16] [레벨 1-20 | beginner(1)·easy(5)·normal(10)·hard(14)·expert(18)·max(20)] [키트]`
  - `/practicebot kits` 키트 목록, `/practicebot list` 상태(전투·파밍·추적), `/practicebot clear`
  - 키트: none, iron, diamond, netherite, sword(온소), axe, uhc, diamond_pot, netherite_pot, mace, spear_mace, crystal, tnt_cart
  - 레벨 1~20이 사거리·명중률·회전 속도·반응 시간·조준 흔들림·공격 타이밍·회복 기준·도구 사용 속도를 한꺼번에 정합니다.
    기술은 레벨 2~12에서 하나씩 열립니다: 2 스트레이프, 3 W탭, 4 방패, 5 점프 크리, 6 점프 리셋, 7 도끼 스왑(방패 해제),
    8 활 회피 지그재그, 9 간격 유지·S탭, 10 진주, 11 히트 셀렉트(크리 시도 응징), 12 블록 오프. 13~20은 수치만 더 정교해집니다.
    1.1.x에서 저장된 봇(1~10)은 자동으로 2배로 환산됩니다.
  - 멀리 떨어지면(FollowRange 밖) 봇이 철·레드스톤을 캐고 제련해 나침반 → **플레이어 추적 나침반**을 만들어 그 방향으로 길을 찾아(필요하면 굴을 파며) 쫓아옵니다. 재료를 FarmTimeout 안에 못 찾으면 즉석에서 만듭니다.
  - 봇 속성은 마네킹의 `PracticeBot` NBT에 있어 `/data`로 바꿀 수 있습니다.
    예: `/data merge entity @n[type=mannequin] {PracticeBot:{Level:16,FollowRange:16.0f,CanMine:0b}}`
  - 속성: Level, Kit, Enabled, Reach, HitChance, TurnSpeed, ReactionTicks, AimError, SwingTiming, Sprint, Strafe, WTap, JumpCrits, JumpReset, Spacing, HitSelect, AxeSwap, Dodge, BlockOff, UseShield, UsePearls, EatBelow, ActionDelay, Utility, FollowRange, TargetCreative, CanMine, FarmTimeout, Inventory
- **키트별 기술** (상위 레벨일수록 자주·빠르게)
  - 근접 공통: 백스탭(방패 든 상대의 등 뒤로 돌기), 콤보 맞을 때 블록 오프, 체력이 낮고 회복이 막히면 진주로 빠져서 포션/사과
  - mace: 윈드차지 점프 스매시, 스턴 슬램(같은 틱에 도끼로 방패 해제 + 메이스), 브리치 스왑(공격 속성 유지한 채 브리치 메이스로 타격)
  - spear_mace: 위 기술 + 런지 찌르기로 거리 좁히기, 중거리 돌진 차지
  - crystal: 흑요석 설치 → 크리스탈 → 폭파, D-탭(같은 받침에 바로 다음 크리스탈), **정박기(리스폰 앵커)**: 설치 → 발광석 충전 → (세이프 앵커: 발광석 벽) → 폭파. 상대가 공중에 뜨면 정박기 우선
  - tnt_cart: 인스타 카트(활을 미리 당긴 뒤 레일+카트 설치와 동시에 화염 화살), 원거리 예측 사격
  - uhc: 스턴 웹(방패가 풀린 순간 거미줄), 용암 깔고 빨리 회수, 물로 불 끄기·낙하 방지, 활 예측 사격
- **플레이어 추적 나침반** 아이템: 나침반 + 레드스톤 2개로 제작. 가장 가까운 다른 플레이어(없으면 연습 봇)를 가리킵니다.

## 빌드

JDK 25에서 `./gradlew build` → `build/libs/practicekit-1.2.0.jar`

## 참고한 기술 자료

봇 기술은 PvP 커뮤니티의 공개 튜토리얼(YouTube 영상, 위키 PvP 튜토리얼, 커뮤니티 가이드)에서 정리된 기법을 바탕으로 했습니다:
스프린트 리셋(W/S탭), 점프 리셋, 아웃스페이싱, 히트 셀렉트, 도끼 방패 해제, 스턴 슬램, 브리치·속성 스왑, 런지, 히트 크리스탈·D-탭,
세이프 앵커, 인스타 카트, 넷팟 진주 리셋, UHC 용암·거미줄·블록 오프 등.
