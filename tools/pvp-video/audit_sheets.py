"""Visual audit: random sample of observations -> contact sheets (rows = events, cols = t-0.3, t, t+0.15, t+0.35 s).
usage: python3 audit_sheets.py obs.jsonl vids_dir out_dir N seed  -> sheet_XX.jpg + audit_key.jsonl (ids, auto labels hidden from sheets)"""
import sys, json, random, subprocess, os, numpy as np, cv2
obs_f, vdir, odir, N, seed = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5])
os.makedirs(odir, exist_ok=True)
obs = [json.loads(l) for l in open(obs_f)]
random.seed(seed)
pick = random.sample(obs, N)
OFF = [-0.3, 0.0, 0.15, 0.35]; W, H = 320, 180
def frame(vid, t):
    raw = subprocess.run(['ffmpeg', '-v', 'error', '-ss', f'{max(0, t):.3f}', '-i', os.path.join(vdir, vid + '.mp4'), '-frames:v', '1',
                          '-vf', f'scale={W}:{H}', '-f', 'rawvideo', '-pix_fmt', 'bgr24', '-'], capture_output=True).stdout
    return np.frombuffer(raw, np.uint8).reshape(H, W, 3).copy() if len(raw) == W * H * 3 else np.zeros((H, W, 3), np.uint8)
key = open(os.path.join(odir, 'audit_key.jsonl'), 'w')
for i, o in enumerate(pick):
    o['audit_id'] = i + 1
    key.write(json.dumps(o) + '\n')
PER = 6
for s in range(0, N, PER):
    rows = []
    for o in pick[s:s + PER]:
        fs = [frame(o['vid'], o['t'] + d) for d in OFF]
        for j, (f, d) in enumerate(zip(fs, OFF)):
            cv2.drawMarker(f, (W // 2, H // 2), (0, 255, 255), cv2.MARKER_CROSS, 10, 1)
            cv2.putText(f, (f"#{o['audit_id']} " if j == 0 else '') + f'{d:+.2f}s', (4, 16), cv2.FONT_HERSHEY_SIMPLEX, 0.5, (0, 255, 255), 1, cv2.LINE_AA)
        rows.append(np.hstack(fs))
    cv2.imwrite(os.path.join(odir, f'sheet_{s // PER + 1:02d}.jpg'), np.vstack(rows), [cv2.IMWRITE_JPEG_QUALITY, 85])
print('sheets', (N + PER - 1) // PER)
