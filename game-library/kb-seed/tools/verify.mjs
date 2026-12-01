// Checks every relation and dated fact (seed, overlays and unmerged proposals) against Wikidata and
// Wikipedia. Each entity is resolved to the candidate that agrees with the most of its facts, so the
// facts disambiguate the names. Writes review/verification.json. Usage: node verify.mjs
import fs from 'node:fs';
import path from 'node:path';
import { load, display, namesOf, key, ROOT } from './lib-seed.mjs';
import * as wiki from './wiki.mjs';

const { facts, byId } = load({ proposals: true });
const checked = facts.filter(f => f.targetId || f.year != null);
const involved = [...new Set(checked.flatMap(f => [f.subjectId, f.targetId]).filter(Boolean))];
const noParen = s => s.replace(/\s*\([^)]*\)\s*$/, '');

const candidates = await wiki.candidates(new Map(involved.map(id => [id, wiki.namesFor(byId.get(id))])));

/** Article title search also covers entities the label search ranks badly. */
const links = (a, b) => Object.entries(a.claims).filter(([, v]) => v.includes(b.id)).map(([p]) => p);
const TIME = {
  'artwork.creation': ['P571', 'P577'], 'building.completed': ['P571', 'P1619', 'P582'], 'event.date': ['P585', 'P580', 'P571', 'P577'],
  founded: ['P571'], inauguration: ['P1619', 'P571', 'P729'], 'construction.start': ['P580', 'P571'], 'person.birth': ['P569'],
  'person.death': ['P570'], publication: ['P577', 'P571'], 'comics.first_appearance': ['P577', 'P571', 'P4584', 'P580'],
};
const yearsOf = (it, props) => props.flatMap(p => (it.claims[p] ?? []).filter(v => v?.year != null).map(v => ({ p, year: v.year, precision: v.precision })));

const nameScore = (it, e) => {
  const mine = new Set(namesOf(e).map(n => key(noParen(n))));
  const theirs = [it.fr, it.en, it.frwiki, it.enwiki, ...it.aliases].filter(Boolean).map(n => key(noParen(n)));
  if ([it.fr, it.en].filter(Boolean).some(n => mine.has(key(noParen(n))))) return 3;
  return theirs.some(n => mine.has(n)) ? 2 : 0;
};
const TYPE_WORDS = {
  painting: /peinture|tableau|toile|painting|fresque|fresco|estampe|print|retable|portrait/i,
  sculpture: /sculpture|statue|monument|buste|relief|installation|sphinx/i,
  'fictional-character': /fiction|personnage|character|super|manga|h[ée]ro/i,
  person: /peintre|sculpteur|architect|auteur|painter|author|artist|dessinat|écriv|writer|ing[ée]nieur|roi|king|français|born|né/i,
  city: /ville|city|capitale|commune|town|municip/i, country: /pays|country|État|state|royaume/i,
  franchise: /série|series|bande dessin|manga|comic|franchise|film|album/i, animal: /esp[èe]ce|species|animal|genre|famille|taxon/i,
  museum: /mus[ée]e|museum|galerie|gallery/i, 'building-or-site': /b[âa]timent|building|monument|tour|tower|pont|bridge|église|church|palais|palace|site|château|castle|temple|mosqu|stade|musée|museum|cathédrale|gratte|maison|house|opéra/i,
};

// Resolve jointly: start from name and type, then favour candidates linked to the neighbours' candidates.
const chosen = new Map();
function score(id, it) {
  const e = byId.get(id);
  let s = nameScore(it, e) * 4 + Math.min(it.sitelinks, 100) / 25;
  if (TYPE_WORDS[e.type]?.test(it.description)) s += 5;
  if (/homonymie|disambiguation|nom de famille|family name|prénom|given name/i.test(it.description)) s -= 20;
  for (const f of checked) {
    const other = f.subjectId === id ? f.targetId : f.targetId === id ? f.subjectId : undefined;
    if (other) {
      const pool = chosen.has(other) ? [chosen.get(other)] : candidates.get(other).map(wiki.item).filter(Boolean);
      if (pool.some(o => o.id !== it.id && (links(it, o).length || links(o, it).length))) s += 15;
    } else if (f.subjectId === id && f.year != null && TIME[f.predicate]) {
      if (yearsOf(it, TIME[f.predicate]).some(y => y.year === f.year)) s += 6;
    }
  }
  return s;
}
for (let pass = 0; pass < 3; pass++) {
  const next = new Map();
  for (const id of involved) {
    const ranked = candidates.get(id).map(wiki.item).filter(Boolean).map(it => [score(id, it), it]).sort((a, b) => b[0] - a[0]);
    if (ranked.length && (nameScore(ranked[0][1], byId.get(id)) > 0 || ranked[0][0] >= 15)) next.set(id, ranked[0][1]);
  }
  chosen.clear(); next.forEach((v, k) => chosen.set(k, v));
  console.error(`resolution pass ${pass + 1}: ${chosen.size}/${involved.length}`);
}

/** Two hops for place relations: a city's country is stated on the city, not on the building. */
const PLACE = ['P131', 'P276', 'P17', 'P361', 'P706', 'P159', 'P195'];
async function placeChain(from, to) {
  let frontier = [from];
  const seen = new Set([from.id]);
  for (let depth = 0; depth < 4 && frontier.length; depth++) {
    const ids = frontier.flatMap(it => PLACE.flatMap(p => it.claims[p] ?? [])).filter(i => !seen.has(i));
    if (ids.includes(to.id)) return depth + 1;
    ids.forEach(i => seen.add(i));
    frontier = await wiki.load(ids);
  }
  return 0;
}

const mentionKeys = e => {
  const names = namesOf(e).map(noParen);
  const it = chosen.get(e.id);
  if (it) names.push(it.fr, it.en, ...it.aliases.slice(0, 6));
  if (e.type === 'person' || e.type === 'political-figure') names.push(...names.filter(Boolean).map(n => n.split(' ').pop()));
  return [...new Set(names.filter(n => n && n.length >= 3).map(key))].filter(k => k.length >= 3);
};
async function mention(a, b) {
  const it = chosen.get(a.id);
  if (!it) return null;
  const wanted = mentionKeys(b);
  for (const [lang, title] of [['fr', it.frwiki], ['en', it.enwiki]]) {
    const text = wiki.article(title, lang);
    for (const sentence of text.split(/(?<=[.!?])\s+|\n+/)) {
      const k = ' ' + key(sentence.replace(/[^\p{L}\p{N}'’]+/gu, ' ')) + ' ';
      if (wanted.some(w => k.includes(' ' + key(w.replace(/[^\p{L}\p{N}'’]+/gu, ' ')) + ' '))) return { lang, title, sentence: sentence.slice(0, 300) };
    }
  }
  return null;
}
async function yearMention(a, year) {
  const it = chosen.get(a.id);
  if (!it) return null;
  for (const [lang, title] of [['fr', it.frwiki], ['en', it.enwiki]]) {
    const text = wiki.article(title, lang);
    const sentence = text.split(/(?<=[.!?])\s+|\n+/).find(s => new RegExp(`(^|\\D)${Math.abs(year)}(\\D|$)`).test(s));
    if (sentence) return { lang, title, sentence: sentence.slice(0, 300) };
  }
  return null;
}

for (const lang of ['fr', 'en']) await wiki.fetchArticles(involved.map(id => chosen.get(id)?.[lang + 'wiki']).filter(Boolean), lang);
console.error('articles fetched');

const results = [];
let done = 0;
for (const f of checked) {
  const s = byId.get(f.subjectId), t = f.targetId ? byId.get(f.targetId) : null;
  const a = chosen.get(f.subjectId), b = t ? chosen.get(f.targetId) : null;
  const r = { row: f.row ?? null, subjectId: f.subjectId, predicate: f.predicate, targetId: f.targetId ?? null, role: f.role ?? null, year: f.year ?? null, subject: display(s), target: t ? display(t) : null, subjectQid: a?.id ?? null, targetQid: b?.id ?? null, status: 'unconfirmed' };
  if (t) {
    const forward = a && b ? links(a, b) : [], back = a && b ? links(b, a) : [];
    if (forward.length || back.length) Object.assign(r, { status: 'wikidata', properties: [...forward, ...back.map(p => '^' + p)] });
    else if (a && b && ['located_in', 'housed_in', 'part_of'].includes(f.predicate) && await placeChain(a, b)) r.status = 'wikidata-chain';
    if (r.status === 'unconfirmed') {
      const m = await mention(s, t), n = m ? null : await mention(t, s);
      if (m || n) Object.assign(r, { status: 'mention', evidence: m ?? n });
    }
  } else if (a) {
    const years = yearsOf(a, TIME[f.predicate] ?? []);
    if (years.some(y => y.year === f.year)) r.status = 'wikidata';
    else {
      r.wikidataYears = [...new Set(years.filter(y => y.precision >= 9).map(y => y.year))];
      const m = await yearMention(s, f.year);
      if (m) Object.assign(r, { status: 'mention', evidence: m });
      if (r.wikidataYears.length) r.status = m ? 'date-differs-but-mentioned' : 'date-differs';
    }
  }
  results.push(r);
  if (++done % 100 === 0) console.error(`checked ${done}/${checked.length}`);
}

const resolved = Object.fromEntries([...chosen].map(([id, it]) => [id, { qid: it.id, fr: it.fr, en: it.en, description: it.description, frwiki: it.frwiki ?? null }]));
const unresolved = involved.filter(id => !chosen.has(id));
fs.writeFileSync(path.join(ROOT, 'game-library/kb-seed/review/verification.json'), JSON.stringify({ resolved, unresolved, results }, null, 1));
const count = results.reduce((m, r) => (m[r.status] = (m[r.status] || 0) + 1, m), {});
console.log({ entities: involved.length, resolved: chosen.size, facts: results.length, ...count, failedRequests: wiki.failures.length });
