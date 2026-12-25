"""Assembles a promo clip for one store. See README.md.
usage: python build.py play|ios|ipad TAKES_DIR WORK_DIR OUT.mp4"""
import json, subprocess, sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
HERE = Path(__file__).parent
STORE, T, W_, OUT = sys.argv[1], Path(sys.argv[2]), Path(sys.argv[3]), sys.argv[4]
C = json.loads((HERE / 'clips.json').read_text('utf8'))[STORE]
W, H, P = C['w'], C['h'], C['phone']
L = W_ / 'layers'
X = .35  # dissolve between shots
SC = P['w'] / P['of']  # taps are in pixels of the take, `of` wide
# An iPad on its side is recorded as its panel is built, upright.
TURN = 'transpose=2,' if STORE == 'ipad' else ''

def ff(*a): subprocess.run(['ffmpeg', '-v', 'error', '-y', *map(str, a)], check=True)
# Shots are blended in RGB and leave as BT.709, or the layers' colours drift.
TO709 = 'scale=out_color_matrix=bt709:out_range=tv,format=yuv420p'
ENC = ['-colorspace', 'bt709', '-color_primaries', 'bt709', '-color_trc', 'bt709', '-color_range', 'tv', '-c:v', 'libx264', '-preset', 'veryfast', '-crf', '10', '-pix_fmt', 'yuv420p', '-r', '30']

def caption(i, src, a, b, prev):
    """Caption layer i fades in at a and out at b, sliding up a little on the way in."""
    fo = f",fade=t=out:st={b - .3:.2f}:d=0.3:alpha=1" if b else ''
    return (f"[{src}:v]format=rgba,fade=t=in:st={a:.2f}:d=0.4:alpha=1{fo}[c{i}];"
            f"[{prev}][c{i}]overlay=0:'24*pow(max(0,1-(t-{a:.2f})/.5),3)':eval=frame:format=gbrp[v{i}]")

def film():
    d = 9.4
    cut = f"[0:v]trim=1:12,setpts=(PTS-STARTPTS)*{d}/11,fps=30"
    a = ['-i', T / ('lab_NIGHT_en.mp4' if STORE == 'play' else 'film-night.mp4')]
    for n in ('cap0', 'cap1') + (('filmtop',) if 'film' in C else ()):
        a += ['-loop', 1, '-t', d, '-r', 30, '-i', L / f'{n}.png']
    g = f"{cut}[v];"
    if 'film' in C:
        f = C['film']
        g = f"{cut},scale={W}:{f['h']}:flags=lanczos,setsar=1,pad={W}:{H}:0:{f['y']}:0x0C0A22[f];[f][3:v]overlay=format=gbrp[v];"
    g += caption(0, 1, .3, 4.2, 'v') + ';' + caption(1, 2, 4.4, 0, 'v0')
    ff(*a, '-filter_complex', g + f';[v1]{TO709}[out]', '-map', '[out]', '-t', d, *ENC, W_ / 's0.mp4')
    return d

def phone(name, cap, parts, taps=(), rise=False, melt=0):
    """parts: (file, from, to, seconds on screen); taps: (time in shot, x, y) in screen pixels;
    melt: seconds of dissolve between the parts, 0 for straight cuts."""
    d = sum(p[3] for p in parts) - melt * (len(parts) - 1)
    a, g = [], ''
    for i, (f, s, e, sec) in enumerate(parts):
        if f.endswith('.png'):
            a += ['-loop', 1, '-t', sec, '-r', 30, '-i', T / f]
            g += f"[{i}:v]"
        else:
            a += ['-i', T / f]
            g += f"[{i}:v]fps=60,trim={s}:{e},setpts=(PTS-STARTPTS)*{sec / (e - s):.5f},{TURN}"
        g += f"fps=30,settb=1/30,tpad=stop_mode=clone:stop_duration=1,trim=duration={sec},scale={P['w']}:{P['h']}:flags=lanczos,setsar=1,format=gbrp,setpts=PTS-STARTPTS[p{i}];"
    k = len(parts)
    if melt and k > 1:
        at, prev = 0, 'p0'
        for i in range(1, k):
            at += parts[i - 1][3] - melt
            g += f"[{prev}][p{i}]xfade=transition=fade:duration={melt}:offset={at:.3f}[{'scr' if i == k - 1 else f'm{i}'}];"
            prev = f'm{i}'
    else:
        g += ''.join(f'[p{i}]' for i in range(k)) + f'concat=n={k}:v=1:a=0[scr];'
    for n in ('bg', 'phone', 'mask', f'cap{cap}', 'dot'):
        a += ['-loop', 1, '-t', d, '-r', 30, '-i', L / f'{n}.png']
    g += f"[{k + 2}:v]format=gray[m];[scr][m]alphamerge[s];"
    y = f"{H - P['y']}*pow(max(0,1-t/.9),4)" if rise else '0'
    g += (f"[{k}:v][{k + 1}:v]overlay=0:'{y}':eval=frame:format=gbrp[q];"
          f"[q][s]overlay={P['x']}:'{P['y']}+{y}':eval=frame:format=gbrp[v];")
    g += caption(cap, k + 3, 0.05, 0, 'v')
    last = f'v{cap}'
    if taps:
        g += f";[{k + 4}:v]format=rgba,split={len(taps)}" + ''.join(f'[d{i}]' for i in range(len(taps)))
        for i, (t, x, yy) in enumerate(taps):
            g += (f";[d{i}]fade=t=in:st={t - .22:.2f}:d=0.15:alpha=1,fade=t=out:st={t + .12:.2f}:d=0.25:alpha=1[e{i}];"
                  f"[{last}][e{i}]overlay={P['x'] + x * SC - 40:.0f}:{P['y'] + yy * SC - 40:.0f}:format=gbrp[t{i}]")
            last = f't{i}'
    ff(*a, '-filter_complex', g + f';[{last}]{TO709}[out]', '-map', '[out]', '-t', d, *ENC, W_ / f'{name}.mp4')
    return d

def cards():
    d, cw, ch = 2.5, 470, 836
    g = ''
    for i, s in enumerate((6.2, 6.2)):
        g += (f"[{i}:v]trim={s}:{s + 3.5},setpts=(PTS-STARTPTS)*{d / 3.5},fps=30,scale={cw}:{ch}:flags=lanczos,format=rgba,"
              f"geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='if(gt(hypot(max(0,max(40-X,X-{cw - 41})),max(0,max(40-Y,Y-{ch - 41}))),40),0,255)'[f{i}];")
    g += (f"[2:v][f0]overlay=50:'640+260*pow(max(0,1-t/.7),4)':eval=frame:format=gbrp[a];"
          f"[a][f1]overlay={W - 50 - cw}:'640+420*pow(max(0,1-t/.8),4)':eval=frame:format=gbrp[v];[3:v]null[c];[v][c]overlay=0:0:format=gbrp[o]")
    a = ['-i', T / 'lab_NIGHT_en.mp4', '-i', T / 'lab_POSTER_en.mp4']
    for n in ('bg', 'cap4'): a += ['-loop', 1, '-t', d, '-r', 30, '-i', L / f'{n}.png']
    ff(*a, '-filter_complex', g + f';[o]{TO709}[out]', '-map', '[out]', '-t', d, *ENC, W_ / 's4.mp4')
    return d

def framed(name, box, mask, films, caps, d):
    """Films (file, from, to, x) as cards on the background, y and size from box; caps: (i, in, out)."""
    a, g, n = [], '', len(films)
    for f, *_ in films: a += ['-i', T / f]
    for l in ['bg', mask] + [f'cap{c[0]}' for c in caps]: a += ['-loop', 1, '-t', d, '-r', 30, '-i', L / f'{l}.png']
    g = f"[{n + 1}:v]format=gray,split={n}" + ''.join(f'[m{i}]' for i in range(n)) + ';'
    last = f'{n}:v'
    for i, (_, s, e, x) in enumerate(films):
        g += (f"[{i}:v]trim={s}:{e},setpts=(PTS-STARTPTS)*{d / (e - s):.5f},fps=30,scale={box['w']}:{box['h']}:flags=lanczos,setsar=1,format=gbrp[f{i}];"
              f"[f{i}][m{i}]alphamerge[k{i}];[{last}][k{i}]overlay={x}:{box['y']}:format=gbrp[b{i}];")
        last = f'b{i}'
    for j, (i, t0, t1) in enumerate(caps):
        g += caption(i, n + 2 + j, t0, t1, last) + ';'
        last = f'v{i}'
    ff(*a, '-filter_complex', g + f'[{last}]{TO709}[out]', '-map', '[out]', '-t', d, *ENC, W_ / f'{name}.mp4')
    return d

def film_styles():
    """The other two styles, one after the other: plain dissolves, as Apple asks."""
    d, melt, cw, ch = 2.1, .3, 740, 1316
    total = 2 * d - melt
    a, g = [], ''
    for i, s in enumerate(('poster', 'passport')):
        a += ['-i', T / f'film-{s}.mp4']
        g += f"[{i}:v]trim=6.4:{6.4 + d * 1.5},setpts=(PTS-STARTPTS)/1.5,fps=30,settb=1/30,scale={cw}:{ch}:flags=lanczos,setsar=1,format=gbrp[f{i}];"
    for n in ('bg', 'cap4'): a += ['-loop', 1, '-t', total, '-r', 30, '-i', L / f'{n}.png']
    g += f"[f0][f1]xfade=transition=fade:duration={melt}:offset={d - melt}[f];[2:v][f]overlay={(W - cw) // 2}:420:format=gbrp[v];[v][3:v]overlay=0:0:format=gbrp[o]"
    ff(*a, '-filter_complex', g + f';[o]{TO709}[out]', '-map', '[out]', '-t', total, *ENC, W_ / 's3.mp4')
    return total

def end():
    d = 3.2
    ff('-loop', 1, '-t', d, '-r', 30, '-i', L / 'end.png', '-vf', TO709, *ENC, W_ / f's{len(jobs) - 1}.mp4')
    return d

W_.mkdir(parents=True, exist_ok=True)
subprocess.run(['node', HERE / 'layers.mjs', STORE, L], check=True)
if STORE == 'play':
    jobs = [
        film,
        lambda: phone('s1', 2, [('r1.mp4', 2.4, 3.6, 1.35), ('r1b.mp4', 1.85, 5.1, .7), ('r1b.mp4', 7.05, 8.85, 2.35)], [(1.0, 320, 562)], True),
        lambda: phone('s2', 3, [('r2.mp4', 1.0, 2.95, 2.7), ('r5.mp4', 2.0, 2.8, .8), ('r5.mp4', 3.85, 5.15, 1.4)], [(.85, 400, 1420)]),
        lambda: phone('s3', 4, [('r3.mp4', 1.7, 2.6, .9), ('r3.mp4', 3.8, 6.4, 1.8)], [(.75, 540, 1580)]),
        cards,
        lambda: phone('s5', 5, [('r4.mp4', 1.95, 3.4, 1.5), ('r4.mp4', 4.3, 5.2, .9), ('saved.png', 0, 0, 1.5)], [(1.85, 190, 1647)]),
        end,
    ]
elif STORE == 'ipad':
    # Times in ipad.mp4 of the run of 2026-12-25; see below for the iPhone's.
    take = lambda a, b, sec: ('ipad.mp4', a, b, sec)
    card, styles = C['card'], C['styles']
    jobs = [
        lambda: framed('s0', card, 'cardmask', [('film-night.mp4', 1, 12, card['x'])], [(0, .3, 4.2), (1, 4.4, 0)], 9.4),
        lambda: phone('s1', 2, [take(73.4, 75, 1.6), take(79.6, 80.6, 1.1), take(98, 101, 2.3)], [(1.0, 947, 985)], melt=.3),
        lambda: phone('s2', 3, [take(117.2, 120.6, 3.2), take(136, 138, 1.9)], [(1.0, 520, 1205)], melt=.3),
        lambda: framed('s3', styles, 'stylemask', [(f'film-{s}.mp4', 5.4, 9.9, x) for s, x in zip(('poster', 'passport'), styles['x'])], [(4, .05, 0)], 3.6),
        lambda: phone('s4', 5, [take(155.2, 156.2, 1), take(159.8, 160.8, 1), take(163.6, 165.2, 1.6)],
                      [(.4, 1250, 1318), (1.4, 1500, 1318), (2.4, 1750, 1318)]),
        end,
    ]
else:
    # Times in screen.mp4 of run 51806067201. Look a new take up by eye:
    # the marks run up to eight seconds late, the recorder drops time.
    take = lambda a, b, sec: ('screen.mp4', a, b, sec)
    jobs = [
        film,
        lambda: phone('s1', 2, [take(53.2, 54.6, 1.6), take(57.1, 58.3, 1.2), take(77, 79, 2.2)], [(.9, 480, 1590)], melt=.3),
        lambda: phone('s2', 3, [take(79.9, 81.7, 1.8), take(85.5, 87.35, 2.4), take(100.3, 102, 1.6)],
                      [(.5, 660, 675), (2.05, 500, 1890)], melt=.3),
        film_styles,
        lambda: phone('s4', 5, [take(118.7, 119.7, 1), take(122.2, 123.2, 1), take(126.05, 127.7, 1.65)],
                      [(.45, 528, 1910), (1.4, 800, 1910), (2.45, 1040, 1910)]),
        end,
    ]
with ThreadPoolExecutor(4) as ex: ds = list(ex.map(lambda j: j(), jobs))
total = sum(ds) - X * (len(ds) - 1)
print('shots', ds, 'total', round(total, 2))
subprocess.run([sys.executable, HERE / 'music.py', W_ / 'music.wav', f'{total:.3f}'], check=True)
a, g, t, prev = [], '', 0, '0:v'
for i in range(len(ds)): a += ['-i', W_ / f's{i}.mp4']
for i in range(1, len(ds)):
    t += ds[i - 1] - X
    g += f"[{prev}][{i}:v]xfade=transition=fade:duration={X}:offset={t:.3f}[x{i}];"
    prev = f'x{i}'
g += f"[{prev}]fade=t=out:st={total - .3:.2f}:d=0.3,format=yuv420p[v]"
# App Store: H.264 High 4.0 at 10-12 Mbit/s, stereo AAC 256 kbit/s. Google Play goes through YouTube.
rate = (['-crf', '15', '-maxrate', '20M', '-bufsize', '30M'] if STORE == 'play' else
        ['-level', '4.0', '-b:v', '11M', '-minrate', '11M', '-maxrate', '11M', '-bufsize', '11M', '-x264-params', 'nal-hrd=cbr'])
ff(*a, '-i', W_ / 'music.wav', '-filter_complex', g, '-map', '[v]', '-map', f'{len(ds)}:a', '-c:v', 'libx264', '-preset', 'medium', '-profile:v', 'high',
   *rate, '-r', '30', '-g', '30', '-colorspace', 'bt709', '-color_primaries', 'bt709', '-color_trc', 'bt709',
   '-c:a', 'aac', '-b:a', '256k', '-ar', '48000', '-movflags', '+faststart', '-shortest', OUT)
