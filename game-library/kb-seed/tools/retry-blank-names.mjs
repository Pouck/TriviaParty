// Second pass over noms_propositions.csv: retries the rows still blank, using the entity's type to
// pick the right article instead of giving up on a disambiguation page, then French Wikipedia
// directly (labels that are already French). Only entity names are sent.
// Usage: node retry-blank-names.mjs <noms_propositions.csv> <output.csv>
import fs from 'node:fs';

const [, , input, output] = process.argv;
const UA = 'TriviaPartyNameLookup/1.0';
const sleep = ms => new Promise(r => setTimeout(r, ms));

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
      if (r.status === 429) await sleep(3000 * (attempt + 1));
    } catch { /* retry */ }
    await sleep(700 * (attempt + 1));
  }
  return null;
}
const wiki = (lang, p) => api(`https://${lang}.wikipedia.org/w/api.php`, p);

// English article suffixes that disambiguate, by entity type.
const SUFFIXES = {
  planet: ['(planet)'], deity: ['(mythology)', '(deity)'], painting: ['(painting)'],
  sculpture: ['(sculpture)', '(statue)'], animal: ['(animal)'], 'building-or-site': ['(building)'],
  film: ['(film)'], book: ['(novel)', '(book)'], song: ['(song)'], style: ['(art)', '(style)']
};

async function page(lang, title) {
  const j = await wiki(lang, { action: 'query', titles: title, redirects: '1', prop: 'langlinks|pageprops',
    lllang: 'fr', ppprop: 'disambiguation' });
  const pg = j && Object.values(j.query?.pages ?? {})[0];
  if (!pg || pg.missing !== undefined || pg.pageprops?.disambiguation !== undefined) return null;
  return { title: pg.title, fr: lang === 'fr' ? pg.title : pg.langlinks?.[0]?.['*'] ?? null };
}

const rows = parseCsv(fs.readFileSync(input, 'utf8')).filter(r => r.length > 5);
const header = rows[0];
const idx = Object.fromEntries(header.map((h, i) => [h, i]));
const out = [header.map(esc).join(';')];
let filled = 0;
for (const r of rows.slice(1)) {
  const label = r[idx['libellé actuel']], type = r[idx['type']], remark = r[idx['remarque']];
  const retry = r[idx['confiance']] === 'Aucune' && !/ressemble à un texte/.test(remark) && !/scientifique/.test(remark);
  if (retry) {
    let found = null, how = '';
    for (const s of SUFFIXES[type] ?? []) {
      const p = await page('en', `${label} ${s}`);
      if (p?.fr) { found = p.fr; how = `article en « ${p.title} »`; break; }
      await sleep(300);
    }
    if (!found) {
      const p = await page('fr', label);
      if (p) { found = p.title; how = 'article fr (libellé déjà français)'; }
      await sleep(300);
    }
    if (found) {
      r[idx['titre français (à remplir)']] = found;
      r[idx['remarque']] = (remark ? remark + '; ' : '') + 'deuxième passe : ' + how;
      r[idx['source']] = 'https://fr.wikipedia.org/wiki/' + encodeURIComponent(found.replace(/ /g, '_'));
      r[idx['confiance']] = 'Moyenne';
      filled++;
    }
  }
  out.push(r.map(esc).join(';'));
}
fs.writeFileSync(output, '﻿' + out.join('\r\n'), 'utf8');
console.log('filled', filled);
