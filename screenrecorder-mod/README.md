# Screen Recorder (Fabric mod, Minecraft 26.2 / 26.3)

> **이 모드는 Claude(Anthropic의 AI)가 만들었습니다.** — Made by Claude (Anthropic) for hoyeon-lyu.

OBS처럼 화면에 보이는 그대로 녹화하는 클라이언트 모드입니다. 리플레이 모드·Flashback과 달리 월드를 다시 그리지 않고 실제 화면과 소리를 영상으로 남깁니다. PracticeKit Client의 26.2·26.3 모드팩에 들어 있습니다.

## 기능

- **녹화** F9: 시작·정지. 창 제목에 `● REC m:ss`가 뜹니다.
- **최근 장면 저장** F10: 지난 30초(설정으로 5~60초)를 바로 파일로 남깁니다. 창 제목에 `◉ REPLAY`.
- **게임 소리**: 별도 프로그램 없이 녹음됩니다. 스피커로도 그대로 나옵니다.
- **마이크**: 켜면 함께 녹음합니다. `/rec mictest`로 확인, `/rec mics`로 장치 목록.
- **자동 최적 설정**: 컴퓨터를 보고 인코더(맥 VideoToolbox, NVENC·QSV·AMF, x264)와 해상도(1080/720)·fps(60/30)·비트레이트를 고릅니다. FFmpeg가 없으면 내장 MJPEG(AVI)로 녹화합니다.
- 파일은 게임 폴더의 `recordings/`에 저장됩니다. `/rec folder`로 열 수 있습니다.

## 명령어

`/rec start|stop|status|mute|folder|save [5–60]|replay on|off|auto|mictest|mics|reset|set <항목> <값>`

설정은 `config/screenrecorder.json`에 있습니다. 0이나 `auto`로 둔 값은 자동으로 정해집니다.

## 빌드

- 26.2: `./gradlew build` → `build/libs/screenrecorder-<v>.jar`
- 26.3: `bash build263.sh` → `build263/build/libs/screenrecorder-<v>+26.3.jar` (`versions/26.3/`의 파일로 바꿔 빌드)

라이선스: MIT
