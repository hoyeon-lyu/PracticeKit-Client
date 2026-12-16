# AI upscaling of Live2D HUD character parts (pip install onnxruntime opencv-python-headless numpy).
# AI 2x upscale of Live2D part PNGs (realesr-animevideov3, 4x then area-down to 2x). RGB and alpha are upscaled by the
# model separately; transparent pixels get their colour from the nearest opaque ones first so edges don't fringe.
import sys, os, time, numpy as np, onnxruntime as ort, cv2
# model: realesr-animevideov3 (Real-ESRGAN, BSD-3-Clause), fixed 256x256 ONNX export from
# https://huggingface.co/Tomoali/realesr-animevideov3-onnx (animevideov3_nchw_256x256_fp32.onnx,
# sha256 139f166bd2b955c7d4cd31ca2616eb97dacc4365c1c315d880735ce72a0663d9)
import os
MODEL = os.environ.get('SR_MODEL', os.path.join(os.path.dirname(__file__), 'animevideov3_nchw_256x256_fp32.onnx'))
sess = ort.InferenceSession(MODEL, providers=['CPUExecutionProvider'])
T, O = 256, 16  # tile, overlap
def sr4(img):  # HxWx3 float [0,1] -> 4H x 4W x 3
    h, w, _ = img.shape
    ph, pw = max(h, T), max(w, T)
    pad = cv2.copyMakeBorder(img, 0, ph - h, 0, pw - w, cv2.BORDER_REPLICATE)
    out = np.zeros((ph * 4, pw * 4, 3), np.float32); wsum = np.zeros((ph * 4, pw * 4, 1), np.float32)
    step = T - 2 * O
    ys = list(range(0, max(1, ph - T) + 1, step)); xs = list(range(0, max(1, pw - T) + 1, step))
    if ys[-1] != ph - T: ys.append(ph - T)
    if xs[-1] != pw - T: xs.append(pw - T)
    ramp = np.ones(T * 4, np.float32); r = np.linspace(0.05, 1, O * 4); ramp[:O * 4] = r; ramp[-O * 4:] = r[::-1]
    win = (ramp[:, None] * ramp[None, :])[..., None]
    for y in ys:
        for x in xs:
            tile = pad[y:y + T, x:x + T].transpose(2, 0, 1)[None]
            res = sess.run(None, {'input': np.ascontiguousarray(tile, np.float32)})[0][0].transpose(1, 2, 0)
            out[y * 4:(y + T) * 4, x * 4:(x + T) * 4] += res * win; wsum[y * 4:(y + T) * 4, x * 4:(x + T) * 4] += win
    return np.clip(out / wsum, 0, 1)[:h * 4, :w * 4]
def bleed(rgb, a):
    m = (a > 0.02).astype(np.uint8)
    if m.all() or not m.any(): return rgb
    inv = (1 - m)
    _, lab = cv2.distanceTransformWithLabels(inv, cv2.DIST_L2, 5, labelType=cv2.DIST_LABEL_PIXEL)
    ys, xs = np.nonzero(m == 1)  # label ids of zero pixels in inv == opaque pixels
    idx = np.zeros(lab.max() + 1, np.int64)
    lab_op = lab[ys, xs]; idx[lab_op] = ys * rgb.shape[1] + xs
    flat = rgb.reshape(-1, 3)
    return flat[idx[lab]].reshape(rgb.shape)
def up2(src, dst):
    im = cv2.imread(src, cv2.IMREAD_UNCHANGED)
    if im.ndim == 2: im = cv2.cvtColor(im, cv2.COLOR_GRAY2BGRA)
    if im.shape[2] == 3: im = cv2.cvtColor(im, cv2.COLOR_BGR2BGRA)
    h, w = im.shape[:2]
    rgb = im[..., 2::-1].astype(np.float32) / 255; a = im[..., 3].astype(np.float32) / 255
    rgb = bleed(rgb, a)
    rgb4 = sr4(rgb); a4 = sr4(np.repeat(a[..., None], 3, 2)).mean(2)
    rgb2 = cv2.resize(rgb4, (w * 2, h * 2), interpolation=cv2.INTER_AREA)
    a2 = cv2.resize(a4, (w * 2, h * 2), interpolation=cv2.INTER_AREA)
    out = np.dstack([rgb2[..., ::-1], a2[..., None]]) * 255
    cv2.imwrite(dst, np.clip(out + 0.5, 0, 255).astype(np.uint8), [cv2.IMWRITE_PNG_COMPRESSION, 6])
if __name__ == '__main__':
    # upscale_parts.py <character-pack folder> : writes parts@2x/ next to parts/ (identical images are done once)
    import hashlib, shutil
    pack = sys.argv[1]; src_dir = os.path.join(pack, 'parts'); out_dir = os.path.join(pack, 'parts@2x')
    os.makedirs(out_dir, exist_ok=True); done = {}
    for f in sorted(os.listdir(src_dir)):
        if not f.endswith('.png'): continue
        src, dst = os.path.join(src_dir, f), os.path.join(out_dir, f)
        h = hashlib.sha1(open(src, 'rb').read()).hexdigest()
        if h in done: shutil.copy(done[h], dst)
        elif not os.path.exists(dst):
            t = time.time(); up2(src, dst); print(f, round(time.time() - t, 1), 's', flush=True)
        done[h] = dst
