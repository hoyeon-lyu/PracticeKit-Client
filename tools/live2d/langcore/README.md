# LangCore Live2D Studio for the Live2D HUD

`practicekit/live2d-studio.zip` is the web build of
[LangCore Live2D Studio](https://github.com/Misakago/langcore-live2d-studio) (AGPL-3.0-only) with these patches
on top of upstream `eb43378`. The zip also carries the full source of that build (`downloads/langcore-source.zip`).

What the patches add (`?mode=mc`, `src/mc/`):
- the page renders one character on a transparent canvas and streams RGBA frames to the mod's local server
  (127.0.0.1, random token), taking the control state (character, mouth, expression, pose, keys, accessories,
  webcam) from each answer; it closes itself when the game stops answering
- poses: each arm is cut at the elbow at run time (round joints, paper-doll style) and posed per frame through
  `renderer.setPartPose`; `desk` seats the character behind a desk with the keyboard hand on WASD (held keys
  light up and pull the hand) and the main hand on a mouse that slides with the view; `scene_*` parts are scenery
  the body never moves
- built-in accessories (`public/mc/accessories`, drawn by `scripts/mc-accessories.py`)

Rebuild:

```sh
git clone https://github.com/Misakago/langcore-live2d-studio && cd langcore-live2d-studio
git checkout eb43378 && git am /path/to/tools/live2d/langcore/*.patch
ELECTRON_SKIP_BINARY_DOWNLOAD=1 npm ci
npx vite build --config config/vite.config.ts
# zip: index.html manifest.webmanifest assets/ mediapipe/ (without vision_wasm_module_internal.*) mc/ downloads/
```
