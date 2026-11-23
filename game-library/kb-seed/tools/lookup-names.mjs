// Looks up French titles (and original titles for works) on Wikipedia/Wikidata for the
// high-priority rows of noms_a_completer.csv and writes noms_propositions.csv.
// Usage: node lookup-names.mjs <input.csv> <output.csv> [limit]
import fs from 'node:fs';

const [, , input, output, limitArg] = process.argv;
const UA = 'TriviaPartyNameLookup/1.0';
const WORK_TYPES = new Set(['painting', 'sculpture', 'building-or-site', 'film', 'book', 'museum']);

function parseCsv(text) {
  const rows = []; let row = [], field = '', quoted = false;
  text = text.replace(/^﻿/, '');
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (quoted) {
      if (c === '"' && text[i + 1] === '"') { field += '"'; i++; }
      else if (c === '"') quoted = false; else field += c;
    } else if (c === '"') quoted = true;
    else if (c === ';') { row.push(field); field = ''; }
    else if (c === '\n') { row.push(field.replace(/\r$/, '')); rows.push(row); row = []; field = ''; }
    else field += c;
  }
  if (field || row.length) { row.push(field.replace(/\r$/, '')); rows.push(row); }
  return rows;
}
const esc = s => '"' + String(s ?? '').replace(/"/g, '""') + '"';

async function api(base, params) {
  const url = base + '?' + new URLSearchParams({ format: 'json', origin: '*', ...params });
  for (let attempt = 0; attempt < 5; attempt++) {
    try {
      const r = await fetch(url, { headers: { 'User-Agent': UA } });
      if (r.ok) return await r.json();
      if (r.status === 429) await new Promise(x => setTimeout(x, 3000 * (attempt + 1)));
    } catch { /* retry */ }
    await new Promise(r => setTimeout(r, 700 * (attempt + 1)));
  }
  return null;
}
const wp = p => api('https://en.wikipedia.org/w/api.php', p);
const wd = p => api('https://www.wikidata.org/w/api.php', p);

const STOP = new Set(['the','and','des','les','une','pour','dans','avec','sur','par','close','portrait','single']);
const words = t => t.toLowerCase().normalize('NFD').replace(/[̀-ͯ]/g, '').split(/[^a-z0-9]+/).filter(w => w.length >= 4 && !STOP.has(w));
const sharesWords = (label, title) => { const a = words(label), b = new Set(words(title)); return a.length > 0 && a.filter(w => b.has(w)).length / a.length >= 0.5; };
const looksLatin = t => !!t && (/^[A-Z][a-z]+ [a-z]+(us|um|ii|ensis|alis|atus|ata|icus|ica|era)( [a-z]+)?$/.test(t) || /^[A-Z][a-z]+(idae|inae|oidea|iformes|ini|ae)$/.test(t));
const cap = t => t ? t.charAt(0).toUpperCase() + t.slice(1) : t;

async function page(title) {
  const j = await wp({ action: 'query', titles: title, redirects: '1', prop: 'langlinks|pageprops',
    lllang: 'fr', ppprop: 'disambiguation|wikibase_item' });
  const pg = j && Object.values(j.query?.pages ?? {})[0];
  if (!pg || pg.missing !== undefined) return null;
  return {
    title: pg.title,
    fr: pg.langlinks?.[0]?.['*'] ?? null,
    disambiguation: pg.pageprops?.disambiguation !== undefined,
    qid: pg.pageprops?.wikibase_item ?? null,
    redirected: (j.query.redirects ?? []).length > 0
  };
}

async function search(term) {
  const j = await wp({ action: 'query', list: 'search', srsearch: term, srlimit: '1' });
  return j?.query?.search?.[0]?.title ?? null;
}

async function workDetails(qid) {
  const j = await wd({ action: 'wbgetentities', ids: qid, props: 'claims|labels', languages: 'fr|en' });
  const e = j?.entities?.[qid];
  if (!e) return {};
  const claims = e.claims ?? {};
  const title = claims.P1476?.[0]?.mainsnak?.datavalue?.value; // {text, language}
  const langId = claims.P364?.[0]?.mainsnak?.datavalue?.value?.id;
  let language = '';
  if (langId) {
    const l = await wd({ action: 'wbgetentities', ids: langId, props: 'labels', languages: 'fr|en' });
    language = l?.entities?.[langId]?.labels?.fr?.value ?? l?.entities?.[langId]?.labels?.en?.value ?? '';
  }
  return { taxon: claims.P225?.[0]?.mainsnak?.datavalue?.value ?? null, frLabel: e.labels?.fr?.value ?? null, originalTitle: title?.text ?? null, titleLang: title?.language ?? null, language };
}

const rows = parseCsv(fs.readFileSync(input, 'utf8')).filter(r => r.length > 5);
const header = rows[0];
const idx = Object.fromEntries(header.map((h, i) => [h, i]));
let todo = rows.slice(1).filter(r => r[idx['priorité']] === 'Haute');
if (limitArg) todo = todo.slice(0, Number(limitArg));

const out = [[...header, 'source', 'confiance', 'décision'].map(esc).join(';')];
let n = 0;
for (const r of todo) {
  const label = r[idx['libellé actuel']];
  const type = r[idx['type']];
  let remark0 = '';
  const junk = label.length > 45 || /\.(jpe?g|png)$/i.test(label) || label.split(/\s+/).length > 6;
  if (junk) { out.push([...r.slice(0, idx['remarque']), 'libellé qui ressemble à un texte de question ou à un nom de fichier, pas à une entité', '', 'Aucune', ''].map(esc).join(';')); continue; }
  let found = await page(label);
  let how = 'titre exact';
  if (found && found.disambiguation) { found = null; how = 'page d’homonymie'; }
  if (!found) {
    const hit = await search(label);
    if (hit && sharesWords(label, hit)) { const f = await page(hit); if (f && !f.disambiguation) { found = f; how = 'recherche'; } }
    else if (hit) remark0 = 'aucun article correspondant (le plus proche : « ' + hit + ' »)';
  }
  let fr = '', original = '', language = '', source = '', confidence = 'Aucune', remark = how === 'page d’homonymie' ? 'homonymie' : remark0;
  if (found) {
    const wiki = found.fr;
    let details = {};
    if (found.qid) details = await workDetails(found.qid);
    const common = details.frLabel ?? null; // Wikidata: usually the common name (Wikipedia titles animals by Latin name)
    const latin = t => !!t && (looksLatin(t) || (details.taxon && details.taxon.toLowerCase() === t.toLowerCase()));
    let pick = common ?? wiki ?? '';
    if (latin(pick) && wiki && !latin(wiki)) pick = wiki; // vernacular Wikipedia title beats a Latin Wikidata label
    if (latin(pick)) { remark = (remark ? remark + '; ' : '') + 'seulement un nom scientifique : ' + pick; pick = ''; }
    fr = cap(pick);
    if (fr && common && wiki && fr.toLowerCase() !== wiki.toLowerCase()) remark = (remark ? remark + '; ' : '') + 'titre Wikipédia : ' + wiki;
    if (fr) source = 'https://fr.wikipedia.org/wiki/' + encodeURIComponent(fr.replace(/ /g, '_'));
    else if (found.qid) source = 'https://www.wikidata.org/wiki/' + found.qid;
    confidence = !fr ? 'Aucune' : (how !== 'titre exact' ? 'Faible' : (common && wiki && common.toLowerCase() === wiki.toLowerCase() ? 'Haute' : 'Moyenne'));
    if (WORK_TYPES.has(type) && details.originalTitle && details.titleLang && details.titleLang !== 'fr'
        && details.originalTitle.toLowerCase() !== fr.toLowerCase()) {
      original = details.originalTitle; language = details.language || details.titleLang;
    }
    if (found.title.toLowerCase() !== label.toLowerCase()) remark = (remark ? remark + '; ' : '') + 'article « ' + found.title + ' »';
    if (fr && fr.toLowerCase() === label.toLowerCase()) remark = (remark ? remark + '; ' : '') + 'identique au libellé';
  }
  const rest = [...r];
  rest[idx['titre français (à remplir)']] = fr;
  rest[idx['titre original (si œuvre étrangère)']] = original;
  rest[idx['langue d’origine']] = language;
  rest[idx['remarque']] = remark;
  out.push([...rest, source, confidence, ''].map(esc).join(';'));
  if (++n % 25 === 0) console.log(n + '/' + todo.length);
  await new Promise(r => setTimeout(r, 300));
}
fs.writeFileSync(output, '﻿' + out.join('\r\n'), 'utf8');
console.log('done', n);
