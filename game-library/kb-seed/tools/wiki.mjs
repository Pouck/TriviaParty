// Small cached, polite client for Wikidata and Wikipedia: requests are batched, spaced out, and
// wait as long as the server asks. Only entity names and public ids are sent.
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';

const UA = 'KnowledgeAudit/1.0';
// One file per request: a single cache file outgrows the largest string Node can write.
const CACHE = process.env.KB_CACHE || path.join(os.tmpdir(), 'kb-wiki-cache');
fs.mkdirSync(CACHE, { recursive: true });
const cacheFile = key => path.join(CACHE, crypto.createHash('sha1').update(key).digest('hex') + '.json');
const sleep = ms => new Promise(r => setTimeout(r, ms));
export const failures = [];
const last = {};
const GAP = 1500;

async function get(base, params, { post = false } = {}) {
  const body = new URLSearchParams({ format: 'json', ...params }).toString();
  const key = base + '?' + body;
  const file = cacheFile(key);
  if (fs.existsSync(file)) return JSON.parse(fs.readFileSync(file, 'utf8'));
  const host = new URL(base).host;
  for (let attempt = 0; attempt < 6; attempt++) {
    await sleep(Math.max(0, (last[host] ?? 0) + GAP - Date.now()));
    try {
      const r = await fetch(post ? base : key, {
        method: post ? 'POST' : 'GET', body: post ? body : undefined,
        headers: { 'User-Agent': UA, Accept: 'application/json', ...(post && { 'Content-Type': 'application/x-www-form-urlencoded' }) },
        signal: AbortSignal.timeout(90000),
      });
      last[host] = Date.now();
      if (r.ok) {
        const j = await r.json();
        if (!j.error) { fs.writeFileSync(file, JSON.stringify(j)); return j; }
      } else if (r.status === 429 || r.status === 503) {
        const wait = Number(r.headers.get('retry-after')) || 30;
        console.error(`${host} asks to wait ${wait}s`);
        await sleep((wait + 2) * 1000);
        continue;
      }
    } catch { last[host] = Date.now(); }
    await sleep(2000 * (attempt + 1));
  }
  failures.push(key.slice(0, 200));
  return null;
}
const WD = 'https://www.wikidata.org/w/api.php';
const WP = lang => `https://${lang}.wikipedia.org/w/api.php`;
const chunks = (list, n) => Array.from({ length: Math.ceil(list.length / n) }, (_, i) => list.slice(i * n, (i + 1) * n));

/** Items whose French or English label or alias is exactly one of [names]: name -> item ids. */
export async function byLabel(names) {
  const found = new Map(names.map(n => [n, []]));
  for (const batch of chunks([...new Set(names)].sort(), 60)) {
    const literal = (n, lang) => `"${n.replace(/\\/g, '\\\\').replace(/"/g, '\\"')}"@${lang}`;
    const values = batch.flatMap(n => ['fr', 'en', 'mul'].map(l => literal(n, l))).join(' ');
    const query = `SELECT DISTINCT ?l ?item ?n WHERE { VALUES ?l { ${values} } ?item rdfs:label|skos:altLabel ?l ; wikibase:sitelinks ?n . FILTER(?n > 0) }`;
    const j = await get('https://query.wikidata.org/sparql', { query }, { post: true });
    const rows = (j?.results?.bindings ?? []).sort((a, b) => Number(b.n.value) - Number(a.n.value));
    for (const r of rows) {
      const list = found.get(r.l.value), id = r.item.value.split('/').pop();
      if (list && id.startsWith('Q') && list.length < 8 && !list.includes(id)) list.push(id);
    }
  }
  return found;
}

/** Items of the Wikipedia articles titled like [names] (redirects followed): name -> item id. */
export async function byTitle(names, lang) {
  const found = new Map();
  for (const batch of chunks([...new Set(names)].filter(n => !/[|#<>[\]{}]/.test(n)).sort(), 40)) {
    const j = await get(WP(lang), { action: 'query', titles: batch.join('|'), redirects: '1', prop: 'pageprops', ppprop: 'wikibase_item|disambiguation' });
    const q = j?.query ?? {};
    const step = (list, n) => list?.find(x => x.from === n)?.to ?? n;
    for (const name of batch) {
      const title = step(q.redirects, step(q.normalized, name));
      const page = Object.values(q.pages ?? {}).find(p => p.title === title);
      if (page?.pageprops?.wikibase_item && !('disambiguation' in page.pageprops)) found.set(name, page.pageprops.wikibase_item);
    }
  }
  return found;
}

/** Full text search, one request per name: only for names nothing else finds. */
export async function search(text, lang, limit = 5) {
  const j = await get(WP(lang), { action: 'query', generator: 'search', gsrsearch: text, gsrlimit: String(limit), prop: 'pageprops', ppprop: 'wikibase_item' });
  return Object.values(j?.query?.pages ?? {}).sort((a, b) => a.index - b.index).map(p => p.pageprops?.wikibase_item).filter(Boolean);
}

const items = {};
/** Compact item: labels, aliases, descriptions, article titles and item/time claims. */
export async function load(ids) {
  const need = [...new Set(ids)].filter(i => i && !items[i]).sort();
  for (const batch of chunks(need, 50)) {
    const j = await get(WD, { action: 'wbgetentities', ids: batch.join('|'), props: 'labels|aliases|descriptions|sitelinks|claims', languages: 'fr|en|mul', sitefilter: 'frwiki|enwiki' });
    for (const [id, e] of Object.entries(j?.entities ?? {})) {
      const claims = {};
      for (const [p, list] of Object.entries(e.claims ?? {})) {
        const live = list.filter(c => c.rank !== 'deprecated');
        const preferred = live.filter(c => c.rank === 'preferred');
        claims[p] = (preferred.length && ['P571', 'P577', 'P1619'].includes(p) ? preferred : live).map(c => {
          const v = c.mainsnak.datavalue?.value;
          if (v?.id) return v.id;
          if (v?.time) return { year: Number(v.time.match(/^[+-]\d+/)[0]), precision: v.precision };
          return null;
        }).filter(v => v !== null);
      }
      items[id] = {
        id,
        fr: e.labels?.fr?.value ?? e.labels?.mul?.value, en: e.labels?.en?.value ?? e.labels?.mul?.value,
        description: e.descriptions?.fr?.value ?? e.descriptions?.en?.value ?? '',
        aliases: [...(e.aliases?.fr ?? []), ...(e.aliases?.en ?? []), ...(e.aliases?.mul ?? [])].map(a => a.value),
        frwiki: e.sitelinks?.frwiki?.title, enwiki: e.sitelinks?.enwiki?.title,
        sitelinks: Object.keys(e.sitelinks ?? {}).length, claims,
      };
    }
  }
  return ids.map(i => items[i]).filter(Boolean);
}
export const item = id => items[id];

/** Candidate items for each entry of [wanted] (id -> list of names, best first). */
export async function candidates(wanted) {
  const all = [...wanted.values()].flat();
  const labels = await byLabel(all);
  console.error('label match done');
  const fr = await byTitle(all, 'fr'), en = await byTitle(all, 'en');
  console.error('title match done');
  const result = new Map();
  for (const [id, names] of wanted) {
    const found = names.flatMap(n => [fr.get(n), en.get(n), ...(labels.get(n) ?? [])]).filter(Boolean);
    if (!found.length) found.push(...await search(names[0], 'fr'), ...await search(names[0], 'en'));
    result.set(id, [...new Set(found)]);
  }
  await load([...result.values()].flat());
  return result;
}

const texts = {};
/** Fetches the wikitext of many articles at once; read them with [article]. */
export async function fetchArticles(titles, lang) {
  for (const batch of chunks([...new Set(titles)].filter(t => t && texts[lang + ':' + t] === undefined).sort(), 15)) {
    let more = {};
    do {
      const j = await get(WP(lang), { action: 'query', titles: batch.join('|'), prop: 'revisions', rvprop: 'content', rvslots: 'main', ...more });
      for (const p of Object.values(j?.query?.pages ?? {})) {
        const wikitext = p.revisions?.[0]?.slots?.main?.['*'];
        if (wikitext) texts[lang + ':' + p.title] = plain(wikitext);
      }
      more = j?.continue;
    } while (more);
  }
}
const plain = w => w.replace(/<ref[^>]*\/>|<ref[\s\S]*?<\/ref>|<!--[\s\S]*?-->/g, '')
  .replace(/\[\[(?:Fichier|File|Image|Catégorie|Category):[^\]]*\]\]/g, '')
  .replace(/\[\[(?:[^\]|]*\|)?([^\]|]*)\]\]/g, '$1').replace(/'{2,}/g, '').replace(/&nbsp;| /g, ' ');
export const article = (title, lang) => texts[lang + ':' + title] ?? '';

/** Spellings worth trying for an entity, French display name first. */
export function namesFor(e) {
  const base = [e.labelFr || e.label, e.label, e.originalTitle].filter(Boolean).map(n => n.replace(/\s*\([^)]*\)\s*$/, ''));
  const bare = base.map(n => n.replace(/^(?:(?:Le|La|Les|Un|Une)\s+|L['’])/i, ''));
  const cased = [...base, ...bare].flatMap(n => [n, n.charAt(0).toUpperCase() + n.slice(1), n.charAt(0).toLowerCase() + n.slice(1)]);
  return [...new Set(cased.flatMap(n => [n, n.replace(/’/g, "'")]))];
}
