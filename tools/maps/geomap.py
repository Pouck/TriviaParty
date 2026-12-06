"""Geometry for the maps: read Natural Earth shapes, project, simplify, find neighbours, draw SVG.

Sources (public domain, Natural Earth), fetched once into a data folder:
  countries-50m.json   https://cdn.jsdelivr.net/npm/world-atlas@2.0.2/countries-50m.json
  admin1.geojson       https://raw.githubusercontent.com/nvkelso/natural-earth-vector/master/geojson/ne_50m_admin_1_states_provinces.geojson
"""
import json, math


# ---------------------------------------------------------------- reading
def read_world(path):
    """name -> list of polygons; polygon = list of rings; ring = list of (lon, lat)"""
    t = json.load(open(path, encoding='utf-8'))
    sx, sy = t['transform']['scale']; tx, ty = t['transform']['translate']
    arcs = []
    for a in t['arcs']:
        x = y = 0; pts = []
        for dx, dy in a:
            x += dx; y += dy
            pts.append((round(x * sx + tx, 5), round(y * sy + ty, 5)))
        arcs.append(pts)

    def arc(i): return arcs[i] if i >= 0 else arcs[~i][::-1]

    def ring(r):
        pts = []
        for i in r:
            p = arc(i)
            pts.extend(p if not pts else p[1:])
        return pts
    out = {}
    for g in t['objects']['countries']['geometries']:
        polys = g['arcs'] if g['type'] == 'MultiPolygon' else [g['arcs']] if g['type'] == 'Polygon' else []
        out[g['properties']['name']] = [[ring(r) for r in poly] for poly in polys]
    return out


def read_admin1(path, admin):
    """name -> polygons, for the first-level divisions of one country"""
    d = json.load(open(path, encoding='utf-8'))
    out = {}
    for f in d['features']:
        p = f['properties']
        if p.get('admin') != admin: continue
        g = f['geometry']
        polys = g['coordinates'] if g['type'] == 'MultiPolygon' else [g['coordinates']]
        out[p['name']] = [[[(round(x, 5), round(y, 5)) for x, y in r] for r in poly] for poly in polys]
    return out


# ---------------------------------------------------------------- neighbours
def neighbours(shapes, min_shared=2):
    """names whose outlines share at least `min_shared` vertices"""
    owner = {}
    for name, polys in shapes.items():
        for poly in polys:
            for r in poly:
                for p in r: owner.setdefault(p, set()).add(name)
    count = {}
    for names in owner.values():
        if len(names) > 1:
            ns = sorted(names)
            for i, a in enumerate(ns):
                for b in ns[i + 1:]: count[(a, b)] = count.get((a, b), 0) + 1
    nb = {n: set() for n in shapes}
    for (a, b), c in count.items():
        if c >= min_shared: nb[a].add(b); nb[b].add(a)
    return nb


# ---------------------------------------------------------------- projections
class Equirect:
    def __init__(self, lon0, lon1, lat0, lat1, sc=9.0, wrap=None):
        self.lon0, self.lon1, self.lat0, self.lat1, self.sc, self.wrap = lon0, lon1, lat0, lat1, sc, wrap
        self.kx = math.cos(math.radians((lat0 + lat1) / 2))
        self.width = (lon1 - lon0) * self.kx * sc; self.height = (lat1 - lat0) * sc

    def __call__(self, lon, lat):
        if self.wrap is not None and lon < self.wrap: lon += 360
        return ((lon - self.lon0) * self.kx * self.sc, (self.lat1 - lat) * self.sc)


class Conic:
    """Lambert conformal conic, fitted to the extent of some shapes."""
    def __init__(self, lat1, lat2, lat0, lon0):
        r = math.radians
        self.lon0 = lon0
        self.n = math.log(math.cos(r(lat1)) / math.cos(r(lat2))) / math.log(math.tan(math.pi / 4 + r(lat2) / 2) / math.tan(math.pi / 4 + r(lat1) / 2))
        self.F = math.cos(r(lat1)) * math.tan(math.pi / 4 + r(lat1) / 2) ** self.n / self.n
        self.rho0 = self.F / math.tan(math.pi / 4 + r(lat0) / 2) ** self.n
        self.fit = (0, 0, 1)

    def raw(self, lon, lat):
        r = math.radians
        rho = self.F / math.tan(math.pi / 4 + r(lat) / 2) ** self.n
        th = self.n * r((lon - self.lon0 + 180) % 360 - 180)
        return rho * math.sin(th), -(self.rho0 - rho * math.cos(th))

    def fit_to(self, polys_list, width=860.0, pad=14):
        xs, ys = [], []
        for polys in polys_list:
            for poly in polys:
                for p in poly[0]:
                    x, y = self.raw(*p); xs.append(x); ys.append(y)
        x0, y0 = min(xs), min(ys); k = (width - 2 * pad) / (max(xs) - x0)
        self.fit = (x0, y0, k); self.pad = pad
        self.width = width; self.height = (max(ys) - y0) * k + 2 * pad
        return self

    def __call__(self, lon, lat):
        x, y = self.raw(lon, lat); x0, y0, k = self.fit
        return ((x - x0) * k + self.pad, (y - y0) * k + self.pad)


# ---------------------------------------------------------------- shapes
def unwrap(ring):
    """A ring that crosses the antimeridian jumps from +180 to -180; shift its western part so it is continuous."""
    if any(abs(ring[i][0] - ring[i - 1][0]) > 180 for i in range(1, len(ring))):
        return [(x + 360 if x < 0 else x, y) for x, y in ring]
    return ring


def project(polys, proj):
    return [[[proj(*p) for p in unwrap(r)] for r in poly] for poly in polys]


def simplify(ring, eps=0.45):
    if len(ring) < 5: return ring
    out = [ring[0]]
    for p in ring[1:-1]:
        if math.hypot(p[0] - out[-1][0], p[1] - out[-1][1]) >= eps: out.append(p)
    out.append(ring[-1])
    return out if len(out) >= 4 else ring


def area(r):
    return abs(sum(r[i][0] * r[(i + 1) % len(r)][1] - r[(i + 1) % len(r)][0] * r[i][1] for i in range(len(r)))) / 2


def centroid(r):
    a = cx = cy = 0
    for i in range(len(r)):
        x0, y0 = r[i]; x1, y1 = r[(i + 1) % len(r)]
        c = x0 * y1 - x1 * y0; a += c; cx += (x0 + x1) * c; cy += (y0 + y1) * c
    a /= 2
    return (cx / (6 * a), cy / (6 * a)) if a else r[0]


def inside(pt, r):
    x, y = pt; c = False
    for i in range(len(r)):
        x0, y0 = r[i]; x1, y1 = r[i - 1]
        if (y0 > y) != (y1 > y) and x < (x1 - x0) * (y - y0) / (y1 - y0) + x0: c = not c
    return c


def dist_seg(p, a, b):
    ax, ay = a; bx, by = b; px, py = p
    dx, dy = bx - ax, by - ay; l = dx * dx + dy * dy
    u = 0 if not l else max(0, min(1, ((px - ax) * dx + (py - ay) * dy) / l))
    return math.hypot(px - ax - u * dx, py - ay - u * dy)


def label_point(r):
    """a point well inside the ring (grid search for the point farthest from the outline)"""
    step = max(1, len(r) // 120); q = r[::step]
    xs = [p[0] for p in q]; ys = [p[1] for p in q]
    best = (centroid(r), -1)
    for i in range(1, 20):
        for j in range(1, 20):
            pt = (min(xs) + (max(xs) - min(xs)) * i / 20, min(ys) + (max(ys) - min(ys)) * j / 20)
            if not inside(pt, q): continue
            d = min(dist_seg(pt, q[k], q[k - 1]) for k in range(len(q)))
            if d > best[1]: best = (pt, d)
    return best[0]


def path_d(polys):
    parts = []
    for poly in polys:
        for r in poly:
            r = simplify(r)
            parts.append('M' + 'L'.join(f'{x:.1f},{y:.1f}' for x, y in r) + 'Z')
    return ''.join(parts)


def bbox_hits(polys, proj, w, h, margin=40):
    for poly in polys:
        for p in poly[0][::3]:
            x, y = proj(*p)
            if -margin <= x <= w + margin and -margin <= y <= h + margin: return True
    return False


# ---------------------------------------------------------------- directions
CARD = {'nord': 0, 'est': 90, 'sud': 180, 'ouest': 270}


def bearing(a, b):
    dx = b[0] - a[0]; dy = a[1] - b[1]
    return math.degrees(math.atan2(dx, dy)) % 360


def off(bear, card): return abs((bear - CARD[card] + 180) % 360 - 180)


def only_towards(centre, nbs):
    """cardinal -> the one neighbour clearly that way, when every other neighbour is clearly elsewhere"""
    res = {}
    for card in CARD:
        clear = [m for m, c in nbs.items() if off(bearing(centre, c), card) <= 35]
        rest = [m for m in nbs if m not in clear]
        if len(clear) == 1 and all(off(bearing(centre, nbs[m]), card) >= 70 for m in rest): res[card] = clear[0]
    return res
