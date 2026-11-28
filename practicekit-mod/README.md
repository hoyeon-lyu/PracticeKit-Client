# PracticeKit (Fabric mod, Minecraft 26.2)

> **이 모드는 Claude(Anthropic의 AI)가 만들었습니다.** — Made by Claude (Anthropic) for hoyeon-lyu.

PracticeKit Client에 내장되는 모드입니다.

## 기능

- **조준선 토글**: F7 (조작 설정 → PracticeKit에서 변경 가능). 상태는 `config/practicekit-client.properties`에 저장됩니다.
- **PvP 연습 봇** (싱글플레이 전용, 마네킹 엔티티 기반)
  - `/practicebot spawn [개수 1-16] [레벨 1-10 | beginner·easy·normal·hard·expert·max] [키트]`
  - `/practicebot kits` 키트 목록, `/practicebot list` 상태(전투·파밍·추적), `/practicebot clear`
  - 키트: none, iron, diamond, netherite, sword(온소), axe, uhc, diamond_pot, netherite_pot, mace, spear_mace, crystal, tnt_cart
  - 레벨 1~10이 사거리·명중률·회전 속도·반응 시간·조준 흔들림·공격 타이밍·스프린트/스트레이프/W탭/점프 크리/방패/진주·회복 기준·도구 사용 속도를 한꺼번에 정합니다.
  - 멀리 떨어지면(FollowRange 밖) 봇이 철·레드스톤을 캐고 제련해 나침반 → **플레이어 추적 나침반**을 만들어 그 방향으로 길을 찾아(필요하면 굴을 파며) 쫓아옵니다. 재료를 FarmTimeout 안에 못 찾으면 즉석에서 만듭니다.
  - 봇 속성은 마네킹의 `PracticeBot` NBT에 있어 `/data`로 바꿀 수 있습니다.
    예: `/data merge entity @n[type=mannequin] {PracticeBot:{Level:8,FollowRange:16.0f,CanMine:0b}}`
  - 속성: Level, Kit, Enabled, Reach, HitChance, TurnSpeed, ReactionTicks, AimError, SwingTiming, Sprint, Strafe, WTap, JumpCrits, UseShield, UsePearls, EatBelow, ActionDelay, Utility, FollowRange, TargetCreative, CanMine, FarmTimeout, Inventory
- **플레이어 추적 나침반** 아이템: 나침반 + 레드스톤 2개로 제작. 가장 가까운 다른 플레이어(없으면 연습 봇)를 가리킵니다.

## 빌드

JDK 25에서 `./gradlew build` → `build/libs/practicekit-1.1.0.jar`
