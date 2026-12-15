# tools/mcver — 한 소스로 여러 Minecraft 버전 빌드

PracticeKit, Screen Recorder, Plugin Singleplayer 세 모드를 **Minecraft 1.21.9 ~ 26.4** 각각에 맞춰 빌드합니다.
버전마다 소스를 복사해 두지 않고, git에는 소스 한 벌만 두고 빌드할 때 버전에 맞게 바꿉니다.

## 사용법

```bash
export JAVA_HOME=/path/to/jdk-25      # 모든 버전을 JDK 25로 빌드 (1.21.x는 --release 21로 컴파일)
tools/mcver/build.sh practicekit-mod 26.4      # 한 버전
tools/mcver/build.sh screenrecorder-mod all    # versions.tsv의 모든 버전
```

결과: `<모드>/build-mc/<버전>/build/libs/<모드>-<버전>+<MC>.jar` (`build-mc/`는 git에 올리지 않음).
`practicekit-mod/build263.sh`, `screenrecorder-mod/build263.sh`는 `build.sh <모드> 26.3`을 부르는 예전 이름입니다.

## 동작

1. `src/`를 `build-mc/<버전>/`에 복사하고 `preprocess.py`로 그 버전용으로 바꿉니다.
2. `gradle.properties`(MC·Fabric API·Fantasy 버전), `fabric.mod.json`(minecraft·java 요구), mixin `compatibilityLevel`을 고칩니다.
   1.21.x(legacy)는 Loom remap 플러그인 + 공식 Mojang 매핑으로 바꿉니다.
3. Gradle로 빌드한 뒤 `check_mixins.py`로 mixin 대상(메서드, 주입 지점, Shadow·Accessor, @Inject 매개변수)이
   그 버전 게임 jar에 실제로 있는지 확인합니다. mixin 대상이 없으면 컴파일은 되지만 게임이 시작할 때 꺼지므로, 빌드 단계에서 잡습니다.

## 버전 차이를 적는 방법

**블록** — 코드 모양이 다를 때:

```java
//#if MC >= 26.4
//$$ g.blit(view, ...);          // 꺼진 줄은 "//$$ "로 주석 처리
//#elif MC >= 1.21.11
g.blit(view, sampler, ...);      // git에 있는 기준 버전(PracticeKit·녹화 26.2, Plugin Singleplayer 26.3)에서 켜진 줄
//#else
//$$ g.blit(id, ...);
//#endif
```

조건: `MC <연산자> <버전>`, `&&`, `||`. `preprocess.py --check <폴더>`로 블록 짝을 검사합니다.

**이름 바꾸기 (`swaps.tsv`)** — 클래스·메서드 이름이나 패키지만 바뀐 경우. 한 줄에 `조건 TAB 옛이름 TAB 새이름`.
공용 목록은 `tools/mcver/swaps.tsv`, 모드 전용은 `<모드>/mcver-swaps.tsv`(먼저 적용). 꺼진 줄(`//$$`)은 건드리지 않습니다.
예: 1.21.11 미만에서 `Identifier` → `ResourceLocation`, 26.1 미만에서 `GuiGraphicsExtractor` → `GuiGraphics`.

## 버전 표 (`versions.tsv`)

| MC | 계열 | Java | Fabric API | Fantasy |
|---|---|---|---|---|
| 26.4 | modern | 25 | 0.169.4+26.4 | 0.8.5+26.4 |
| 26.3 | modern | 25 | 0.169.4+26.3 | 0.8.4+26.3 |
| 26.2 | modern | 25 | 0.161.2+26.2 | 0.8.3+26.2 |
| 26.1.2 / 26.1.1 / 26.1 | modern | 25 | 0.155.5 / 0.145.4 / 0.145.1 | 0.8.0(-beta.1) |
| 1.21.11 | legacy | 21 | 0.141.7+1.21.11 | 0.7.0+1.21.11 |
| 1.21.10 / 1.21.9 | legacy | 21 | 0.138.4 / 0.134.1 | 0.6.8+1.21.9 |

1.21.9 미만은 봇 몸체(마네킹, 1.21.9에 추가)가 없어 이 방식으로 옮길 수 없습니다 (다음 단계: 봇 몸체 재설계).

## 버전별로 다르게 동작하는 것

- **창(스피어)**: 1.21.11에 추가. 그 미만에서는 `practicekit-mod/.../compat/Spears.java`의 대체물이 쓰여 창 관련 분기가 실행되지 않고,
  스피어 메이스 키트는 목록에서 빠지며 `spear_mace`는 메이스 키트로 바뀝니다.
- **엔더 진주 순간이동 후 속도**: 26.3부터 진주로 이동하면 움직임이 멈춥니다(26.2까지는 유지). 봇이 흉내 내는 진주 캐치도
  같은 규칙을 따릅니다 (`Compat.PEARL_RESETS_MOMENTUM`).
