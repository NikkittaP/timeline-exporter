"""The two Google Ads clips, 15 s each.
usage: python ads.py recap|export TAKES_DIR OUT.mp4 [--headline TEXT] [--landscape]
The words are in ads.json, the shots are below. See README.md for the takes."""
import argparse, json, os, subprocess, sys, tempfile
from functools import lru_cache
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

HERE = Path(__file__).resolve().parent
FPS, LENGTH, FADE = 30, 15.0, .3
ap = argparse.ArgumentParser()
ap.add_argument('ad', choices=['recap', 'export'])
ap.add_argument('takes', type=Path)
ap.add_argument('out', type=Path)
ap.add_argument('--headline', help='first line of the recap clip, e.g. "Where have you travelled?"')
ap.add_argument('--landscape', action='store_true', help='1920x1080')
a = ap.parse_args()
cfg = json.loads((HERE / 'ads.json').read_text('utf8'))[a.ad]

if a.landscape:
    L = dict(w=1920, h=1080, caption=dict(x=70, y=300, w=820, h=480, size=94),
             card=dict(x=940, y=40, w=880, h=1000), film=dict(x=1085, w=655, top=25, h=1780))
else:
    L = dict(w=1080, h=1920, caption=dict(x=108, y=232, w=864, h=212, size=88),
             card=dict(x=40, y=490, w=1000, h=1180), film=None)
W, H = L['w'], L['h']

# Shots. at: start in the clip. cut: (file, from, to, speed), one after another; the last frame holds.
# film: the trip film itself, full frame. In landscape it is as tall as the picture and its edges run on to both sides.
# cam: (seconds into the shot, centre x, centre y, width) of the take that fills the card.
# tap: (seconds into the shot, x, y) in the take. small: how much smaller the film starts, leaving room for the caption, and when it grows.
# ring: (seconds into the shot, left, top, right, bottom) in the take.
# ratio: height of the card to its width, when it must end before something. fade: the crossfade into the shot.
# The version line under the last card, and the folder's name under "Saved", stay out of the picture this way.
MAP = [(0, 540, 943, 936)] if a.landscape else [(0, 540, 973, 985)]   # no city's name is cut
SHOTS = {
    'recap': [
        dict(at=0, film=True, cut=[('night_2026.mp4', 1.3, 3.3, 1)], small=(.92, .3, 1.0)),
        dict(at=1.7, film=True, cut=[('night_2026.mp4', 22.6, 26.2, 1)]),
        dict(at=5, film=True, cut=[('night_2026.mp4', 39.0, 43.6, 2)]),
        dict(at=7, film=True, cut=[('night_2026.mp4', 45.5, 47.2, 1)]),
        dict(at=8.4, cut=[('make.mp4', 3.65, 5.0, 1), ('make.mp4', 6, 117, 139), ('make2.mp4', 5.6, 7.2, 1)],
             cam=[(0, 540, 880, 1080), (.2, 540, 880, 1080), (.8, 540, 1763, 1080)],
             tap=[(1.05, 540, 2242), (2.35, 286, 2242)], ring=(3.1, 22, 2076, 330, 2164)),
    ],
    'export': [
        dict(at=0, cut=[('colour2.mp4', 1.4, 3.7, 1)], cam=MAP, credit=True),
        dict(at=2, cut=[('open.mp4', 3.2, 4.0, 1)], cam=[(0, 535, 726, 1010)], ratio=.95, tap=[(.6, 297, 562)]),
        dict(at=3, cut=[('open.mp4', 12.45, 12.8, 1)], cam=[(0, 540, 890, 1000)], ring=(.5, 66, 484, 880, 626)),
        dict(at=5, cut=[('dates.mp4', 1.35, 4.05, 1.9)], cam=[(0, 540, 780, 1080)],
             tap=[(.2, 968, 982), (.66, 397, 1234), (1.32, 928, 221)]),
        dict(at=6.45, cut=[('colour2.mp4', 1.6, 3.4, 1)], cam=MAP,
             tap=[(.5, 895, 473)], credit=True),
        dict(at=8, cut=[('export.mp4', 2.8, 4.0, 1)], cam=[(0, 540, 1700, 1000)], ratio=1.06, tap=[(.75, 190, 1647)]),
        dict(at=9.15, cut=[('export.mp4', 13.1, 13.4, 1)], cam=[(0, 540, 1240, 1000)], ratio=1.06, fade=.1,
             ring=(.6, 66, 1585, 860, 1696)),
    ],
}[a.ad]

ease = lambda x: (lambda t: t * t * (3 - 2 * t))(min(1, max(0, x)))


def grab(shot):
    """Every frame of the shot, one by one; then the last one for ever."""
    im = None
    for name, t0, t1, speed in shot['cut']:
        src = a.takes / name
        if src.suffix == '.png':
            im = Image.open(src).convert('RGB')
            yield im
            continue
        iw, ih = map(int, subprocess.check_output(['ffprobe', '-v', 'error', '-select_streams', 'v', '-show_entries',
            'stream=width,height', '-of', 'csv=p=0', src], text=True).strip().split(','))
        # A screen recording has frames only where something moved, so make them even before the cut.
        vf = f'fps={FPS * 2},trim={t0}:{t1},setpts=(PTS-STARTPTS)/{speed},fps={FPS}'
        p = subprocess.Popen(['ffmpeg', '-v', 'error', '-i', src, '-vf', vf, '-f', 'rawvideo', '-pix_fmt', 'rgb24', '-'],
                             stdout=subprocess.PIPE)
        try:
            while len(b := p.stdout.read(iw * ih * 3)) == iw * ih * 3:
                im = Image.frombytes('RGB', (iw, ih), b)
                yield im
        finally:
            p.kill(); p.wait()
    while True:
        yield im


@lru_cache
def rounded(w, h, r):
    m = Image.new('L', (w * 4, h * 4))
    ImageDraw.Draw(m).rounded_rectangle((0, 0, w * 4 - 1, h * 4 - 1), r * 4, fill=255)
    return m.resize((w, h), Image.LANCZOS)


@lru_cache
def fall(w, right):
    x = np.arange(w) if right else np.arange(w)[::-1]
    k = np.clip(1 - x / 620, 0, 1) ** 1.6
    return Image.fromarray(np.repeat((k * 255).astype('u1')[None], H, 0))


@lru_cache
def shadow(x, y, w, h):
    m = Image.new('L', (W, H))
    ImageDraw.Draw(m).rounded_rectangle((x, y + 24, x + w, y + h + 24), 44, fill=187)
    return m.filter(ImageFilter.GaussianBlur(45))


@lru_cache
def shade(colour):
    """Darkens the top of the film, so that the caption reads on any of its frames."""
    top = L['caption']['y'] + L['caption']['h']
    y = np.arange(H)
    k = np.clip((y - 205) / 80, 0, 1) * np.clip((top + 190 - y) / 230, 0, 1)
    alpha = Image.fromarray(np.repeat((k * k * (3 - 2 * k) * 200).astype('u1')[:, None], W, 1))
    im = Image.new('RGBA', (W, H), colour); im.putalpha(alpha)
    return im


def camera(cam, t):
    if t <= cam[0][0]: return cam[0][1:]
    for p, q in zip(cam, cam[1:]):
        if t <= q[0]:
            k = ease((t - p[0]) / (q[0] - p[0]))
            return tuple(u + (v - u) * k for u, v in zip(p[1:], q[1:]))
    return cam[-1][1:]


def draw(shot, im, t):
    if shot.get('film') and not L['film']:
        out = im.copy()
        if 'small' in shot:
            k, t0, t1 = shot['small']
            k += (1 - k) * ease((t - t0) / (t1 - t0))
            if k < 1:                    # the film's own edges, stretched, fill what it leaves
                w, h = W * k, H * k
                x, y = (W - w) / 2, H - h
                box = (-x / k, -y / k, (W - x) / k, H)
                pad = 200
                wide = Image.new('RGB', (W + 2 * pad, H + pad))
                wide.paste(im.crop((0, 0, W, 4)).resize((12, 1), Image.BOX).resize((W + 2 * pad, pad), Image.BICUBIC), (0, 0))
                for col, at in ((0, 0), (W - 4, pad + W)):
                    wide.paste(im.crop((col, 0, col + 4, H)).resize((1, 24), Image.BOX).resize((pad, H), Image.BICUBIC), (at, pad))
                wide.paste(im, (pad, pad))
                out = wide.resize((W, H), Image.BICUBIC, box=(box[0] + pad, box[1] + pad, box[2] + pad, box[3] + pad))
        s = shade(shot.get('shade', '#070618'))
        out.paste(s, (0, 0), s)
        return out
    out = bg.copy()
    if shot.get('film'):
        f = L['film']
        im = im.crop((0, f['top'], im.width, f['top'] + f['h'])).resize((f['w'], H), Image.LANCZOS)
        for x, w, col in ((0, f['x'] + 40, 0), (f['x'] + f['w'] - 40, W - f['x'] - f['w'] + 40, f['w'] - 4)):
            out.paste(im.crop((col, 0, col + 4, H)).resize((1, 9), Image.BOX).resize((w, H), Image.BICUBIC), (x, 0), fall(w, x > 0))
        out.paste(im, (f['x'], 0), film_mask)
        return out
    c = dict(L['card'])
    if 'ratio' in shot:
        h = round(c['w'] * shot['ratio'])
        if a.landscape or h < 1000: c['y'] += (c['h'] - h) // 2
        c['h'] = h
    cx, cy, w = camera(shot['cam'], t)
    h = w * c['h'] / c['w']
    x0, y0 = min(max(cx - w / 2, 0), im.width - w), min(max(cy - w * .59, 0), im.height - h)  # both canvases keep the same top
    view = im.resize((c['w'], c['h']), Image.BICUBIC, box=(x0, y0, x0 + w, y0 + h)).convert('RGBA')
    k = c['w'] / w
    over = Image.new('RGBA', (c['w'] * 2, c['h'] * 2)); d = ImageDraw.Draw(over)
    for at, x, y in shot.get('tap', []):
        u = (t - at + .22) / .5          # shown a moment before the touch, gone after it
        if 0 < u < 1:
            r = 80 * (1.25 - .35 * ease(u * 2)); al = min(1, u * 5, (1 - u) * 5)
            px, py = (x - x0) * k * 2, (y - y0) * k * 2
            d.ellipse((px - r, py - r, px + r, py + r), fill=(255, 95, 170, int(130 * al)), outline=(214, 40, 128, int(255 * al)), width=9)
    if 'ring' in shot:
        at, *box = shot['ring']; al = ease((t - at) / .3)
        q = [(box[0] - x0) * k * 2, (box[1] - y0) * k * 2, (box[2] - x0) * k * 2, (box[3] - y0) * k * 2]
        if al: d.rounded_rectangle(q, 36, outline=(214, 40, 128, int(255 * al)), width=11)
    view.alpha_composite(over.resize(view.size, Image.LANCZOS))
    s = shadow(c['x'], c['y'], c['w'], c['h'])
    out.paste((0, 0, 0), (0, 0), s)
    out.paste(view.convert('RGB'), (c['x'], c['y']), rounded(c['w'], c['h'], 44))
    if shot.get('credit'):
        out.paste(credit, (c['x'] + 24, c['y'] + c['h'] - credit.height - 20), credit)
    return out


def map_credit():
    from PIL import ImageFont
    f = ImageFont.load_default(24)
    s = '© OpenStreetMap contributors'
    w = int(f.getlength(s)) + 28
    im = Image.new('RGBA', (w, 40)); d = ImageDraw.Draw(im)
    d.rounded_rectangle((0, 0, w - 1, 39), 10, fill=(255, 255, 255, 215)); d.text((14, 5), s, font=f, fill=(50, 55, 65, 255))
    return im


with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    caps = cfg['captions']; end = cfg['end']
    words = [c['text'].replace('{headline}', a.headline or cfg.get('headline', '')) for c in caps]
    (tmp / 'spec.json').write_text(json.dumps({**L, 'captions': words, 'end': end}), 'utf8')
    music = subprocess.Popen([sys.executable, HERE / 'music.py', tmp / 'music.wav', str(LENGTH)])
    subprocess.run(['node', HERE / 'ads_layers.mjs', tmp / 'spec.json', tmp], check=True)
    if music.wait(): sys.exit('music.py failed')
    layer = lambda n: Image.open(tmp / f'{n}.png').convert('RGBA')
    bg, last = layer('bg').convert('RGB'), layer('end').convert('RGB')
    cap = [layer(f'cap{i}') for i in range(len(caps))]
    if f := L['film']:                   # its sides melt into what runs on from them
        x = np.arange(f['w'])
        film_mask = Image.fromarray(np.repeat((np.clip(np.minimum(x, x[::-1]) / 36, 0, 1) * 255).astype('u1')[None], H, 0))
    credit = map_credit()
    a.out.parent.mkdir(parents=True, exist_ok=True)
    enc = subprocess.Popen(['ffmpeg', '-v', 'error', '-y', '-f', 'rawvideo', '-pix_fmt', 'rgb24', '-s', f'{W}x{H}', '-r', str(FPS), '-i', '-',
        '-i', tmp / 'music.wav', '-vf', 'scale=out_color_matrix=bt709:out_range=tv,format=yuv420p',
        '-c:v', 'libx264', '-preset', 'medium', '-profile:v', 'high', '-crf', '15', '-maxrate', '20M', '-bufsize', '30M', '-g', '30',
        '-colorspace', 'bt709', '-color_primaries', 'bt709', '-color_trc', 'bt709', '-color_range', 'tv',
        '-c:a', 'aac', '-b:a', '256k', '-ar', '48000', '-t', str(LENGTH), '-movflags', '+faststart', a.out], stdin=subprocess.PIPE)
    frames = [grab(s) for s in SHOTS]
    for n in range(round(LENGTH * FPS)):
        t = n / FPS
        pic = None
        if t < end['at'] + FADE:
            for i, s in enumerate(SHOTS):
                stop = SHOTS[i + 1]['at'] if i + 1 < len(SHOTS) else end['at']
                if s['at'] <= t < stop + FADE:
                    now = draw(s, next(frames[i]), t - s['at'])
                    k = ease((t - s['at']) / s.get('fade', FADE))
                    pic = now if pic is None or k == 1 else Image.blend(pic, now, k)
            for i, c in enumerate(caps):
                stop = caps[i + 1]['at'] if i + 1 < len(caps) else end['at']
                up = 1 if i == 0 else ease((t - c['at'] - .1) / .25)
                al = up * (1 - ease((t - stop + .05) / .15))
                if al > 0:
                    r, g, b, m = cap[i].split()
                    pic.paste(cap[i].convert('RGB'), (0, round(26 * (1 - up))), m.point(lambda v: int(v * al)))
        if t >= end['at']:
            pic = last if pic is None or t >= end['at'] + FADE else Image.blend(pic, last, ease((t - end['at']) / FADE))
        enc.stdin.write(pic.tobytes())
    enc.stdin.close()
    for f in frames: f.close()
    if enc.wait(): sys.exit('ffmpeg failed')
print(a.out, round(os.path.getsize(a.out) / 1e6, 1), 'MB')
