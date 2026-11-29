import sys, subprocess
import numpy as np
from faster_whisper import WhisperModel
m = WhisperModel('base.en', device='cpu', compute_type='int8', cpu_threads=1)
V = '/mnt/user-data/uploads/Movies/pvp-research/study20/audio/'
for vid in sys.argv[1:]:
    raw = subprocess.run(['ffmpeg', '-v', 'error', '-i', V + vid + '.m4a', '-ac', '1', '-ar', '16000', '-f', 's16le', '-'],
                         capture_output=True, check=True).stdout
    audio = np.frombuffer(raw, np.int16).astype(np.float32) / 32768.0
    segs, info = m.transcribe(audio, vad_filter=True, beam_size=1)
    t = ' '.join(s.text.strip() for s in segs)
    open(f'/home/claude/study20/txt/{vid}.txt', 'w').write(t)
    print(vid, len(t.split()), flush=True)
