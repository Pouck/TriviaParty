"""Builds the map assets and the geography overlays of the knowledge base.

  python tools/maps/build_kb_maps.py --data <folder with countries-50m.json and admin1.geojson>

Writes into app/src/main/assets/kb-seed/ :
  maps.json, maps/<id>.svg      the maps, with every region linked to an entity
  entities_geo.json             countries, capitals, states and provinces the base did not have
  names_geo.json                alternate names and corrected types for entities it already had
  facts_geo.json                located_in (country -> continent) and capital_of
Nothing in the raw seed files is touched. Run again to regenerate; the *_geo.json files are
overwritten, never edited by hand.
"""
import argparse, json, os, re, sys, unicodedata
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import geomap as G
from geo_traits import PLACES, CONTINENT_ONLY
from countries import C, ALSO, MERGE, UNASKED, CONTINENT, TRANSCONTINENTAL, REGION_GENITIVE, forms

ROOT = os.path.abspath(os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..'))
SEED = ROOT + '/app/src/main/assets/kb-seed/'

# (french name, preposition used in "l’État du Kansas", capital, aliases)
US = {
 'Alabama': ('Alabama', 'de l’', 'Montgomery'), 'Alaska': ('Alaska', 'de l’', 'Juneau'), 'Arizona': ('Arizona', 'de l’', 'Phoenix'),
 'Arkansas': ('Arkansas', 'de l’', 'Little Rock'), 'California': ('Californie', 'de la', 'Sacramento'), 'Colorado': ('Colorado', 'du', 'Denver'),
 'Connecticut': ('Connecticut', 'du', 'Hartford'), 'Delaware': ('Delaware', 'du', 'Dover'), 'Florida': ('Floride', 'de la', 'Tallahassee'),
 'Georgia': ('État de Géorgie', 'de l’', 'Atlanta'), 'Hawaii': ('Hawaï', 'd’', 'Honolulu'), 'Idaho': ('Idaho', 'de l’', 'Boise'),
 'Illinois': ('Illinois', 'de l’', 'Springfield'), 'Indiana': ('Indiana', 'de l’', 'Indianapolis'), 'Iowa': ('Iowa', 'de l’', 'Des Moines'),
 'Kansas': ('Kansas', 'du', 'Topeka'), 'Kentucky': ('Kentucky', 'du', 'Frankfort'), 'Louisiana': ('Louisiane', 'de la', 'Bâton-Rouge'),
 'Maine': ('Maine', 'du', 'Augusta'), 'Maryland': ('Maryland', 'du', 'Annapolis'), 'Massachusetts': ('Massachusetts', 'du', 'Boston'),
 'Michigan': ('Michigan', 'du', 'Lansing'), 'Minnesota': ('Minnesota', 'du', 'Saint Paul'), 'Mississippi': ('Mississippi', 'du', 'Jackson'),
 'Missouri': ('Missouri', 'du', 'Jefferson City'), 'Montana': ('Montana', 'du', 'Helena'), 'Nebraska': ('Nebraska', 'du', 'Lincoln'),
 'Nevada': ('Nevada', 'du', 'Carson City'), 'New Hampshire': ('New Hampshire', 'du', 'Concord'), 'New Jersey': ('New Jersey', 'du', 'Trenton'),
 'New Mexico': ('Nouveau-Mexique', 'du', 'Santa Fe'), 'New York': ('New York', 'de', 'Albany'), 'North Carolina': ('Caroline du Nord', 'de la', 'Raleigh'),
 'North Dakota': ('Dakota du Nord', 'du', 'Bismarck'), 'Ohio': ('Ohio', 'de l’', 'Columbus'), 'Oklahoma': ('Oklahoma', 'de l’', 'Oklahoma City'),
 'Oregon': ('Oregon', 'de l’', 'Salem'), 'Pennsylvania': ('Pennsylvanie', 'de la', 'Harrisburg'), 'Rhode Island': ('Rhode Island', 'du', 'Providence'),
 'South Carolina': ('Caroline du Sud', 'de la', 'Columbia'), 'South Dakota': ('Dakota du Sud', 'du', 'Pierre'), 'Tennessee': ('Tennessee', 'du', 'Nashville'),
 'Texas': ('Texas', 'du', 'Austin'), 'Utah': ('Utah', 'de l’', 'Salt Lake City'), 'Vermont': ('Vermont', 'du', 'Montpelier'),
 'Virginia': ('Virginie', 'de la', 'Richmond'), 'Washington': ('Washington', 'de', 'Olympia'), 'West Virginia': ('Virginie-Occidentale', 'de la', 'Charleston'),
 'Wisconsin': ('Wisconsin', 'du', 'Madison'), 'Wyoming': ('Wyoming', 'du', 'Cheyenne'),
}
CA = {
 'Alberta': ('Alberta', 'l’', 'Edmonton'), 'British Columbia': ('Colombie-Britannique', 'la', 'Victoria'), 'Manitoba': ('Manitoba', 'le', 'Winnipeg'),
 'New Brunswick': ('Nouveau-Brunswick', 'le', 'Fredericton'), 'Newfoundland and Labrador': ('Terre-Neuve-et-Labrador', '', 'St. John’s'),
 'Nova Scotia': ('Nouvelle-Écosse', 'la', 'Halifax'), 'Northwest Territories': ('Territoires du Nord-Ouest', 'les', 'Yellowknife'),
 'Nunavut': ('Nunavut', 'le', 'Iqaluit'), 'Ontario': ('Ontario', 'l’', 'Toronto'), 'Prince Edward Island': ('Île-du-Prince-Édouard', 'l’', 'Charlottetown'),
 'Québec': ('Québec', 'le', 'Québec'), 'Saskatchewan': ('Saskatchewan', 'la', 'Regina'), 'Yukon': ('Yukon', 'le', 'Whitehorse'),
}


# ---------------------------------------------------------------- the knowledge base as it is now
def norm(s):
    s = unicodedata.normalize('NFD', s.lower().replace('’', "'"))
    s = ''.join(c for c in s if unicodedata.category(c) != 'Mn')
    s = re.sub(r"^(le |la |les |l'|l )", '', s.strip())
    return re.sub(r'[^a-z0-9]+', ' ', s).strip()


def slug(s): return norm(s).replace(' ', '-')


# Well-known enough to be asked "which one is it" from the shape alone.
US_KNOWN = {'Alaska', 'California', 'Texas', 'Florida', 'New York', 'Hawaii', 'Louisiana', 'Nevada', 'Arizona', 'Michigan', 'Colorado'}
CA_KNOWN = {'Québec', 'Ontario', 'Alberta', 'British Columbia', 'Nunavut', 'Newfoundland and Labrador', 'Prince Edward Island', 'Manitoba'}


def load(name, default):
    p = SEED + name
    return json.load(open(p, encoding='utf-8')) if os.path.exists(p) else default


class Seed:
    def __init__(self):
        merged = {m['from']: m['into'] for m in load('merged.json', [])}
        dropped = set(load('dropped.json', []))
        self.ids = set()
        self.by_name = {}
        names = {n['id']: n for n in load('names.json', [])}
        for e in load('entities.json', []) + load('entities_extra.json', []):
            if e['id'] in dropped or e['id'] in merged: continue
            n = names.get(e['id'], {})
            typ = n.get('type') or e['type']
            label = n.get('labelFr') or e.get('labelFr') or e['label']
            self.ids.add(e['id'])
            for t in {label, *e.get('aliases', [])}:
                self.by_name.setdefault(norm(t), []).append((e['id'], typ))
        for old, new in merged.items():
            for k, v in list(self.by_name.items()):
                self.by_name[k] = [(new if i == old else i, t) for i, t in v]

    def find(self, name, types):
        for i, t in self.by_name.get(norm(name), []):
            if t in types: return i
        return None


def main():
    ap = argparse.ArgumentParser(); ap.add_argument('--data', required=True)
    a = ap.parse_args()
    world = G.read_world(a.data + '/countries-50m.json')
    admin = a.data + '/admin1.geojson'
    seed = Seed()
    taken = set(seed.ids)
    new_entities, names_rows, facts = [], {}, []

    def entity_for(fr, art, typ, aliases, types, avoid_ids=(), cats=('geography',)):
        found = seed.find(fr, types)
        if found and found not in avoid_ids:
            row = names_rows.setdefault(found, {'id': found})
            if typ: row['type'] = typ
            row['aliases'] = sorted(set(row.get('aliases', [])) | {x for x in aliases if norm(x) != norm(fr)})
            return found
        base = slug(fr); i = base
        if i in taken: i = base + '-' + slug(typ or 'x')
        n = 2
        while i in taken: i = f'{base}-{n}'; n += 1
        taken.add(i)
        row = {'id': i, 'type': typ, 'label': fr, 'aliases': sorted({x for x in aliases if norm(x) != norm(fr)}),
               'categoryIds': list(cats), 'verified': False}
        if art is not None: row['article'] = 'les' if art == 'ÎLES' else art
        new_entities.append(row)
        seed.by_name.setdefault(norm(fr), []).append((i, typ))
        return i

    COUNTRY_TYPES = {'country', 'city-state', 'question-anchor'}
    cid = {}      # english name -> entity id
    for en, (fr, art, cont, sub, cap, flags, aliases) in C.items():
        cid[en] = entity_for(fr, art, 'country', aliases, COUNTRY_TYPES)
    capital_of = {}
    for en, (fr, art, cont, sub, cap, flags, aliases) in C.items():
        if cap is None or norm(cap) == norm(fr): continue
        avoid = set()
        capital = entity_for(cap, '', 'city', [], {'city', 'question-anchor'}, avoid_ids=avoid)
        facts.append({'subjectId': capital, 'predicate': 'capital_of', 'targetId': cid[en]})
        capital_of[en] = capital
        if cont and en not in TRANSCONTINENTAL:
            continent = CONTINENT[cont][0]
            assert continent in seed.ids, continent
            facts.append({'subjectId': cid[en], 'predicate': 'located_in', 'targetId': continent})

    # states and provinces
    us_shapes_raw = G.read_admin1(admin, 'United States of America')
    ca_shapes_raw = G.read_admin1(admin, 'Canada')
    REGION_TYPES = {'region', 'province', 'question-anchor'}
    state_id = {}
    for en, (fr, prep, cap) in US.items():
        art = {'du': 'le', 'de la': 'la', 'de l’': 'l’'}.get(prep, '')
        state_id[en] = entity_for(fr, art, 'region', [], REGION_TYPES)
    prov_id = {}
    for en, (fr, art, cap) in CA.items():
        prov_id[en] = entity_for(fr, art, 'province', [], REGION_TYPES)
    for en, (fr, prep, cap) in US.items():
        capital = entity_for(cap, '', 'city', [], {'city'}, avoid_ids={i for i, t in seed.by_name.get(norm(cap), []) if cap in ('Columbia', 'Lincoln', 'Jackson', 'Concord', 'Salem', 'Madison', 'Richmond', 'Charleston', 'Dover', 'Augusta', 'Columbus', 'Albany', 'Springfield', 'Providence', 'Trenton')})
        facts.append({'subjectId': capital, 'predicate': 'capital_of', 'targetId': state_id[en]})
    for en, (fr, art, cap) in CA.items():
        avoid = set()
        capital = entity_for(cap, '', 'city', [], {'city', 'question-anchor'}, avoid_ids=avoid)
        facts.append({'subjectId': capital, 'predicate': 'capital_of', 'targetId': prov_id[en]})

    # ------------------------------------------------------------ maps
    SC = 9.0
    configs = [
        ('afrique', 'Afrique', 'AF', G.Equirect(-26, 60, -36, 38, SC)),
        ('europe', 'Europe', 'EU', G.Equirect(-25, 46, 33, 72, 11.0)),
        ('asie', 'Asie', 'AS', G.Equirect(25, 150, -12, 62, 7.0)),
        ('amerique-du-nord', 'Amérique du Nord', 'NA', G.Equirect(-170, -50, 5, 72, 8.0)),
        ('amerique-du-sud', 'Amérique du Sud', 'SA', G.Equirect(-85, -33, -57, 14, 11.0)),
        ('oceanie', 'Océanie', 'OC', G.Equirect(110, 210, -50, 14, 8.0, wrap=-100)),
    ]
    all_names = sorted(set(world) - {'Antarctica'})
    nb_world = G.neighbours({n: world[n] for n in all_names})
    maps_out = []
    os.makedirs(SEED + 'maps', exist_ok=True)

    def canon(n): return MERGE.get(n, n)

    def build_map(mid, label, kind, proj, region_names, shapes, ctx_shapes, meta, neighbours_of, ctx_proj=None):
        """region_names: keys of `shapes` drawn as regions; meta[name] -> dict(id, name, det, a, de, tier, ...)"""
        w, h = proj.width, proj.height
        projected = {n: G.project(shapes[n], proj) for n in region_names}
        cp_ = ctx_proj or proj
        ctx = {n: G.project(p, cp_) for n, p in ctx_shapes.items() if n not in region_names and G.bbox_hits(p, cp_, w, h)}
        regions, paths = [], []
        for n in region_names:
            polys = projected[n]
            big = max((r for poly in polys for r in poly[:1]), key=G.area)
            centre = G.centroid(big)
            m = meta[n]
            nbs = {x for x in neighbours_of(n)}
            on_map = {x: G.centroid(max((r for poly in projected[x] for r in poly[:1]), key=G.area)) for x in nbs if x in projected}
            tw = {}
            xs_ = [q[0] for q in big]; ys_ = [q[1] for q in big]
            squat = 0.45 <= (max(xs_) - min(xs_)) / max(1e-9, max(ys_) - min(ys_)) <= 2.2     # long thin shapes have no clear "north"
            if len(nbs) >= 3 and squat:
                mine = {q for poly in shapes[n] for ring in poly for q in ring}
                for c, x in G.only_towards(centre, on_map).items():
                    shared = [proj(*q) for q in {q for poly in shapes[x] for ring in poly for q in ring} & mine]
                    if not shared: continue
                    bmid = (sum(q[0] for q in shared) / len(shared), sum(q[1] for q in shared) / len(shared))
                    # the border itself must lie that way too, not only the other country's middle
                    if G.off(G.bearing(centre, bmid), c) <= 35: tw[c] = meta[x]['id']
            area = sum(G.area(r) for poly in polys for r in poly[:1])
            regions.append(dict(m, neighbours=sorted(meta[x]['id'] for x in nbs if x in meta), towards=tw,
                                centre=[round(centre[0]), round(centre[1])], label=[round(v) for v in G.label_point(big)],
                                tiny=area < 140))
            paths.append(f'<path id="{m["id"]}" d="{G.path_d(polys)}"/>')
        svg = (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w:.0f} {h:.0f}">'
               f'<rect width="{w:.0f}" height="{h:.0f}" class="sea"/>'
               f'<g class="x">' + ''.join(f'<path d="{G.path_d(p)}"/>' for p in ctx.values()) + '</g>'
               f'<g class="c" fill-rule="evenodd">' + ''.join(paths) + '</g></svg>')
        open(SEED + f'maps/{mid}.svg', 'w', encoding='utf-8', newline='\n').write(svg)
        maps_out.append(dict(id=mid, label=label, kind=kind, svg=f'maps/{mid}.svg', width=round(w), height=round(h), regions=regions))
        print(mid, len(regions), 'regions', len(svg) // 1024, 'KB')

    for mid, label, cont, proj in configs:
        names = [en for en, v in C.items() if (v[2] == cont or ALSO.get(en) == cont) and 'X' not in v[5] and en in world]
        meta = {}
        for en in names:
            fr, art, c, sub, cap, flags, aliases = C[en]
            name, det, a_, de = forms(fr, art)
            meta[en] = dict(id=cid[en], name=name, det=det, a=a_, de=de, tier='known' if 'W' in flags else 'other',
                            landlocked='L' in flags, island='I' in flags, subregion=REGION_GENITIVE.get((c, sub), ''))
        meta_all = dict(meta)
        for en, v in C.items():       # neighbours on another map are named too
            if en not in meta_all and en in world:
                name, det, a_, de = forms(v[0], v[1]); meta_all[en] = dict(id=cid[en], name=name, det=det)
        shapes = {en: world[en] + (world['Somaliland'] if en == 'Somalia' else []) for en in names}

        def neighbours_of(n, meta_all=meta_all):
            s = set(nb_world.get(n, set()))
            if n == 'Somalia': s |= nb_world.get('Somaliland', set())
            return {canon(x) for x in s if canon(x) in meta_all and canon(x) != n and 'X' not in C[canon(x)][5]}
        # neighbour ids on other maps are kept by name in `neighbours`; direction only for those on this map
        meta_map = dict(meta_all)
        build_map(mid, label, 'pays', proj, names, shapes, {n: world[n] for n in all_names}, meta_map, neighbours_of)

    # United States and Canada
    us_names = [n for n in US]
    us_polys = {n: us_shapes_raw[n] for n in US}
    contiguous = {n: p for n, p in us_polys.items() if n not in ('Alaska', 'Hawaii')}
    cp = G.Conic(33, 45, 39, -96).fit_to(list(contiguous.values()), 860)
    # Alaska and Hawaii are drawn small in the lower left, where the sea of the map is empty
    ak = G.Conic(55, 65, 50, -154).fit_to([us_polys['Alaska']], 860)
    hi = G.Equirect(-161, -154, 18, 23, 28.0)

    band = 190      # strip below the contiguous states for Alaska and Hawaii

    def us_proj(lon, lat):
        if lat > 50 and (lon < -129 or lon > 160):
            x, y = ak(lon, lat); return (x * 0.30 + 20, y * 0.30 + cp.height - 10)
        if lat < 23.5 and lon < -154:
            x, y = hi(lon, lat); return (x * 0.9 + 330, y * 0.9 + cp.height + 60)
        return cp(lon, lat)
    us_proj.width, us_proj.height = cp.width, cp.height + band
    us_meta = {}
    for en, (fr, prep, cap) in US.items():
        base = fr
        det = 'l’' + base if base.startswith('État') else 'l’État ' + (prep + base if prep.endswith('’') else prep + ' ' + base)
        us_meta[en] = dict(id=state_id[en], name=fr, det=det, a='à ' + det, de='de ' + det, tier='known' if en in US_KNOWN else 'other', landlocked=False, island=en in ('Hawaii',), subregion='')
    us_nb = G.neighbours({n: us_shapes_raw[n] for n in us_shapes_raw})
    build_map('etats-unis', 'États-Unis', 'etat', us_proj, list(US), us_polys, {'Canada': world['Canada'], 'Mexico': world['Mexico']}, us_meta,
              lambda n: {x for x in us_nb.get(n, set()) if x in US}, ctx_proj=cp)
    ca_names = list(CA)
    ca_polys = {n: ca_shapes_raw[n] for n in CA}
    ccp = G.Conic(49, 77, 63, -95).fit_to(list(ca_polys.values()), 860)
    ca_meta = {}
    for en, (fr, art, cap) in CA.items():
        name, det, a_, de = forms(fr, art)
        ca_meta[en] = dict(id=prov_id[en], name=name, det=det, a=a_, de=de, tier='known' if en in CA_KNOWN else 'other', landlocked=False, island=en in ('Prince Edward Island',), subregion='')
    ca_nb = G.neighbours(ca_shapes_raw)
    us_ctx = {n: p for n, p in us_shapes_raw.items()}
    build_map('canada', 'Canada', 'province', ccp, ca_names, ca_polys, {**us_ctx, 'Greenland': world['Greenland']}, ca_meta,
              lambda n: {x for x in ca_nb.get(n, set()) if x in CA})

    # what a wrong answer has to share with the right one: country and continent
    rows = {}
    def trait(i, **kw): rows.setdefault(i, {'id': i}).update(kw)
    cont_of = lambda en: CONTINENT[C[en][2]][0]
    for en in C:
        if en in cid: trait(cid[en], region=cont_of(en))
    for en, cap in capital_of.items(): trait(cap, country=cid[en], region=cont_of(en))
    for en, st in state_id.items(): trait(st, country=cid['United States of America'], region='lamerique-du-nord')
    for en, pr in prov_id.items(): trait(pr, country=cid['Canada'], region='lamerique-du-nord')
    for en, (fr, prep, cap) in US.items():
        for f in facts:
            if f['predicate'] == 'capital_of' and f['targetId'] == state_id[en]: trait(f['subjectId'], country=cid['United States of America'], region='lamerique-du-nord')
    for en, (fr, art, cap) in CA.items():
        for f in facts:
            if f['predicate'] == 'capital_of' and f['targetId'] == prov_id[en]: trait(f['subjectId'], country=cid['Canada'], region='lamerique-du-nord')
    known = set(seed.ids) | taken
    for en, ids in PLACES.items():
        for i in ids.split():
            if i not in known: print('MISSING', i); continue
            trait(i, country=cid[en], region=cont_of(en))
    for cont, ids in CONTINENT_ONLY.items():
        for i in ids.split():
            if i not in known: print('MISSING', i); continue
            trait(i, region=CONTINENT[{'europe': 'EU', 'afrique': 'AF', 'asie': 'AS', 'amerique-du-sud': 'SA', 'amerique-du-nord': 'NA'}[cont]][0])
    json.dump(sorted(rows.values(), key=lambda r: r['id']), open(SEED + 'traits_geo.json', 'w', encoding='utf-8', newline='\n'), ensure_ascii=False, indent=1)

    json.dump({'maps': maps_out}, open(SEED + 'maps.json', 'w', encoding='utf-8', newline='\n'), ensure_ascii=False, indent=1)
    json.dump(new_entities, open(SEED + 'entities_geo.json', 'w', encoding='utf-8', newline='\n'), ensure_ascii=False, indent=1)
    json.dump(sorted(names_rows.values(), key=lambda r: r['id']), open(SEED + 'names_geo.json', 'w', encoding='utf-8', newline='\n'), ensure_ascii=False, indent=1)
    uniq = {(f['subjectId'], f['predicate'], f['targetId']): f for f in facts}
    json.dump(list(uniq.values()), open(SEED + 'facts_geo.json', 'w', encoding='utf-8', newline='\n'), ensure_ascii=False, indent=1)
    print(len(new_entities), 'new entities', len(names_rows), 'existing entities touched', len(uniq), 'facts')


if __name__ == '__main__':
    main()
