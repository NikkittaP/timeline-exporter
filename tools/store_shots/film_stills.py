"""Stills of the trip video for the store screenshots, in every language.

    python film_stills.py emulator-5554

Needs the debug build on that device (FilmLab lives there) and `adb root`.
Every still is taken twice. Free Android videos carry a signature and iPhone
ones never do, so Play gets the signed stills (fastlane/screenshots_raw/
<locale>/film/, with the other raw captures) and the App Store the clean ones
(film/<locale>/, in git, because CI frames that set).
"""
import io
import os
import pathlib
import subprocess
import sys
import time

from PIL import Image

PKG = "io.github.nikkittap.timelineexporter"
FILES = f"/sdcard/Android/data/{PKG}/files"
HERE = pathlib.Path(__file__).resolve().parent
RAW = HERE.parent.parent / "fastlane" / "screenshots_raw"
WIDTH, HEIGHT = 1080, 1920
QUALITY = 82

# file name: style number in FilmLab, its name, second of the demo film
SHOTS = {
    "globe": (0, "NIGHT", 32.2),
    "night": (0, "NIGHT", 57),
    "poster": (1, "POSTER", 32),
    "passport": (2, "PASSPORT", 34),
}
# app language: store folder
LOCALES = {
    "en": "en-US", "ar": "ar", "de": "de-DE", "es": "es-ES", "fr": "fr-FR", "hi": "hi-IN",
    "it": "it-IT", "ja": "ja-JP", "ko": "ko-KR", "nl": "nl-NL", "pl": "pl-PL", "pt-BR": "pt-BR",
    "ru": "ru-RU", "sv": "sv-SE", "tr": "tr-TR", "uk": "uk", "zh-CN": "zh-CN", "zh-TW": "zh-TW",
}


def adb(*args, **kw):
    exe = pathlib.Path(os.environ.get("ANDROID_HOME", "")) / "platform-tools" / "adb"
    return subprocess.run([str(exe), "-s", sys.argv[1], *args], capture_output=True, check=True, **kw).stdout


def take(lang, style, second, clean):
    adb("logcat", "-c")
    adb("shell", f"am start -W -n {PKG}/.FilmLab --es lang {lang} --ei style {style} --es times {second}"
                 f" --ei width {WIDTH} --es years 2026 --ez clean {str(clean).lower()}")
    for _ in range(200):
        log = adb("logcat", "-d", "-s", "FilmLab").decode("utf-8", "replace")
        if "FAILED" in log:
            sys.exit(log)
        if "DONE" in log:
            return
        time.sleep(0.3)
    sys.exit(f"{lang} style {style}: no answer from FilmLab")


for lang, locale in LOCALES.items():
    for clean in (True, False):
        out = HERE / "film" / locale if clean else RAW / locale / "film"
        out.mkdir(parents=True, exist_ok=True)
        for name, (style, label, second) in SHOTS.items():
            take(lang, style, second, clean)
            lab = f"{FILES}/lab_{label}_{lang}{'_clean' if clean else ''}_{second:06.2f}.jpg"
            still = Image.open(io.BytesIO(adb("exec-out", f"cat {lab}")))
            assert still.size == (WIDTH, HEIGHT), (lab, still.size)
            still.save(out / f"{name}.webp", quality=QUALITY, method=6)
    print(locale, flush=True)
