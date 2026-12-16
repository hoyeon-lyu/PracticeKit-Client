# Live2D HUD

마인크래프트 화면 왼쪽 아래에 Live2D 스타일 캐릭터를 띄우는 Fabric 클라이언트 모드입니다.
캐릭터는 숨쉬기·고개 흔들림·머리카락/끈 흔들림·눈 깜빡임을 하고, 마이크로 말하거나 채팅을 칠 때 입을 움직입니다.

- **`/live2d`** 설정 화면 (OBS처럼 캐릭터를 끌어 옮기고 모서리를 끌어 크기 변경, 크기 제한 없음), 조작 설정에서 키도 지정 가능
- **F6** 보이기/숨기기, **F8** 다음 캐릭터
- `/live2d status` · `list` · `show <이름>` · `next` · `size <%>` · `mic on|off` · `mic sensitivity <0.25~4>` · `reload` · `folder`
- **키보드·마우스**: 캐릭터 앞 책상에 캐릭터 쪽을 향한 키보드와 마우스. 키를 누르면 손가락 끝이 그 키로 가서 누르고 키가 빛남, 마우스는 계속 쥐고 시점 회전에 따라 패드 위에서 움직임. 마우스 위치는 주로 쓰는 손(조작 설정) 기준
- **웹캠 얼굴 추적**: 고개 기울기·돌림·끄덕임을 따라 함. 처음 켤 때 OpenCV(openpnp 4.9.0, 약 110MB)를 Maven Central에서 한 번 내려받음(체크섬 확인). 얼굴 검출은 YuNet(OpenCV Zoo, MIT) 모델
- **확대 화질**: 캐릭터를 원본 해상도보다 크게 그릴 때는 AI로 2배 업스케일한 파츠(`parts@2x/`, Real-ESRGAN animevideov3)를 씀. 텍스처는 한 변 8192px·전체 6400만 px 상한이 있어 아무리 키워도 안정적
- 설정 파일: `config/live2dhud.json`

## 캐릭터 넣기

`<게임 폴더>/live2d/<캐릭터 이름>/` 에 langcore-live2d-studio에서 내보낸 `character-pack`
(`rig.json`, `pack.json`, `parts/*.png`)을 넣습니다. `<캐릭터 이름>/rig.json` 처럼 바로 넣어도 됩니다.
PracticeKit Client는 번들의 `practicekit/live2d/` 캐릭터를 PracticeKit 인스턴스에 자동으로 복사합니다.

캐릭터 그림은 모드 jar에 들어 있지 않습니다. 각 캐릭터의 라이선스는 해당 `LICENSE.md`/`pack.json`을 따릅니다.
렌더러는 이 모드에서 새로 작성한 것으로, langcore-live2d-studio 엔진(AGPL-3.0) 코드는 쓰지 않고 데이터 형식만 읽습니다.

파츠 업스케일: `python3 tools/live2d/upscale_parts.py <character-pack 폴더>`

## 빌드

```
tools/mcver/build.sh live2d-mod 26.2     # 기준 버전
tools/mcver/build.sh live2d-mod all      # 1.21.9 ~ 26.4
```
