import sys, subprocess, os, difflib
V = '/mnt/user-data/uploads/Movies/pvp-research/study20/vids/'
vid = sys.argv[1]
d = f'ocr/{vid}'
os.makedirs(d, exist_ok=True)
# one frame per 1.5 s, upper and lower thirds kept (captions sit there), grey + contrast for tesseract
subprocess.run(['ffmpeg', '-v', 'error', '-y', '-i', V + vid + '.mp4', '-vf', 'fps=1/2,scale=960:540,format=gray', d + '/%05d.png'], check=True)
lines = []
for f in sorted(os.listdir(d)):
    t = subprocess.run(['tesseract', f'{d}/{f}', '-', '--psm', '11', '-l', 'eng'], capture_output=True, text=True).stdout
    words = [w for w in t.split() if sum(c.isalpha() for c in w) >= 2]
    s = ' '.join(words)
    if len(words) >= 4 and (not lines or difflib.SequenceMatcher(None, s, lines[-1]).ratio() < 0.6):
        lines.append(s)
open(f'txt/{vid}.ocr.txt', 'w').write('\n'.join(lines))
print(vid, len(lines))
