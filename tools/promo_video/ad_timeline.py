"""The invented Timeline the ads are filmed with: 2025 and the whole of 2026.
The store's demo file stops on 1 July 2026, too early for "your 2026".
usage: python ad_timeline.py OUT.json   (ad_routes.json holds the US roads; --route fetches them again)"""
import json, random, sys, urllib.request
from datetime import datetime, timedelta, timezone
from pathlib import Path
HERE = Path(__file__).parent
sys.path.insert(0, str(HERE.parent))
import generate_demo_timeline as g

day = lambda y, m, d: datetime(y, m, d, tzinfo=timezone.utc)
START, END = day(2025, 1, 1), day(2026, 12, 26)
random.seed(42)
g.END_DATE = END
# Day trips over 50 km count as trips and would fill the film with short scenes.
g.NEARBY = [n for n in g.NEARBY if n[0] in ('Lund', 'Copenhagen')]

trip = lambda name, lat, lon, days: {'name': name, 'lat': lat, 'lon': lon, 'days': days, 'mode': 'flight'}
SF, LA = (37.7749, -122.4194), (34.0522, -118.2437)
STOPS = {'sf': SF, 'yosemite': (37.7456, -119.5936), 'vegas': (36.1699, -115.1398), 'zion': (37.1889, -112.9986),
         'page': (36.9147, -111.4558), 'canyon': (36.0544, -112.1401), 'la': LA, 'monterey': (36.6002, -121.8947)}
LEGS = [('sf', 'yosemite', [], 75, 2), ('yosemite', 'vegas', [(37.9107, -119.2580), (36.4622, -116.8666)], 85, 2),
        ('vegas', 'zion', [], 90, 1), ('zion', 'page', [], 80, 1), ('page', 'canyon', [], 80, 1),
        ('canyon', 'la', [], 100, 2), ('la', 'monterey', [(35.3658, -120.8499), (36.2704, -121.8081)], 70, 1)]
LAST = ('monterey', 'sf', [], 80)

def fetch():
    legs = {}
    for a, b, via, *_ in LEGS + [LAST]:
        at = ';'.join(f'{lon},{lat}' for lat, lon in [STOPS[a], *via, STOPS[b]])
        r = urllib.request.Request(g.OSRM_ROUTE_URL.format(coords=at), headers={'User-Agent': 'python-urllib'})
        body = json.load(urllib.request.urlopen(r, timeout=60))
        line = [(lat, lon) for lon, lat in body['routes'][0]['geometry']['coordinates']]
        legs[f'{a}-{b}'] = [(round(p, 5), round(q, 5)) for p, q in g.resample(line, 1.0)]
        print(f'{a}-{b}: {g.track_km(line):.0f} km')
    (HERE / 'ad_routes.json').write_text(json.dumps({'$comment': 'Map data (c) OpenStreetMap contributors, ODbL; routed with OSRM.', 'legs': legs}, separators=(',', ':')), 'utf8')

def west(t0):
    """Eleven days on the roads of the American West, a loop from San Francisco."""
    legs = json.loads((HERE / 'ad_routes.json').read_text('utf8'))['legs']
    s, leave = [], t0 + timedelta(hours=6)
    s.append(g.visit(*g.HOME_LATLON, t0, leave, 'home_malmo', 'INFERRED_HOME', .95))
    at = leave + timedelta(hours=13)
    s.append(g.activity(leave, at, g.haversine_km(g.HOME_LATLON, SF) * 1000, 'FLYING', .97))
    out, at = g.hotel_stay('san_francisco', *SF, at, t0, 1, 1)
    s += out
    n = 1
    def drive(a, b, speed, at):
        d = g.road_path(legs[f'{a}-{b}'], at, speed)
        s.extend([g.path_segment(d), g.activity(d[0][2], d[-1][2], g.track_km(d) * 1000, 'IN_PASSENGER_VEHICLE', .96)])
        return d[-1][2]
    for a, b, _, speed, nights in LEGS:
        at = drive(a, b, speed, at)
        out, at = g.hotel_stay(b, *STOPS[b], at, t0 + timedelta(days=n), 1, nights)
        s += out
        n += nights
    at = drive('monterey', 'sf', LAST[3], at) + timedelta(hours=3)
    home = at + timedelta(hours=12)
    s.append(g.activity(at, home, g.haversine_km(g.HOME_LATLON, SF) * 1000, 'FLYING', .97))
    midnight = home.replace(hour=0, minute=0, second=0, microsecond=0) + timedelta(days=1)
    s.append(g.visit(*g.HOME_LATLON, home, midnight, 'home_malmo', 'INFERRED_HOME', .95))
    return s, midnight

if '--route' in sys.argv or not (HERE / 'ad_routes.json').exists(): fetch()
roads = g.load_road_legs()
def alps(t0):
    return g.alps_road_trip_segments(t0, roads), t0 + timedelta(days=7)
PLAN = {
    day(2025, 2, 14): trip('Rome', 41.9028, 12.4964, 5),
    day(2025, 4, 25): trip('Prague', 50.0755, 14.4378, 4),
    day(2025, 7, 11): trip('Barcelona', 41.3851, 2.1734, 6),
    day(2025, 10, 3): trip('New York', 40.7128, -74.0060, 6),
    day(2026, 1, 23): trip('Lisbon', 38.7223, -9.1393, 4),
    day(2026, 3, 13): trip('Tokyo', 35.6762, 139.6503, 8),
    day(2026, 5, 12): lambda t: g.norway_road_trip_segments(t, roads),
    day(2026, 6, 25): alps,
    day(2026, 9, 4): west,
    day(2026, 11, 6): trip('Athens', 37.9838, 23.7275, 4),
}
segments, now = [], START
while now <= END:
    p = PLAN.get(now)
    if p:
        new, now = p(now) if callable(p) else g.vacation_segments(p, now)
    else:
        new = (g.workday_segments if now.weekday() < 5 else g.weekend_segments)(now)
        now += timedelta(days=1)
    segments += new
out = next(a for a in sys.argv[1:] if not a.startswith('--'))
Path(out).write_text(json.dumps({'semanticSegments': segments}, ensure_ascii=False, separators=(',', ':')), 'utf8')
print(len(segments), 'segments', Path(out).stat().st_size // 1024, 'KB, last', segments[-1]['endTime'])
