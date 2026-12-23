"""Applies every framework file of game-library/kb-seed/frameworks/*.json to the seed overlays, repeatably.

Each row it writes carries a "fw" tag (the framework name); a run first removes every tagged row, then adds the files'
content again, so editing a framework file and re-running is safe. Everything it adds is `basis: knowledge` (unverified)
unless the file says otherwise. The loader ignores the "fw" key.

A framework file is:
  {"name": "...",
   "entities": [{"id","type","label","labelEn","article"?,"aliases"?,"categoryIds","gender"?}],
   "facts":    [{"s","p","t","role"?}  or  {"s","p","year","approximate"?}],
   "riddles":  [{"id","hard":[],"medium":[],"easy":[]}],
   "circles":  [{"id","members":[...],"extend"?: true}],
   "retype":   {"entity-id": "new-type"}   (a placeholder-typed entity that is really a deity, hero, work...; the old
                                            type is kept in "fwOldType" and restored on the next run)}
Ids are the slug of the English name; the loader fails otherwise.
usage: python build_frameworks.py
"""
import json, pathlib, sys

ROOT = pathlib.Path(__file__).resolve().parents[3]
ASSETS = ROOT / "app/src/main/assets/kb-seed"
FW = ROOT / "game-library/kb-seed/frameworks"

LEGEND_RULE = {
    "fw": "legend-rule",
    "when": {"targetType": ["legend"]},
    "target": "De quelle légende fait partie {s} ?",
    "subject": "Qui ou quoi fait partie {de_t} ?",
    "oddSubject": "Lequel de ces éléments ne fait pas partie {de_t} ?",
    "statement": "{s} fait partie {de_t}.",
}


def load(name):
    raw = (ASSETS / name).read_bytes()
    text = raw.decode("utf-8")
    return json.loads(text), b"\r\n" in raw, text.endswith("\n")


def save(name, data, crlf, nl):
    text = json.dumps(data, ensure_ascii=False, indent=1) + ("\n" if nl else "")
    if crlf:
        text = text.replace("\n", "\r\n")
    (ASSETS / name).write_bytes(text.encode("utf-8"))


def main():
    files = sorted(FW.glob("*.json"))
    fws = [json.load(open(f, encoding="utf-8")) for f in files]
    base, bc, bn = load("entities.json")
    ents, ec, en = load("entities_extra.json")
    facts, fc, fn = load("facts_extra.json")
    traits, tc, tn = load("traits.json")
    riddles, rc, rn = load("riddles.json")
    circles, cc, cn = load("circles.json")
    ph, pc, pn = load("phrasing.json")

    # 0. undo earlier retyping
    for row in base + ents:
        if "fwOldType" in row:
            row["type"] = row.pop("fwOldType")
    # 1. remove what an earlier run added
    ents = [e for e in ents if "fw" not in e]
    facts = [f for f in facts if "fw" not in f]
    traits = [t for t in traits if "fw" not in t]
    riddles = [r for r in riddles if "fw" not in r]
    out_c = []
    for c in circles:
        if "fw" in c:
            continue
        if "fwAdded" in c:
            gone = {m for ms in c["fwAdded"].values() for m in ms}
            c = {k: v for k, v in c.items() if k != "fwAdded"}
            c["members"] = [m for m in c["members"] if m not in gone]
        out_c.append(c)
    circles = out_c
    rules = ph["relations"]["part_of_franchise"]
    rules[:] = [r for r in rules if r.get("fw") != "legend-rule"]

    present = {e["id"] for f in ["entities.json", "entities_geo.json"] for e in load(f)[0]} | {e["id"] for e in ents}
    added = {"entities": 0, "facts": 0, "riddles": 0}
    for fw in fws:
        name = fw["name"]
        for e in fw.get("entities", []):
            if e["id"] in present:
                print("skipped, id already exists:", e["id"]); continue
            row = {k: v for k, v in e.items() if k != "gender"}
            row.setdefault("aliases", []); row["verified"] = False; row["fw"] = name
            ents.append(row); present.add(e["id"]); added["entities"] += 1
            if e.get("gender"):
                traits.append({"id": e["id"], "gender": e["gender"], "fw": name})
        for eid, ntype in fw.get("retype", {}).items():
            row = next((r for r in base + ents if r["id"] == eid), None)
            if row is None:
                sys.exit(f"{name}: retype of unknown entity {eid}")
            if row["type"] != ntype:
                row["fwOldType"] = row["type"]; row["type"] = ntype
        for f in fw.get("facts", []):
            for k in ("s", "t"):
                if k in f and f[k] not in present:
                    sys.exit(f"{name}: fact refers to unknown entity {f[k]}")
            row = {"subjectId": f["s"], "predicate": f["p"]}
            if "t" in f:
                row["targetId"] = f["t"]
            if "year" in f:
                row["year"] = f["year"]
            if f.get("approximate"):
                row["approximate"] = True
            if f.get("role"):
                row["role"] = f["role"]
            row["basis"] = f.get("basis", "knowledge"); row["fw"] = name
            facts.append(row); added["facts"] += 1
        for r in fw.get("riddles", []):
            if r["id"] not in present:
                sys.exit(f"{name}: riddle of unknown entity {r['id']}")
            riddles.append({"id": r["id"], "hard": r.get("hard", []), "medium": r.get("medium", []),
                            "easy": r.get("easy", []), "exclude": [], "fw": name}); added["riddles"] += 1
        for c in fw.get("circles", []):
            for m in c["members"]:
                if m not in present:
                    sys.exit(f"{name}: circle {c['id']} has unknown member {m}")
            old = next((x for x in circles if x["id"] == c["id"]), None)
            if old is None:
                circles.append({"id": c["id"], "members": list(c["members"]), "fw": name})
            else:
                new = [m for m in c["members"] if m not in old["members"]]
                old["members"] += new
                old.setdefault("fwAdded", {}).setdefault(name, []).extend(new)
    if any(e.get("type") == "legend" for e in ents):
        rules.insert(0, LEGEND_RULE)
    save("entities.json", base, bc, bn); save("entities_extra.json", ents, ec, en); save("facts_extra.json", facts, fc, fn)
    save("traits.json", traits, tc, tn); save("riddles.json", riddles, rc, rn)
    save("circles.json", circles, cc, cn); save("phrasing.json", ph, pc, pn)
    print(f"{len(fws)} frameworks:", added)


if __name__ == "__main__":
    main()
