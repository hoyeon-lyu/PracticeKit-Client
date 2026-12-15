# PracticeKit Codex Bridge — 빠른 설치 안내

1. 이 폴더를 `~/Tools/practicekit-codex-bridge`에 압축 해제합니다.
2. 터미널에서 아래 명령을 실행합니다.

   ```bash
   cd ~/Tools/practicekit-codex-bridge
   npm install
   npm run setup
   npm run check
   command -v node
   ```

3. `npm run setup`에서 `.git` 폴더가 들어 있는 `PracticeKit-Client` 최상위 경로를 입력합니다.
4. `command -v node`의 절대 경로를 복사합니다.
5. ChatGPT Desktop → Settings → MCP servers → Add server에서 다음처럼 등록합니다.
   - 이름: `practicekit-codex`
   - 연결 방식: `STDIO`
   - Command: 앞에서 확인한 Node 절대 경로
   - Arguments: `/Users/.../Tools/practicekit-codex-bridge/server.mjs`의 실제 경로
6. 저장하고 MCP 서버를 재시작합니다.
7. ChatGPT Desktop에서 다음을 요청합니다.

   > `practicekit_bridge_info`와 `practicekit_status`를 호출해 연결을 확인해 줘. 파일 수정이나 빌드는 하지 마.

## 기본 안전 설정

- 기본은 읽기 전용입니다.
- 코드 수정은 `bridge.config.json`의 `allowWorkspaceWrite`를 사용자가 직접 `true`로 바꾼 뒤에만 허용됩니다.
- Minecraft 실행, 커밋, 푸시, 광범위한 삭제는 브리지 지침상 금지됩니다.
- Codex의 작업은 로컬 Codex 사용량에 포함되며 별도의 API 키를 요구하지 않습니다. 계정별 사용량 제한은 적용됩니다.

자세한 설명과 문제 해결은 `README.md`를 참고하세요.
