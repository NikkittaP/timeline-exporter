"""Cuts the trip film's variable Roboto into one plain file per face, for iOS.

    python tools/film_fonts.py

On an iPad two of the four faces made from the one variable file lost letters
and digits, and Core Text laid the rest on top of each other. So on iOS every
face is a font of its own, with a name of its own. Android keeps the one
variable file. Needs fonttools; run it again when roboto.ttf changes.
"""
from pathlib import Path

from fontTools.ttLib import TTFont
from fontTools.varLib import instancer

ROOT = Path(__file__).resolve().parent.parent
SOURCE = ROOT / 'filmmap/src/main/assets/film/fonts/roboto.ttf'
OUT = ROOT / 'ios/FilmFonts'
# As in FilmFace (Ink.kt).
FACES = {
    'thin': {'wght': 200, 'wdth': 100},
    'plain': {'wght': 400, 'wdth': 100},
    'heavy': {'wght': 900, 'wdth': 75},
    'bold': {'wght': 800, 'wdth': 75},
}

OUT.mkdir(exist_ok=True)
for face, axes in FACES.items():
    font = instancer.instantiateVariableFont(TTFont(SOURCE, recalcTimestamp=False), axes)
    font['OS/2'].usWeightClass = axes['wght']
    names = font['name']
    title = 'Film ' + face.capitalize()
    for number, text in {1: title, 2: 'Regular', 3: title, 4: title, 6: title.replace(' ', '')}.items():
        names.removeNames(nameID=number)
        names.setName(text, number, 3, 1, 0x409)
    for number in (16, 17, 25):
        names.removeNames(nameID=number)
    if 'STAT' in font:
        del font['STAT']
    font.save(OUT / f'roboto-{face}.ttf')
