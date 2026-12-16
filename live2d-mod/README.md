# Live2D HUD

마인크래프트 화면 왼쪽 아래에 Live2D 스타일 캐릭터를 띄우는 Fabric 클라이언트 모드입니다.
캐릭터는 숨쉬기·고개 흔들림·머리카락/끈 흔들림·눈 깜빡임을 하고, 마이크로 말하거나 채팅을 칠 때 입을 움직입니다.

- **`/live2d`** 설정 화면 (OBS처럼 캐릭터를 끌어 옮기고 모서리를 끌어 크기 변경, 크기 제한 없음), 조작 설정에서 키도 지정 가능
- **F6** 보이기/숨기기, **F8** 다음 캐릭터
- `/live2d status` · `list` · `show <이름>` · `next` · `size <%>` · `mic on|off` · `mic sensitivity <0.25~4>` · `reload` · `folder`
- **키보드·마우스**: 캐릭터 앞 책상에 캐릭터 쪽을 향한 키보드와 마우스. 키를 누르면 손가락 끝이 그 키로 가서 누르고 키가 빛남, 마우스는 계속 쥐고 시점 회전에 따라 패드 위에서 움직임. 마우스 위치는 주로 쓰는 손(조작 설정) 기준
- **웹캠 얼굴 추적**: 고개 기울기·돌림·끄덕임을 따라 함. 처음 켤 때 OpenCV(openpnp 4.9.0, 약 110MB)를 Maven Central에서 한 번 내려받음(체크섬 확인). 얼굴 검출은 YuNet(OpenCV Zoo, MIT) 모델
- **확대 화질**: 캐릭터를 원본 해상도보다 크게 그릴 때는 AI로 2배 업스케일한 파츠(`parts@2x/`, Real-ESRGAN animevideov3)를 씀. 텍스처는 한 변 8192px·전체 6400만 px 상한이 있어 아무리 키워도 안정적
- **LangCore 렌더러 (1.2.0, 기본)**: 캐릭터를 [LangCore Live2D Studio](https://github.com/Misakago/langcore-live2d-studio) 엔진으로 그림
  (메쉬 변형·물리·표정·MediaPipe 얼굴 추적). 모드가 Chrome/Edge를 창 없이(headless) 띄워 `127.0.0.1`의 임의 토큰 주소로 페이지를 열고,
  렌더된 프레임(RGBA)을 받아 HUD에 그림. 브라우저나 페이지가 없거나 멈추면(3번 재시작 후) 자동으로 내장 렌더러로 돌아감.
  게임이 꺼지면 페이지가 15초 안에 스스로 닫혀 브라우저도 종료됨
  - **책상 그림**: 캐릭터 팩에 `desk/`(GPT로 그린 '책상에 앉아 마우스·키보드를 잡은' 그림을 레이어로 자른 것)가 있으면 그것을 씀 —
    몸·머리·머리카락은 LangCore 리그가 움직이고, 팔·손·책상·키보드·마우스·의자는 그림. 손은 누른 키 쪽으로 기울고 마우스와 함께 움직임.
    왼손잡이(주로 쓰는 손 왼쪽)면 좌우 반전. 만드는 법: `tools/live2d/desk/seg.py`
  - **포즈**: 서기 · 책상(앉아서 팔을 살짝 굽혀 키보드·마우스, 누른 키가 빛나고 손이 그 키로 감, 마우스는 시점 회전에 따라 움직임) ·
    손 흔들기 · 만세 · 생각 · 허리에 손. 팔은 실행 중에 팔꿈치에서 둘로 잘라(둥근 관절) 각도를 줌
  - **표정**: 캐릭터에 들어 있는 표정 프리셋
  - **악세서리**: 리본·별 핀·고양이 귀·헤드폰·동그란 안경·하트 배지·음표 + `live2d/accessories/`의 내 PNG
    (`head_*.png` 머리 위, `body_*.png` 가슴, `float_*.png` 머리 옆), 최대 6개
  - **웹캠**: LangCore의 MediaPipe 얼굴 추적을 먼저 쓰고, 10초 안에 카메라를 못 열면 내장(OpenCV) 추적으로 머리 각도를 보냄
  - 페이지: `<게임 폴더>/live2d/studio.zip` (PracticeKit Client가 넣어 줌, `config/live2dhud/studio/`에 풀림).
    브라우저 경로는 `config/live2dhud.json`의 `browser`로 지정 가능, 프레임 `fps`(30)·`maxWidth`(1100)
- 설정 파일: `config/live2dhud.json`

## 캐릭터 넣기

`<게임 폴더>/live2d/<캐릭터 이름>/` 에 langcore-live2d-studio에서 내보낸 `character-pack`
(`rig.json`, `pack.json`, `parts/*.png`)을 넣습니다. `<캐릭터 이름>/rig.json` 처럼 바로 넣어도 됩니다.
PracticeKit Client는 번들의 `practicekit/live2d/` 캐릭터를 PracticeKit 인스턴스에 자동으로 복사합니다.

캐릭터 그림은 모드 jar에 들어 있지 않습니다. 각 캐릭터의 라이선스는 해당 `LICENSE.md`/`pack.json`을 따릅니다.
내장 렌더러는 이 모드에서 새로 작성한 것으로 데이터 형식만 읽습니다. LangCore 렌더러는 모드 jar와 별개인 페이지
(`practicekit/live2d-studio.zip`, AGPL-3.0-only)를 브라우저에서 실행하며, 그 전체 소스(수정 포함)는 zip 안의
`downloads/langcore-source.zip`과 `tools/live2d/langcore/*.patch`에 있습니다.

파츠 업스케일: `python3 tools/live2d/upscale_parts.py <character-pack 폴더>`

## 빌드

```
tools/mcver/build.sh live2d-mod 26.2     # 기준 버전
tools/mcver/build.sh live2d-mod all      # 1.21.9 ~ 26.4
```
