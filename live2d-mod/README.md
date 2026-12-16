# Live2D HUD

마인크래프트 화면 왼쪽 아래에 Live2D 스타일 캐릭터를 띄우는 Fabric 클라이언트 모드입니다.
캐릭터는 숨쉬기·고개 흔들림·머리카락/끈 흔들림·눈 깜빡임을 하고, 마이크로 말하거나 채팅을 칠 때 입을 움직입니다.

- **F6** 보이기/숨기기, **F8** 다음 캐릭터 (조작 설정에서 바꿀 수 있음)
- `/live2d` 상태 · `list` · `show <이름>` · `next` · `size <10~100>` (화면 높이 %) · `mic on|off` · `mic sensitivity <0.25~4>` · `reload` · `folder`
- 설정 파일: `config/live2dhud.json`

## 캐릭터 넣기

`<게임 폴더>/live2d/<캐릭터 이름>/` 에 langcore-live2d-studio에서 내보낸 `character-pack`
(`rig.json`, `pack.json`, `parts/*.png`)을 넣습니다. `<캐릭터 이름>/rig.json` 처럼 바로 넣어도 됩니다.
PracticeKit Client는 번들의 `practicekit/live2d/` 캐릭터를 PracticeKit 인스턴스에 자동으로 복사합니다.

캐릭터 그림은 모드 jar에 들어 있지 않습니다. 각 캐릭터의 라이선스는 해당 `LICENSE.md`/`pack.json`을 따릅니다.
렌더러는 이 모드에서 새로 작성한 것으로, langcore-live2d-studio 엔진(AGPL-3.0) 코드는 쓰지 않고 데이터 형식만 읽습니다.

## 빌드

```
tools/mcver/build.sh live2d-mod 26.2     # 기준 버전
tools/mcver/build.sh live2d-mod all      # 1.21.9 ~ 26.4
```
