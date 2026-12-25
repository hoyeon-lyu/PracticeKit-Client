#!/usr/bin/env python3
"""go.py of study 23 that also films the lower part of the screen (hud/<id>.mkv, 242x58, 10 pictures a second, all fights in a row).
Videos that have rows already are fetched again and only filmed, in the stretches measured before. state2.tsv holds how that went.
usage: go.py <seconds> [videos a kit] [seconds of fight]   in the work folder; run it again and again, it goes on where it stopped.
Downloads whole videos (360p, picture only) with a few workers, measures each with ./meas, keeps only the numbers (rows/<id>.gz) and deletes the video at once.
queue.tsv: kit, id, seconds, ... best first. state2.tsv: kit, id, ok|why not. Stops everything when YouTube asks for a sign-in; it never works around that."""
import collections, glob, gzip, json, os, random, shutil, subprocess, sys, threading, time
LIMIT, WANT, FIGHT = float(sys.argv[1]), int(sys.argv[2]) if len(sys.argv) > 2 else 100, sys.argv[3] if len(sys.argv) > 3 else '64'
T0 = time.time(); left = lambda: LIMIT - (time.time() - T0); 
NDL, NCPU, READY = 11, os.cpu_count() or 4, 24
for d in ('dl', 'rows', 'tmp', 'hud'): os.makedirs(d, exist_ok=True)
for f in glob.glob('tmp/*'): shutil.rmtree(f) if os.path.isdir(f) else os.remove(f)
state = [l.rstrip('\n').split('\t') for l in open('state2.tsv')] if os.path.exists('state2.tsv') else []
cnt = collections.Counter(s[1] for s in state if '403' in s[2]); done = {s[1] for s in state if '403' not in s[2] or cnt[s[1]] > 2} | {l.split('\t')[1] for l in open('state.tsv') if not l.rstrip().endswith('\tok') and '403' not in l}; ok = collections.Counter(s[0] for s in state if s[2] == 'ok'); Q = collections.OrderedDict()
for l in open('queue.tsv'):
    k, i = l.split('\t')[:2]
    if i not in done: Q.setdefault(k, collections.deque()).append(i)
allq = {i for q in Q.values() for i in q}; ok = collections.Counter(s[0] for s in state if s[2] == 'ok' and os.path.exists(f'hud/{s[1]}.mkv'))
for f in glob.glob('dl/*'):   # left over from another list
    if os.path.basename(f)[:-4] not in allq: os.remove(f)
lock = threading.Lock(); busy = collections.Counter(); ready = collections.deque(); stop = []; ndl = nms = 0
have = {os.path.basename(f)[:-4]: f for f in glob.glob('dl/*.mp4')}
for k, q in Q.items():
    for i in [i for i in q if i in have]: q.remove(i); ready.append((k, i)); busy[k] += 1
def note(k, i, r):
    with lock:
        with open('state2.tsv', 'a') as f: f.write(f'{k}\t{i}\t{r}\n')
        busy[k] -= 1; ok[k] += r == 'ok'
def nxt():
    with lock:
        c = [k for k in Q if Q[k] and ok[k] + busy[k] < WANT]
        if not c or stop or left() < 14 or len(ready) >= READY: return None if c and not stop and left() >= 14 else False
        k = min(c, key=lambda k: ok[k] + busy[k]); busy[k] += 1; return k, Q[k].popleft()
FORMATS = ['bv*[height<=360][height>=240][vcodec^=avc1][protocol=https]', 'bv*[height<=360][height>=240][protocol=https][vcodec!^=avc1]', 'bv*[height<=360][height>=240][protocol^=m3u8]', 'bv*[height<=480]/b[height<=480]/worst']
class Quiet:
    def debug(self, m): pass
    warning = error = info = debug
class Late(Exception): pass
def loader():
    """One downloader. A file that is refused (403) is asked for in the next of the usual formats."""
    global ndl
    import yt_dlp
    t0 = [0]
    def hook(d):
        if left() < 1.5 or time.time() - t0[0] > 90: raise Late()
    Y = [yt_dlp.YoutubeDL({'quiet': True, 'no_warnings': True, 'logger': Quiet(), 'noprogress': True, 'nopart': True, 'noplaylist': True, 'socket_timeout': 12, 'retries': 1, 'js_runtimes': {'node': {}}, 'format': f, 'outtmpl': 'tmp/%(id)s/v.%(ext)s', 'progress_hooks': [hook]}) for f in FORMATS]
    while True:
        j = nxt()
        if j is False: return
        if j is None: time.sleep(.2); continue
        k, i = j; t = f'tmp/{i}'; err = ''; t0[0] = time.time(); late = False
        for y in Y:
            shutil.rmtree(t, ignore_errors=True)
            try: y.download(['https://www.youtube.com/watch?v=' + i]); err = ''
            except Exception as x:
                err = str(x) or type(x).__name__
                if 'Late' in repr(x) or isinstance(getattr(x, 'exc_info', [None, None])[1], Late): late = True; break
                if 'not a bot' in err or 'Too Many' in err or '429' in err: stop.append(err[:300]); break
                if '403' in err or 'format is not available' in err: continue
            break
        v = glob.glob(t + '/v.*')
        if v and not err:
            os.replace(v[0], f'dl/{i}.mp4'); ndl += 1
            with lock: ready.append((k, i))
        elif stop or (late and left() < 3):
            with lock: busy[k] -= 1
        else: note(k, i, 'download: ' + ('too slow' if late else err.strip().split('\n')[-1][-110:].replace('\t', ' ')))
        shutil.rmtree(t, ignore_errors=True)
def worker():
    global nms
    while left() > 6:
        with lock: j = ready.popleft() if ready else None
        if not j:
            if not any(x.is_alive() for x in LD): return
            time.sleep(.1); continue
        k, i = j; f = f'dl/{i}.mp4'; o = f'tmp/{i}.bin'
        try:
            D = subprocess.run(['ffprobe', '-v', 'error', '-show_entries', 'format=duration', '-of', 'csv=p=0', f], capture_output=True, text=True).stdout.strip()
            raw = f'tmp/{i}.raw'; old = os.path.exists(f'rows/{i}.gz'); A = ['nice', '-n', '5', './meas2', 'weights.txt', f, k, i, D or '0', o, FIGHT]
            if old:
                with gzip.open(f'rows/{i}.gz') as z: h0 = json.loads(z.readline())
                A += [','.join('%.3f' % x[0] for x in h0['seg']), raw, '0']
                subprocess.run(A, timeout=max(3, left() - 2), check=True); h = json.loads(open(o, 'rb').readline())
            else:
                subprocess.run(A, timeout=max(3, left() - 2), check=True); b = open(o, 'rb').read(); h0 = h = json.loads(b[:b.index(b'\n')])
                if not h.get('bad'):
                    subprocess.run(A[:-2] + [o + '2', FIGHT, ','.join('%.3f' % x[0] for x in h0['seg']), raw, '0'], timeout=max(3, left() - 2), check=True); h = json.loads(open(o + '2', 'rb').readline())
            if not h.get('bad'):
                if any(abs(x[1] * 3 - y[1]) > 24 for x, y in zip(h['seg'], h0['seg'])): h['bad'] = 'other length'
                else: subprocess.run(['ffmpeg', '-nostdin', '-v', 'error', '-y', '-f', 'rawvideo', '-pix_fmt', 'rgb24', '-s', '242x58', '-r', '10', '-i', raw, '-c:v', 'libx264', '-threads', '1', '-preset', 'veryfast', '-qp', '17', '-pix_fmt', 'yuv444p', f'tmp/{i}.mkv'], check=True, timeout=max(3, left() - 1)); os.replace(f'tmp/{i}.mkv', f'hud/{i}.mkv'); open(f'hud/{i}.json', 'w').write(json.dumps(h))
        except subprocess.TimeoutExpired: continue   # the video stays, the next run measures it
        except Exception as x: old = True; h = {'bad': 'error ' + str(x)[:60]}; b = b''
        if not h.get('bad') and not old:
            with gzip.open(f'rows/{i}.gz.t', 'wb', 6) as w: w.write(b)
            os.replace(f'rows/{i}.gz.t', f'rows/{i}.gz')
        for x in (f, o, o + '2', f'tmp/{i}.raw'):
            if os.path.exists(x): os.remove(x)
        nms += 1; note(k, i, h.get('bad') or 'ok')
LD = [threading.Thread(target=loader, daemon=True) for _ in range(NDL)]; WK = [threading.Thread(target=worker, daemon=True) for _ in range(NCPU)]
for t in LD + WK: t.start()
for t in WK: t.join(max(.1, left() + 1))
for f in glob.glob('tmp/*'): shutil.rmtree(f, ignore_errors=True)
S = [l.rstrip('\n').split('\t') for l in open('state2.tsv')] if os.path.exists('state2.tsv') else []; bad = collections.Counter(s[2].split(':')[0] for s in S if s[2] != 'ok')
print(f'{time.time() - T0:.0f}s down {ndl} measured {nms} | ok {sum(ok.values())} |', ' '.join(f'{k}:{ok[k]}' + ('' if Q.get(k) else '(empty)') for k in Q), '| not used', dict(bad), '| waiting', len(glob.glob('dl/*.mp4')), 'STOP ' + stop[0] if stop else ''); sys.stdout.flush(); os._exit(0)
