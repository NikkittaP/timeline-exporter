"""Builds towns.pe, the settlements and countries of the trip film, with their
names in the app's 18 languages.

    python tools/film_towns.py <folder with ne_10m_* and cities500> filmmap/src/main/assets/film

Sources: GeoNames cities500 (CC BY 4.0) and Natural Earth (public domain),
unzipped into one folder each. Natural Earth names its larger towns and every
country in all 18 languages; other towns keep their GeoNames name, or, in a
country that speaks one of the languages with a script of its own, the name
people there use.

Layout, big-endian, gzipped:
  "TN02", count, then per town, most populous first:
    lat, lon (1e-6 degrees, i32), population i32, ISO code 2 bytes,
    name (u8 length + UTF-8), u8 number of translations,
    then per translation: u8 language, u8 length, UTF-8
  count of countries, then per country:
    lat, lon i32, rank i8, ISO code 2 bytes, 18 names (u8 length + UTF-8)
world.pe beside it is the map itself; docs/Trip_film.md says where it is from.
"""
import collections, difflib, gzip, math, re, struct, sys, unicodedata

LANGS = ['en', 'ar', 'de', 'es', 'fr', 'hi', 'it', 'ja', 'ko', 'nl', 'pl', 'pt', 'ru', 'sv', 'tr', 'uk', 'zh', 'zht']
SMALLEST = 1000
src, out = sys.argv[1:3]


def records(name):
    d = open(f'{src}/{name}/{name}.dbf', 'rb').read()
    n, head, size = struct.unpack_from('<IHH', d, 4)
    fields, p, at = [], 32, 1
    while d[p] != 13:
        fields.append((d[p:p+11].split(b'\0')[0].decode().lower(), at, d[p+16])); at += d[p+16]; p += 32
    for i in range(n):
        row = d[head+i*size:head+(i+1)*size]
        yield {k: row[a:a+l].decode('utf-8', 'replace').strip(' \0') for k, a, l in fields}


def norm(s): return ''.join(c for c in unicodedata.normalize('NFKD', s.lower()) if c.isalnum())
def tidy(s): return re.sub(r' (prefektur|Prefecture)$', '', re.sub(r'\s*[(（].*?[)）]', '', s)).strip()

def label(lang, s, cc):
    # "京都市", "도쿄도": what the place is, not what a map calls it.
    s = tidy(s)
    if lang == 'ja' or lang in ('zh', 'zht'):
        s = {'東京都': '東京', '东京都': '东京', 'ソウル特別市': 'ソウル'}.get(s, s)
        # 四日市 and its like only end that way.
        if len(s) > 2 and s[-1] == '市' and not s.endswith('日市'): s = s[:-1]
    elif lang == 'ko':
        s = {'도쿄도': '도쿄'}.get(s, s)
        s = re.sub(r'(특별자치|특별|광역)시$', '', s)
        # Elsewhere the syllable is often the name's own: 투르크멘바시.
        if cc in ('KR', 'KP', 'CN', 'JP', 'TW', 'VN') and len(s) > 2 and s[-1] == '시': s = s[:-1]
    return s


# The names people use at home, for the towns Natural Earth does not have.
CYR = dict(zip('абвгдеёжзийклмнопрстуфхцчшщъыьэюяіїєґ',
    'a b v g d e e zh z i y k l m n o p r s t u f kh ts ch sh shch  y  e yu ya i i ye g'.split(' ')))
def translit(s): return ''.join(CYR.get(c, c) for c in s.lower())
def cyrillic(alt, ascii_, letters):
    best, score = None, .72
    for s in alt:
        if not re.fullmatch(letters, s): continue
        q = difflib.SequenceMatcher(None, translit(s), ascii_.lower().replace("'", '')).ratio()
        if q > score: best, score = s, q
    return best
def script(alt, pattern): return next((s for s in alt if re.fullmatch(pattern, s)), None)
ARAB = set('AE BH DZ EG IQ JO KW LB LY MA MR OM PS QA SA SD SY TN YE'.split())
def local(cc, alt, ascii_):
    r = {}
    if cc in ('RU', 'BY', 'KZ', 'KG'): r['ru'] = cyrillic(alt, ascii_, r'[А-ЯЁ][А-ЯЁа-яё \-]+')
    elif cc == 'UA':
        r['uk'] = cyrillic(alt, ascii_, r"[А-ЩЬЮЯЄІЇҐ][А-ЩЬЮЯЄІЇҐа-щьюяєіїґ’' \-]+")
        r['ru'] = cyrillic([s for s in alt if s != r['uk']], ascii_, r'[А-ЯЁ][А-ЯЁа-яё \-]+')
    elif cc == 'JP': r['ja'] = script(alt, r'[\u3041-\u30ff\u4e00-\u9fff々]+')
    elif cc in ('KR', 'KP'): r['ko'] = script(alt, r'[\uac00-\ud7a3 ]+')
    elif cc == 'CN': r['zh'] = script(alt, r'[\u4e00-\u9fff]+')
    elif cc in ('TW', 'HK', 'MO'): r['zht'] = script(alt, r'[\u4e00-\u9fff]+')
    elif cc in ('IN', 'NP'): r['hi'] = script(alt, r'[\u0900-\u097f ]+')
    elif cc in ARAB: r['ar'] = script(alt, r'[\u0621-\u064a ]+')
    return {k: label(k, v, cc) for k, v in r.items() if v}


places = collections.defaultdict(list)
for r in records('ne_10m_populated_places'):
    names = {norm(r[k]) for k in ('name', 'nameascii', 'name_en', 'namealt') if r.get(k)}
    lat, lon = float(r['latitude']), float(r['longitude'])
    places[round(lat), round(lon)].append((lat, lon, names, {l: label(l, r['name_'+l], r['iso_a2']) for l in LANGS if r.get('name_'+l)}, float(r['pop_max'] or 0)))

rows, matched, homes = [], 0, 0
for line in open(src+'/cities500/cities500.txt', encoding='utf-8'):
    c = line.rstrip('\n').split('\t')
    if c[7] in ('PPLX', 'PPLH', 'PPLQ', 'PPLW', 'PPLCH'): continue
    lat, lon, pop = float(c[4]), float(c[5]), int(c[14] or 0)
    if pop < SMALLEST: continue
    alt = c[3].split(',')
    names = {norm(c[1]), norm(c[2])} | {norm(s) for s in alt}
    best = None
    for i in range(-1, 2):
        for j in range(-1, 2):
            for a, b, ns, named, p in places.get((round(lat)+i, round(lon)+j), ()):
                d = math.hypot(a-lat, (b-lon)*math.cos(math.radians(lat)))
                if d < .35 and ns & names and pop > p*.05 and (best is None or d < best[0]): best = d, named
    if best: matched += 1; own = best[1]
    else: own = local(c[8], alt, c[2]); homes += bool(own)
    rows.append((pop, lat, lon, c[8] or '??', c[1], {k: v for k, v in own.items() if v != c[1]}))
rows.sort(key=lambda r: -r[0])

def text(s):
    b = s.encode()
    while len(b) > 90: s = s[:-1]; b = s.encode()
    return bytes([len(b)])+b
raw = bytearray(b'TN02'+struct.pack('>i', len(rows)))
for pop, lat, lon, cc, name, own in rows:
    raw += struct.pack('>iii2s', round(lat*1e6), round(lon*1e6), pop, cc.encode())+text(name)+bytes([len(own)])
    for k, v in own.items(): raw += bytes([LANGS.index(k)])+text(v)
lands = []
for r in records('ne_10m_admin_0_countries'):
    cc = r['iso_a2_eh']
    if len(cc) == 2 and cc.isalpha() and r['adm0_a3'] not in ('ESB', 'WSB'): lands.append((r, cc))
raw += struct.pack('>i', len(lands))
for r, cc in lands:
    raw += struct.pack('>iib2s', round(float(r['label_y'])*1e6), round(float(r['label_x'])*1e6), int(float(r['labelrank'])), cc.encode())
    for l in LANGS: raw += text(tidy(r['name_'+l] or r['name_en'] or r['name']))
data = gzip.compress(bytes(raw), 9, mtime=0)
open(out+'/towns.pe', 'wb').write(data)
print(f'{len(rows)} towns, {matched} in all languages, {homes} with a home name, {len(lands)} countries, {len(raw)/1e6:.1f} -> {len(data)/1e6:.1f} MB')
