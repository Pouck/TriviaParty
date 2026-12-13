"""One-off consolidation of the knowledge-base seed (run once, kept as a record).

What it does, in place on app/src/main/assets/kb-seed:
  * applies dropped.json, merged.json (plus a few duplicates found later) and facts_removed.json physically,
    so each thing is stored once;
  * gives every entity a `labelEn` and makes its id the slug of that English name (type appended when two
    different things share a name: mars-deity, mars-planet);
  * rewrites every reference (facts, riddles, media, maps, traits, ...) and the keys of difficulty.json;
  * writes the old -> new id map to game-library/kb-seed/id_migration.json.

usage: python consolidate_ids.py <en_names.json>   (a JSON object id -> {"en": "English name"})
"""
import json, re, sys, unicodedata, collections, pathlib

ASSETS = pathlib.Path(__file__).resolve().parents[3] / "app/src/main/assets/kb-seed"
MIGRATION = pathlib.Path(__file__).resolve().parents[1] / "id_migration.json"

# Duplicates found after merged.json was written: id that disappears -> id that stays.
MORE_MERGES = {
    "le-meilleur-des-mondes": "brave-new-world",
    "cite-du-vatican": "cite-du-vatican-country",
    "des-oiseaux": "classe-oiseaux",
    "la-colonne-trajane": "colonne-trajane",
    "new-york": "etat-de-new-york",
    "washington-region": "etat-de-washington",
    "pyramides-de-gizeh": "giza-pyramid-complex",
}
# English names the translators got wrong or left ambiguous (two different things must not share one).
EN_FIX = {
    "hercule": "Hercules",
    "le-david-en-bronze-de-donatello": "David (Donatello)",
    "saint-john-s": "St. John's (Antigua)",
    "st-john-s": "St. John's (Newfoundland)",
    "le-baiser": "The Kiss (Rodin)",
    "the-kiss": "The Kiss (Klimt)",
    "etat-de-georgie": "Georgia (US state)",
    "georgie": "Georgia (country)",
}
TYPE_FIX = {"giza-pyramid-complex": "building-or-site"}


def load(name):
    raw = (ASSETS / name).read_bytes()
    text = raw.decode("utf-8")
    return json.loads(text), b"\r\n" in raw, text.endswith("\n")


def save(name, data, crlf, nl):
    text = json.dumps(data, ensure_ascii=False, indent=1) + ("\n" if nl else "")
    if crlf:
        text = text.replace("\n", "\r\n")
    (ASSETS / name).write_bytes(text.encode("utf-8"))


def slug(s):
    s = s.replace("’", "").replace("'", "").lower()
    s = "".join(c for c in unicodedata.normalize("NFD", s) if unicodedata.category(c) != "Mn")
    return re.sub(r"[^a-z0-9]+", "-", s.replace("&", " and ")).strip("-")


def main(en_path):
    en = json.load(open(en_path, encoding="utf-8"))
    files = {n: load(n) for n in [
        "entities.json", "entities_extra.json", "entities_geo.json", "facts.json", "facts_extra.json", "facts_geo.json",
        "facts_removed.json", "names.json", "names_geo.json", "traits.json", "traits_geo.json", "circles.json",
        "definitions.json", "riddles.json", "media.json", "media_subjects.json", "terms.json", "maps.json",
        "questions.json", "hooks.json", "title_groups.json", "difficulty.json", "dropped.json", "merged.json"]}
    D = {n: f[0] for n, f in files.items()}

    dropped = set(D["dropped.json"])
    merged = {m["from"]: m["into"] for m in D["merged.json"]}
    merged.update(MORE_MERGES)

    def target(i):
        seen = 0
        while i in merged and seen < 10:
            i = merged[i]; seen += 1
        return i

    # ---- entities: apply merges and drops
    ent_files = ["entities.json", "entities_extra.json", "entities_geo.json"]
    by_id = {}
    for n in ent_files:
        for e in D[n]:
            by_id.setdefault(e["id"], e)
    dups = collections.defaultdict(list)
    for e in by_id.values():
        if e["id"] not in dropped and e["id"] in merged:
            dups[target(e["id"])].append(e)

    def titles(e):
        return [t for t in [e.get("labelFr") or e["label"], e.get("revealName"), e.get("originalTitle"), e["label"], e.get("labelFr")] if t]

    for n in ent_files:
        out = []
        for e in D[n]:
            if e["id"] in dropped or e["id"] in merged:
                continue
            same = dups.get(e["id"], [])
            if same:
                e = dict(e)
                e["aliases"] = list(dict.fromkeys(e.get("aliases", []) + [t for d in same for t in titles(d) + d.get("aliases", [])]))
                e["categoryIds"] = list(dict.fromkeys(e.get("categoryIds", []) + [c for d in same for c in d.get("categoryIds", [])]))
            out.append(e)
        D[n] = out
    live = {e["id"]: e for n in ent_files for e in D[n]}
    names_by = {}
    for n in ["names.json", "names_geo.json"]:
        for r in D[n]:
            names_by.setdefault(r["id"], r)
    for i, t in TYPE_FIX.items():
        r = names_by.get(i)
        if r is None:
            r = {"id": i}; D["names.json"].append(r); names_by[i] = r
        r["type"] = t

    # ---- new ids
    def type_of(i):
        return names_by.get(i, {}).get("type") or live[i]["type"]

    placeholder = lambda i: re.search(r"-question-anchor-\d+$", i) is not None
    enname = {}
    for i in live:
        if placeholder(i):
            continue
        enname[i] = EN_FIX.get(i) or en[i]["en"]
    groups = collections.defaultdict(list)
    for i, name in enname.items():
        groups[slug(name)].append(i)
    new = {}
    for s, ids in groups.items():
        if len(ids) == 1 and s:
            new[ids[0]] = s
        else:
            for i in ids:
                new[i] = f"{s}-{slug(type_of(i))}"
    for i in live:
        new.setdefault(i, i)
    clash = collections.Counter(new.values())
    bad = {v: [i for i, x in new.items() if x == v] for v, c in clash.items() if c > 1}
    if bad:
        print("ID COLLISIONS", json.dumps(bad, ensure_ascii=False, indent=1)); sys.exit(1)

    def N(i):
        """New id of an old id, following merges; None when the thing was dropped."""
        if i in dropped:
            return None
        i = target(i)
        return new.get(i, i)

    mapping = {i: N(i) for i in by_id if i not in dropped}
    mapping.update({i: N(i) for i in merged if i not in dropped})

    # labelEn on every kept entity, and the new ids
    for n in ent_files:
        for e in D[n]:
            old = e["id"]
            if old in enname:
                e["labelEn"] = enname[old]
            e["id"] = new[old]

    def lst(name, key, dedupe=False):
        out, seen = [], set()
        for r in D[name]:
            r = dict(r)
            i = N(r[key]) if r[key] is not None else None
            if r[key] is not None and i is None:
                continue
            r[key] = i
            if dedupe:
                if i in seen:
                    continue
                seen.add(i)
            out.append(r)
        D[name] = out

    for n in ["names.json", "names_geo.json", "traits.json", "traits_geo.json"]:
        lst(n, "id", dedupe=True)
    for n in ["traits.json", "traits_geo.json"]:
        for r in D[n]:
            for k in ("country", "region"):
                if r.get(k):
                    r[k] = N(r[k]) or r[k]
    lst("definitions.json", "id")
    for r in D["definitions.json"]:
        r["exclude"] = [x for x in (N(y) for y in r.get("exclude", [])) if x]
    lst("riddles.json", "id")
    for r in D["riddles.json"]:
        r["exclude"] = [x for x in (N(y) for y in r.get("exclude", [])) if x]
    # an image attached to the answer of a question is redirected by media_subjects.json before anything is dropped
    redirect = {r["path"]: r["subjectId"] for r in D["media_subjects.json"] if r.get("subjectId")}
    for r in D["media.json"]:
        r["subjectId"] = redirect.get(r["path"], r["subjectId"])
    lst("media.json", "subjectId")
    lst("media_subjects.json", "subjectId")
    for r in D["circles.json"]:
        r["members"] = list(dict.fromkeys(x for x in (N(y) for y in r["members"]) if x))
    for r in D["terms.json"]:
        r["leader"] = N(r["leader"]); r["country"] = N(r["country"])
    D["terms.json"] = [r for r in D["terms.json"] if r["leader"] and r["country"]]
    for r in D["hooks.json"]:
        r["about"] = [x for x in (N(y) for y in r.get("about", [])) if x]
    for r in D["title_groups.json"]:
        r["members"] = [x for x in (N(y) for y in r["members"]) if x]
        r["intruders"] = [x for x in (N(y) for y in r.get("intruders", [])) if x]
    for r in D["questions.json"]:
        r["subjectIds"] = list(dict.fromkeys(x for x in (N(y) for y in r.get("subjectIds", [])) if x))
    for m in D["maps.json"]["maps"]:
        for r in m["regions"]:
            r["id"] = N(r["id"])
            r["neighbours"] = [N(x) for x in r.get("neighbours", [])]
            r["towards"] = {k: N(v) for k, v in r.get("towards", {}).items()}

    # ---- facts: removed rows, drops, merges, one row per statement
    def key(f, subj, targ):
        return (subj, f["predicate"], targ, f.get("value"), f.get("year"))
    removed = {key(f, f["subjectId"], f.get("targetId")) for f in D["facts_removed.json"]}
    order = ["facts.json", "facts_extra.json", "facts_geo.json"]
    groups_f = collections.OrderedDict()
    rows = []
    for n in order:
        for f in D[n]:
            if key(f, f["subjectId"], f.get("targetId")) in removed:
                continue
            if f["subjectId"] in dropped or (f.get("targetId") in dropped):
                continue
            f = dict(f)
            f["subjectId"] = N(f["subjectId"])
            if f.get("targetId"):
                f["targetId"] = N(f["targetId"])
                if f["targetId"] == f["subjectId"]:
                    continue
            row = (n, f)
            rows.append(row)
            k = key(f, f["subjectId"], f.get("targetId")) if f.get("targetId") else json.dumps(f, sort_keys=True, ensure_ascii=False)
            groups_f.setdefault(k, []).append(row)
    chosen = set()
    for k, members in groups_f.items():
        pick = next((m for m in members if m[1].get("role")), members[0])
        chosen.add(id(pick[1]))
    for n in order:
        D[n] = [f for (fn, f) in rows if fn == n and id(f) in chosen]
    D["facts_removed.json"] = []
    D["dropped.json"] = []
    D["merged.json"] = []

    # ---- difficulty keys carry entity ids between colons
    def rekey(k):
        parts = k.split(":")
        return ":".join(p if i < 2 else ((N(p) or p) if p in mapping else p) for i, p in enumerate(parts))
    D["difficulty.json"] = {rekey(k): v for k, v in D["difficulty.json"].items()}

    for n, (_, crlf, nl) in files.items():
        save(n, D[n], crlf, nl)
    json.dump({"note": "old entity id -> new id (merged duplicates point at the id that stayed; dropped ids are absent)",
               "ids": {o: n for o, n in sorted(mapping.items()) if o != n}},
              open(MIGRATION, "w", encoding="utf-8", newline="\n"), ensure_ascii=False, indent=1)
    print("entities", len(live), "renamed", sum(1 for o, n in mapping.items() if o != n), "facts",
          sum(len(D[n]) for n in order))


if __name__ == "__main__":
    main(sys.argv[1])
