// Finds the facts works are missing (creator, date, museum, city, country) on Wikidata, for the
// review file review/completion.json. Nothing is added to the lab. Usage: node complete.mjs
import fs from 'node:fs';
import path from 'node:path';
import { load, display, namesOf, key, ROOT } from './lib-seed.mjs';
import * as wiki from './wiki.mjs';

const { entities, facts, byId } = load({ proposals: true });
const TYPES = new Set(['painting', 'sculpture', 'building-or-site', 'museum']);
const works = entities.filter(e => TYPES.has(e.type));
const noParen = s => s.replace(/\s*\([^)]*\)\s*$/, '');
const verification = JSON.parse(fs.readFileSync(path.join(ROOT, 'game-library/kb-seed/review/verification.json'), 'utf8'));

const DESCRIPTION = {
  painting: /peinture|tableau|toile|painting|fresque|fresco|estampe|print|retable|altarpiece|portrait|work/i,
  sculpture: /sculpture|statue|monument|buste|relief|installation|sphinx|memorial|figur|armée|army|work|œuvre/i,
  'building-or-site': /b[âa]timent|building|monument|tour|tower|pont|bridge|[ée]glise|church|palais|palace|site|ch[âa]teau|castle|temple|mosqu|stade|stadium|mus[ée]e|museum|cath[ée]drale|gratte|skyscraper|maison|house|op[ée]ra|basili|mausol|arc|muraille|wall|amphith|th[ée][âa]tre|library|biblioth|hall|centre|center|station|h[ôo]tel|pyramid|parlement|parliament|philharmoni|fort|dam|barrage|observat/i,
  museum: /mus[ée]e|museum|galerie|gallery|collection|institut/i,
};
const knownCreators = id => facts.filter(f => f.subjectId === id && (f.predicate === 'created_by' || f.predicate === 'subject_creator'))
  .flatMap(f => f.targetId ? namesOf(byId.get(f.targetId)) : [f.value]).filter(Boolean)
  .map(n => key(noParen(n)).split(' ').pop());

const found = await wiki.candidates(new Map(works.map(e => [e.id, wiki.namesFor(e)])));
await wiki.load([...found.values()].flat().flatMap(id => { const c = wiki.item(id)?.claims ?? {}; return ['P170', 'P84', 'P287', 'P195', 'P276', 'P131', 'P17'].flatMap(p => c[p] ?? []); }));
const out = [];
let done = 0;
for (const e of works) {
  const fixed = verification.resolved[e.id]?.qid;
  const items = await wiki.load([...new Set([fixed, ...found.get(e.id)].filter(Boolean))]);
  const creators = knownCreators(e.id);
  const ranked = items.map(it => {
    const mine = new Set(namesOf(e).map(n => key(noParen(n))));
    const exact = [it.fr, it.en, it.frwiki, it.enwiki].filter(Boolean).some(n => mine.has(key(noParen(n))));
    const alias = it.aliases.some(a => mine.has(key(noParen(a))));
    const typed = DESCRIPTION[e.type].test(it.description) && !/homonymie|disambiguation|film|album|chanson|song|roman|novel/i.test(it.description);
    const by = [...(it.claims.P170 ?? []), ...(it.claims.P84 ?? [])].map(wiki.item).filter(Boolean);
    const creatorMatch = by.some(c => [c.fr, c.en].filter(Boolean).some(n => creators.includes(key(n).split(' ').pop())));
    const score = (exact ? 12 : alias ? 8 : 0) + (typed ? 8 : -10) + (creatorMatch ? 20 : 0) + (it.id === fixed ? 6 : 0) + Math.min(it.sitelinks, 150) / 10;
    return { it, exact, alias, typed, creatorMatch, score };
  }).sort((a, b) => b.score - a.score);
  const best = ranked[0];
  if (++done % 25 === 0) console.error(`${done}/${works.length}`);
  if (!best || !best.typed || !(best.exact || best.alias || best.creatorMatch)) { out.push({ id: e.id, name: display(e), type: e.type, confidence: 'none' }); continue; }
  const confidence = best.creatorMatch || (best.exact && best.score - (ranked[1]?.score ?? -99) >= 6) ? 'high' : 'check';
  const c = best.it.claims;
  const refs = async ids => (await wiki.load([...new Set(ids ?? [])])).map(i => ({ qid: i.id, fr: i.fr, en: i.en, description: i.description }));
  const years = [...(c.P571 ?? []), ...(c.P1619 ?? [])].filter(v => v?.year != null && v.precision >= 9);
  out.push({
    id: e.id, name: display(e), type: e.type, confidence, qid: best.it.id, wikidata: best.it.fr ?? best.it.en, description: best.it.description, frwiki: best.it.frwiki ?? null,
    creators: await refs(e.type === 'building-or-site' || e.type === 'museum' ? [...(c.P84 ?? []), ...(c.P287 ?? [])] : c.P170),
    inception: [...new Set((c.P571 ?? []).filter(v => v?.precision >= 9).map(v => v.year))],
    opening: [...new Set((c.P1619 ?? []).filter(v => v?.precision >= 9).map(v => v.year))],
    anyYear: years.length > 0,
    collection: await refs(c.P195), location: await refs(c.P276), admin: await refs(c.P131), country: await refs(c.P17),
  });
}
fs.writeFileSync(path.join(ROOT, 'game-library/kb-seed/review/completion.json'), JSON.stringify(out, null, 1));
console.log(out.reduce((m, r) => (m[`${r.type} ${r.confidence}`] = (m[`${r.type} ${r.confidence}`] || 0) + 1, m), {}), 'failedRequests', wiki.failures.length);
