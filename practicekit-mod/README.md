# PracticeKit (Fabric mod, Minecraft 26.2)

> **이 모드는 Claude(Anthropic의 AI)가 만들었습니다.** — Made by Claude (Anthropic) for hoyeon-lyu.

PracticeKit Client에 내장되는 모드입니다.

## 기능

- **조준선 토글**: F7 (조작 설정 → PracticeKit에서 변경 가능). 상태는 `config/practicekit-client.properties`에 저장됩니다.
- **PvP 연습 봇** (싱글플레이 전용, 마네킹 엔티티 기반)
  - `/practicebot spawn [개수 1-16] [easy|normal|hard|expert] [none|iron|diamond|netherite]`
  - `/practicebot list`, `/practicebot clear`
  - 봇 속성은 마네킹의 `PracticeBot` NBT에 있어 `/data`로 바꿀 수 있습니다.
    예: `/data merge entity @n[type=mannequin] {PracticeBot:{Difficulty:"hard",Reach:3.0f,UseShield:0b}}`
  - 속성: Difficulty, Enabled, GoldenApples, Reach, HitChance, TurnSpeed, ReactionTicks, Sprint, Strafe, WTap, JumpCrits, UseShield, EatBelow, FollowRange, TargetCreative

## 빌드

JDK 25에서 `./gradlew build` → `build/libs/practicekit-1.0.0.jar`
