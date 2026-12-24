"""Original backing track for the promo clips, synthesised from scratch (no samples, no licences).
usage: python music.py OUT.wav SECONDS"""
import sys, wave
import numpy as np
SR = 48000
out, dur = sys.argv[1], float(sys.argv[2])
n = int(SR * dur)
mix = np.zeros((n + SR * 4, 2))
rng = np.random.default_rng(7)
BEAT = 60 / 104
f = lambda m: 440 * 2 ** ((m - 69) / 12)

def put(sig, t, gain, pan=0.0):
    i = int(t * SR)
    if i >= len(mix): return
    sig = sig[:len(mix) - i]
    mix[i:i + len(sig), 0] += sig * gain * np.sqrt((1 - pan) / 2)
    mix[i:i + len(sig), 1] += sig * gain * np.sqrt((1 + pan) / 2)

def pad(m, d):
    t = np.arange(int(SR * (d + 1.2))) / SR
    s = sum(np.sin(2 * np.pi * f(m) * k * (1 + dt) * t + k) / k ** 1.9 for k in (1, 2, 3, 4) for dt in (-.0022, .0022))
    return s * np.minimum(1, t / .7) * np.clip((d + 1.2 - t) / 1.2, 0, 1)

def pluck(m):
    t = np.arange(int(SR * 1.4)) / SR
    return sum(np.sin(2 * np.pi * f(m) * k * t) * np.exp(-t * (3.2 + 2.6 * k)) / k for k in (1, 2, 3, 5)) * np.minimum(1, t / .003)

def kick():
    t = np.arange(int(SR * .32)) / SR
    return np.sin(2 * np.pi * (46 * t + 9 * (1 - np.exp(-t * 26)) / 2.6)) * np.exp(-t * 11)

def hat():
    t = np.arange(int(SR * .07)) / SR
    return np.diff(rng.standard_normal(len(t) + 1)) * np.exp(-t * 75)

CH = [(57, [57, 60, 64, 67]), (53, [53, 57, 60, 64]), (48, [55, 60, 64, 67]), (55, [55, 59, 62, 67])]  # Am7 Fmaj7 C G
bar = 4 * BEAT
end_at = dur - 3.0
b = 0
while b * bar < end_at:
    root, notes = CH[b % 4]
    t0 = b * bar
    for j, m in enumerate(notes): put(pad(m, bar), t0, .050, (-.6, -.2, .2, .6)[j])
    put(pad(root - 12 if root > 50 else root, bar), t0, .085)
    for e in range(8):
        te = t0 + e * BEAT / 2
        if te >= end_at: break
        m = notes[(e * 3) % 4] + (12 if e % 3 else 24)
        g = .11 if b else .07
        put(pluck(m), te, g, .45 * (-1) ** e)
        put(pluck(m), te + .75 * BEAT, g * .33, -.7 * (-1) ** e)
        if b >= 2:
            if e % 2 == 0: put(kick(), te, .42)
            else: put(hat(), te, .035, .2)
    b += 1
for j, m in enumerate([48, 55, 60, 64, 67, 72]):
    put(pluck(m + 12), end_at + j * .05, .14, (j - 2.5) / 4)
    put(pad(m, 2.0), end_at, .045, (j - 2.5) / 4)
mix = np.tanh(mix[:n] * 1.25)
fade = int(SR * 1.3)
mix[-fade:] *= np.linspace(1, 0, fade)[:, None] ** 1.5
mix *= .70 / np.abs(mix).max()
with wave.open(out, 'wb') as w:
    w.setnchannels(2); w.setsampwidth(2); w.setframerate(SR)
    w.writeframes((mix * 32767).astype('<i2').tobytes())
