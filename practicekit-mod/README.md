# PracticeKit (Fabric mod, Minecraft 26.2)

> **이 모드는 Claude(Anthropic의 AI)가 만들었습니다.** — Made by Claude (Anthropic) for hoyeon-lyu.

PracticeKit Client에 내장되는 모드입니다.

## 기능

- **조준선 토글**: F7 (조작 설정 → PracticeKit에서 변경 가능). 상태는 `config/practicekit-client.properties`에 저장됩니다.
- **PvP 연습 봇** (싱글플레이 전용, 마네킹 엔티티 기반)
  - `/practicebot spawn [개수 1-16] [레벨 1-20 | beginner(1)·easy(5)·normal(10)·hard(14)·expert(18)·max(20)] [키트 또는 저장한 키트 이름] [스킨]`
  - `/practicebot kits` 키트 목록, `/practicebot list` 상태(전투·파밍·추적), `/practicebot clear`
  - 키트(17종): none, iron, diamond, netherite, sword(온소), axe, uhc, diamond_pot, netherite_pot, mace, spear_mace, crystal, tnt_cart, bow, classic, trident, creeper
    (classic은 하이픽셀 클래식 듀얼 방식: 철 갑옷·철 검·활+화살 5개·낚싯대). 모든 키트에 신속·힘·재생·화염 저항 투척 포션이 키트 성격에 맞게 들어가 있고, 봇이 상황에 맞게 씁니다.
  - **스킨**: 인자를 안 주면 저장된 유명 유튜버 스킨 29종 중 랜덤(오프라인에서도 보임). 플레이어 이름을 주면 인터넷이 되면 Mojang에서 그 사람의 현재 스킨을 가져오고, 오프라인이거나 없는 이름이면 저장본/랜덤으로 대체합니다. `/practicebot skins`로 목록 확인.
    저장 스킨(2026-11-28, Mojang 공식 API로 이름 확인 후 다운로드): Technoblade, Dream, GeorgeNotFound, Sapnap, TommyInnit, Tubbo, Ph1LzA, Quackity, Skeppy, BadBoyHalo, Grian, MumboJumbo, Marlowww, fruitberries, Purpled, xNestorio, Ranboo, TapL, Fundy, Punz, CaptainSparklez, Xisuma, Etho, LDShadowLady, Smallishbeans, Huahwi, Couriway, Antfrost, awesamdude
  - 레벨 1~20이 사거리·명중률·회전 속도·반응 시간·조준 흔들림·공격 타이밍·회복 기준·도구 사용 속도를 한꺼번에 정합니다.
    기술은 레벨 2~12에서 하나씩 열립니다: 2 스트레이프, 3 W탭, 4 방패, 5 점프 크리, 6 점프 리셋, 7 도끼 스왑(방패 해제),
    8 활 회피 지그재그, 9 간격 유지·S탭, 10 진주, 11 히트 셀렉트(크리 시도 응징), 12 블록 오프. 13~20은 수치만 더 정교해집니다.
    1.1.x에서 저장된 봇(1~10)은 자동으로 2배로 환산됩니다.
  - 멀리 떨어지면(FollowRange 밖) 봇이 철·레드스톤을 캐고 제련해 나침반 → **플레이어 추적 나침반**을 만들어 그 방향으로 길을 찾아(필요하면 굴을 파며) 쫓아옵니다. 재료를 FarmTimeout 안에 못 찾으면 즉석에서 만듭니다.
  - 봇 속성은 마네킹의 `PracticeBot` NBT에 있어 `/data`로 바꿀 수 있습니다.
    예: `/data merge entity @n[type=mannequin] {PracticeBot:{Level:16,FollowRange:16.0f,CanMine:0b}}`
  - 속성: Level, Kit, Enabled, Reach, HitChance, TurnSpeed, ReactionTicks, AimError, SwingTiming, Sprint, Strafe, WTap, JumpCrits, JumpReset, Spacing, HitSelect, AxeSwap, Dodge, BlockOff, UseShield, UsePearls, EatBelow, ActionDelay, Utility, FollowRange, TargetCreative, CanMine, FarmTimeout, Inventory
- **키트별 기술** (상위 레벨일수록 자주·빠르게)
  - 근접 공통: 백스탭(방패 든 상대의 등 뒤로 돌기), 카운터 스트레이프(휘두르기 직전 방향 전환), 활을 당기는 상대에게 방패 올리기, 콤보 맞을 때 블록 오프, 체력이 낮고 회복이 막히면 진주로 빠져서 포션/사과
  - mace: 윈드차지 점프 스매시, 진주 캐치(진주를 던지고 꼭대기에서 윈드차지로 터뜨려 높이 이동), 스턴 슬램(같은 틱에 도끼로 방패 해제 + 메이스), 브리치 스왑(공격 속성 유지한 채 브리치 메이스로 타격)
  - spear_mace: 위 기술 + 런지 찌르기로 거리 좁히기, 중거리 돌진 차지
  - crystal: 흑요석 설치 → 크리스탈 → 폭파, D-탭, **정박기(리스폰 앵커)**: 설치 → 발광석 충전 → (세이프 앵커: 발광석 벽) → 폭파.
    설치 자리는 바닐라 폭발 공식(거리·노출도)에 방어구·폭발 보호까지 계산한 실제 피해로 고릅니다: 구덩이 속이나 막힌 흑요석, 자기가 더 다치는 자리는 쓰지 않음. 토템을 믿고 공격을 이어가며, 사과는 흡수가 다 빠지고 체력이 낮을 때만 자리를 지키며 먹습니다.
  - bow: 8~18블록 유지, 쏘기 사이 좌우 이동, 예측 사격, 붙으면 검
  - classic: 근접 위주 + 낚싯대 + 원거리 화살
  - trident: 충성·집전 삼지창으로 근접, 멀면 충전 후 포물선 투척(충성으로 회수, 뇌우 때 번개), 급류 삼지창으로 돌진(물·비, 없으면 물 양동이를 발밑에 깔고), 부딪히면 8 피해
  - creeper: 상대 뒤쪽에 크리퍼 스폰알을 쓰고 부싯돌로 즉시 점화 → 쳐서 밀어넣고 폭발 범위 밖으로, 중거리에서는 쫓아가는 크리퍼
  - tnt_cart: 인스타 카트(활을 미리 당긴 뒤 레일+카트 설치와 동시에 화염 화살), 원거리 예측 사격
  - uhc: 낚싯대(맞히면 스프린트가 끊기고 끌려옴), 스턴 웹(방패가 풀린 순간 거미줄), 용암 깔고 빨리 회수, 물로 불 끄기·낙하 방지, 활 예측 사격
- **시야 규칙(1.4)**: 근접 타격·크리스탈 터뜨리기·정박기 조작·블록 설치·스폰알·몹 반격은 눈에서 그 지점까지 막힌 블록이 없을 때만. 광석도 공기에 드러난 것만 찾음(x-ray 없음). 도구 사용은 최대 초당 10회.
- **통계**: `/practicebot stats [reset]` — 명중률, 84.8% 이상 충전 비율, 크리·스프린트타 비율, 평균 타격 거리, 점프 리셋률, 키트별 기술 횟수.
- **/kit**: `/kit save <이름>`(지금 인벤토리 전체 저장), `/kit load <이름>`, `/kit load default <키트>`(기본 키트를 내 인벤토리로), `/kit list`, `/kit delete <이름>`.
  저장한 키트는 `/practicebot spawn 1 10 <이름>`으로 봇에게도 줄 수 있고, 봇은 아이템을 보고 싸움 방식(크리스탈·메이스·카트·팟 등)을 스스로 고릅니다. 저장 위치: 월드 폴더/practicekit/kits
- **/ping set <ms> [지터]**, `/ping off`, `/ping get`: 싱글플레이에서 서버 핑을 흉내냅니다(왕복 기준, 양방향에 반씩, 패킷 순서 유지).
- **학습(AI)**: 조준·크리·크리스탈·포션 같은 메커니즘은 코드로, 그걸로 못 정하는 '이 플레이어 상대로 어떤 자세가 통하나'는 온라인 강화학습(Q-learning)으로 정합니다.
  상태(거리·내 체력·상대 체력·상대 공격 충전·방패) × 자세(MECH·PRESS·SPACE·CIRCLE·BAIT), 0.5초마다 '준 피해 − 받은 피해'로 보상. 스타일별로 월드 폴더/practicekit/learning.txt에 저장되어 계속 쌓입니다.
  `/practicebot learning stats`, `/practicebot learning reset [스타일]`. 봇 NBT `Learn:0b`로 끌 수 있고, 낮은 레벨일수록 탐색(무작위)이 많습니다.
- **예외 상황**: 벽 속 끼임(블록을 캐고 나옴), 울타리·구덩이에 갇힘(점프·옆걸음 → 앞을 캐기 → 진주; 텔레포트·블록 통과는 하지 않음), 몹에게 맞으면 플레이어가 가깝지 않을 때 먼저 처리, 거미줄은 검으로 자르기, 용암은 화염 저항 포션 + 가장 가까운 땅으로, 물에서는 떠오르기, 높은 곳에서 떨어지면 물 양동이 착지.
- **플레이어 추적 나침반** 아이템: 나침반 + 레드스톤 2개로 제작. 가장 가까운 다른 플레이어(없으면 연습 봇)를 가리킵니다.

## 빌드

JDK 25에서 `./gradlew build` → `build/libs/practicekit-1.4.0.jar`

## 참고한 기술 자료

봇 기술은 PvP 커뮤니티의 공개 튜토리얼(YouTube 영상, 위키 PvP 튜토리얼, 커뮤니티 가이드)에서 정리된 기법을 바탕으로 했습니다:
스프린트 리셋(W/S탭), 점프 리셋, 아웃스페이싱, 히트 셀렉트, 도끼 방패 해제, 스턴 슬램, 브리치·속성 스왑, 런지, 히트 크리스탈·D-탭,
세이프 앵커, 인스타 카트, 넷팟 진주 리셋, UHC 용암·거미줄·블록 오프 등.

1.3에서 추가로 참고한 자료(영상 약 100편의 제목·설명·요약과 커뮤니티 글): 크리스탈 앵커·홀 파이팅, 1.21+ 검 PvP(노넉백 크리·크리 대응·히트 셀렉트/카운터), 방패·도끼, 메이스(진주 캐치·브리치/속성 스왑·스턴 슬램), 창 런지,
카트(인스타 카트·석궁 카트), 활(펀치·카이팅), UHC/클래식(낚싯대), SMP·넷팟 등. 영상은 직접 재생해 본 것이 아니라 검색으로 얻은 제목·설명·요약을 바탕으로 정리했습니다.

1.4에서 크리퍼·삼지창 PvP를 위해 추가로 참고한 자료: 삼지창(충성·급류·집전) 가이드와 영상 소개, 크리퍼 점화(부싯돌) 메커니즘. 두 모드 모두 랭크 키트가 아니어서 전용 튜토리얼이 적어, 일반 가이드와 26.2 게임 코드를 기준으로 구현했습니다.
