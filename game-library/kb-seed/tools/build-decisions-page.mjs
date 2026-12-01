// Builds the standalone decision page for the verification round: open choices, the relation and
// completion proposals, and the overlay corrections not yet committed (compared with HEAD).
// Usage: node build-decisions-page.mjs <output.html>
import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { load, seedFile, display, ROOT } from './lib-seed.mjs';

const REVIEW = path.join(ROOT, 'game-library/kb-seed/review');
function csv(file) {
  const text = fs.readFileSync(path.join(REVIEW, file), 'utf8').replace(/^﻿/, '');
  const rows = [[]];
  let cell = '', quoted = false;
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (quoted) { if (c !== '"') cell += c; else if (text[i + 1] === '"') { cell += '"'; i++; } else quoted = false; }
    else if (c === '"') quoted = true;
    else if (c === ';') { rows.at(-1).push(cell); cell = ''; }
    else if (c === '\n') { rows.at(-1).push(cell); cell = ''; rows.push([]); }
    else if (c !== '\r') cell += c;
  }
  if (cell || rows.at(-1).length) rows.at(-1).push(cell);
  const [head, ...body] = rows.filter(r => r.length);
  return body.map(r => Object.fromEntries(head.map((h, i) => [h, r[i] ?? ''])));
}

const { entities, byId, extracted } = load({ proposals: true });
const raw = new Map([...seedFile('entities.json'), ...seedFile('entities_extra.json')].map(e => [e.id, e]));
const name = id => { const e = byId.get(id) ?? raw.get(id); return e ? display(e) : id; };
const earlier = new Map(csv('revue_relations_decisions.csv').filter(r => r['commentaire']).map(r => [r['clé'], r['commentaire']]));

// A title alone does not say what a row is about, so each card names the types.
const TYPES = {
  painting: 'tableau', sculpture: 'sculpture', 'building-or-site': 'édifice ou site', museum: 'musée', person: 'personne',
  'fictional-character': 'personnage de fiction', 'fictional-character-pair': 'duo de fiction', 'fictional-group': 'groupe de fiction',
  franchise: 'série ou univers', city: 'ville', country: 'pays', region: 'région', place: 'lieu', landscape: 'paysage', river: 'cours d’eau',
  animal: 'animal', 'art-style': 'style', civilization: 'civilisation', organization: 'organisation', event: 'événement', book: 'livre',
  song: 'chanson', document: 'document', speech: 'discours', invention: 'invention', 'question-anchor': 'type non défini',
};
const mergedInto = new Map(seedFile('merged.json').map(m => [m.from, m.into]));
const kind = id => { const t = byId.get(mergedInto.get(id) ?? id)?.type; return t ? TYPES[t] ?? t : ''; };

// Options per open item; the first one is the recommendation.
const REJECTED = {
  r67: ['Remplacer par : créé par Gege Akutami', 'Rejeter sans remplacement', 'Garder la ligne'],
  r106: ['Rejeter (« situé à Rome » déjà ajouté)', 'Garder la ligne'],
  r176: ['Rejeter (« situé à Pékin » déjà ajouté)', 'Garder la ligne'],
  r466: ['Remplacer par : fondée en 1670', 'Rejeter sans remplacement', 'Garder la ligne'],
  r490: ['Remplacer par : président du gouvernement provisoire', 'Remplacer par : secrétaire du Comité', 'Rejeter sans remplacement', 'Garder la ligne'],
  r550: ['Remplacer par une relation « ville sur un fleuve »', 'Rejeter sans remplacement', 'Garder la ligne'],
};
const TWO = ['Ajouter les deux', 'En ajouter un seul (préciser)', 'Ne pas ajouter'];
const SKIP = ['Ne pas ajouter', 'Ajouter'];
const CHOICES = {
  'golden-gate-bridge-building-or-site|created_by': ['Ajouter Joseph Strauss', 'Ne pas ajouter'],
  'parthenon|created_by': TWO, 'hagia-sophia|created_by': TWO, 'palace-of-westminster|created_by': TWO,
  'taj-mahal|created_by': ['Ajouter Ahmad Lahauri', 'Ajouter Ustad Isa', 'Ne pas ajouter'],
  'cn-tower|created_by': SKIP, 'oresund-bridge|created_by': SKIP, 'forbidden-city-building-or-site|created_by': SKIP,
  'borobudur|created_by': SKIP, 'tokyo-skytree|created_by': SKIP, 'oriental-pearl-tower|created_by': SKIP,
  'the-concert|housed_in': ['Ne pas ajouter', 'Ajouter, en signalant le vol'],
  'the-veiled-virgin|housed_in': ['Ajouter le Couvent de la Présentation', 'Ne pas ajouter'],
  'le-baiser|housed_in': ['Ajouter le Musée Rodin (marbre original)', 'Ne pas ajouter'],
  'salvator-mundi|housed_in': SKIP,
  'oresund-bridge|located_in': ['Ajouter les deux pays', 'Ne pas ajouter'],
};
const ROW = ['Accepter', 'Rejeter', 'Modifier', 'À discuter'];

const relations = csv('relations_verification.csv');
const completion = csv('completion_proposals.csv');
const relItem = (r, options, recommended) => ({
  k: r['clé'], s: r['sujet'], p: r['relation'], t: r['cible / année'], role: r['rôle'], why: r['raison'], url: r['source'],
  // Article sentences keep some wiki markup; a rejected row has no sentence that supports it.
  ev: r['verdict'] === 'rejeter' ? '' : r['phrase'].replace(/<[^>]*>|\{\{|\}\}/g, ' ').replace(/^[\s|*#:=]+/, '').replace(/\s+/g, ' ').trim(),
  st: kind(extracted.relations[+r['clé'].slice(1)].subjectId), tt: kind(extracted.relations[+r['clé'].slice(1)].targetId),
  before: earlier.get(r['clé']) ?? '', options, recommended,
});
const compItem = (r, options, recommended) => ({
  k: r['clé'], s: r['sujet'], p: r['relation'], t: r['cible / année'], why: r['raison'], url: r['source'], st: kind(r['id']), tt: kind(r['cible déjà connue']),
  fresh: !r['cible déjà connue'] && r['relation'] !== 'artwork.creation', options, recommended,
});
const rejected = relations.filter(r => r['verdict'] === 'rejeter').map(r => {
  if (!REJECTED[r['clé']]) throw new Error('no options for ' + r['clé']);
  return relItem(r, REJECTED[r['clé']], true);
});
const unsure = relations.filter(r => r['verdict'] === 'à confirmer').map(r => relItem(r, ROW, true));
const confirmed = relations.filter(r => r['verdict'] === 'confirmé').map(r => relItem(r, ROW.slice(1), false));
const choices = completion.filter(r => r['verdict'] === 'à choisir').map(r => {
  const options = CHOICES[r['id'] + '|' + r['relation']];
  if (!options) throw new Error('no options for ' + r['id'] + ' ' + r['relation']);
  return compItem(r, options, true);
});
const proposed = completion.filter(r => r['verdict'] === 'proposé').map(r => compItem(r, ROW.slice(1), false));

const general = [
  { k: 'g-captain', s: 'Captain Marvel dans le jeu classique', why: 'La question « heros-marvel-captain-marvel » montre deux héros différents sous une seule réponse : Carol Danvers (Marvel) et Shazam (DC). La base expérimentale les sépare ; le jeu classique n’a pas été touché. Le corriger demande de lever la règle « ne jamais modifier la banque classique ».',
    options: ['Retirer l’image de Shazam, dans un changement séparé sur main', 'Faire deux questions distinctes, sur main', 'Laisser tel quel'], recommended: true },
  { k: 'g-gizeh', s: 'Modélisation de Gizeh', why: 'La ville et les pyramides sont deux choses différentes. Proposition : Grande pyramide de Khéops → fait partie des Pyramides de Gizeh → situées à Gizeh → en Égypte.',
    options: ['Garder la ville et les pyramides distinctes, et les relier', 'Fusionner en une seule entité', 'Autre (préciser)'], recommended: true },
  { k: 'g-commit', s: 'Enregistrer ce tour de travail (commit)', why: 'Commit sur la branche locale feature/knowledge-base, sans push.',
    options: ['Faire le commit', 'Attendre l’application de mes décisions', 'Pas de commit'], recommended: true },
];
const MERGE = ['Approuver, sauf les lignes marquées', 'Je veux d’abord finir de les revoir', 'Ne pas fusionner pour l’instant'];
const groupRel = { k: 'g-relations', s: `Fusionner les ${confirmed.length} relations confirmées`, why: 'La vérification porte sur l’exactitude, pas sur l’intérêt pour le jeu. Les relations qui correspondaient directement à Wikidata n’ont pas été relues une à une. Les nouvelles entités nécessaires seraient créées avec elles ; les alias proposés ne sont pas concernés.', options: MERGE, recommended: false };
const groupComp = { k: 'g-completion', s: `Ajouter les ${proposed.length} faits manquants proposés`, why: 'Créateurs, collections, lieux et années, d’après Wikidata surtout. Une « nouvelle cible » créerait une entité. Les années ne produisent pas encore de questions.', options: MERGE, recommended: false };

// Overlay rows that differ from the last commit.
const head = file => { try { return JSON.parse(execFileSync('git', ['show', `HEAD:app/src/main/assets/kb-seed/${file}`], { cwd: ROOT, encoding: 'utf8', stdio: ['ignore', 'pipe', 'ignore'], maxBuffer: 1e8 })); } catch { return []; } };
const added = file => { const old = new Set(head(file).map(x => JSON.stringify(x))); return seedFile(file).filter(x => !old.has(JSON.stringify(x))); };
const fact = f => `${name(f.subjectId)} → ${f.predicate} → ${f.targetId ? name(f.targetId) : f.value ?? f.year}`;
const applied = [];
const note = (k, kind, text) => applied.push({ k: 'x-' + k, kind, s: text, options: ['Annuler', 'Modifier', 'À discuter'] });
for (const m of added('merged.json')) note('merge-' + m.from, 'Doublon fusionné', `${name(m.from)} (${m.from}) → ${name(m.into)} (${m.into})`);
added('facts_removed.json').forEach((f, i) => note('del-' + i, 'Fait retiré', fact(f)));
for (const id of added('dropped.json')) note('drop-' + id, 'Entité retirée', `${name(id)} (${id})`);
for (const e of added('entities_extra.json')) note('ent-' + e.id, 'Entité ajoutée', `${e.label} (${e.type})`);
added('facts_extra.json').forEach((f, i) => note('add-' + i, 'Fait ajouté', fact(f)));
for (const m of added('media_subjects.json')) note('media-' + m.path, 'Image réattribuée', `${m.path} → ${name(m.subjectId)}`);
const oldNames = new Map(head('names.json').map(n => [n.id, n]));
for (const n of seedFile('names.json')) {
  const o = oldNames.get(n.id) ?? {};
  const fresh = field => (n[field] ?? []).filter(a => !(o[field] ?? []).includes(a));
  const who = name(n.id);
  if (fresh('removeAliases').length) note('unalias-' + n.id, 'Réponse acceptée retirée', `${who} : ${fresh('removeAliases').join(' | ')}`);
  if (fresh('aliases').length) note('alias-' + n.id, 'Réponse acceptée ajoutée', `${who} : ${fresh('aliases').join(' | ')}`);
  const changed = [['labelFr', 'nom'], ['type', 'type'], ['article', 'article']].filter(([f]) => n[f] && n[f] !== o[f]).map(([f, l]) => `${l} = ${n[f]}`);
  if (changed.length) note('name-' + n.id, 'Nom ou type modifié', `${who} (${n.id}) : ${changed.join(', ')}`);
}

const sections = [
  { id: 'general', title: 'Décisions générales', open: true, need: true, items: [groupRel, groupComp, ...general] },
  { id: 'rejected', title: 'Relations à rejeter', open: true, need: true, items: rejected },
  { id: 'unsure', title: 'Relations non confirmées en ligne (je les crois correctes)', open: true, need: true, items: unsure },
  { id: 'choices', title: 'Faits manquants : choix à faire', open: true, need: true, items: choices },
  { id: 'confirmed', title: 'Relations confirmées : marquer seulement les exceptions', open: false, items: confirmed },
  { id: 'proposed', title: 'Faits manquants proposés : marquer seulement les exceptions', open: false, items: proposed },
  { id: 'applied', title: 'Corrections déjà appliquées : marquer seulement ce qu’il faut revoir', open: false, items: applied },
];

const html = String.raw`<!doctype html>
<html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Décisions de vérification</title>
<style>
:root{--bg:#f6f6f3;--card:#fff;--ink:#1d1d1b;--mute:#6b6b66;--line:#dcdcd5;--accent:#1f6f5c;--warn:#a65a00}
@media(prefers-color-scheme:dark){:root{--bg:#161614;--card:#201f1d;--ink:#ecebe6;--mute:#a09f98;--line:#37362f;--accent:#58c0a4;--warn:#e0a050}}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font:15px/1.45 system-ui,sans-serif;padding:0 16px 80px}
header,main{max-width:900px;margin:0 auto}header{position:sticky;top:0;background:var(--bg);padding:12px 0;border-bottom:1px solid var(--line);z-index:5}
h1{font-size:18px;margin:0 0 8px}.bar{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
button,input,select{font:inherit;padding:6px 8px;border:1px solid var(--line);border-radius:6px;background:var(--card);color:var(--ink)}
button{cursor:pointer}button.primary{background:var(--accent);color:#fff;border-color:var(--accent)}.count,.help{color:var(--mute);font-size:13px}
details{margin-top:18px}summary{cursor:pointer;font-weight:650;font-size:16px}
.card{background:var(--card);border:1px solid var(--line);border-radius:8px;padding:10px 12px;margin:10px 0}
.card.todo{border-left:4px solid var(--warn)}.card.done{border-left:4px solid var(--accent)}
.line{display:flex;flex-wrap:wrap;gap:4px 8px;align-items:baseline}.s,.t{font-weight:650;overflow-wrap:anywhere}
.pred{font-family:ui-monospace,monospace;font-size:13px;background:var(--bg);border:1px solid var(--line);padding:0 6px;border-radius:4px}
.tag{font-size:12px;padding:1px 7px;border-radius:10px;border:1px solid var(--line);color:var(--mute)}.tag.w{color:var(--warn);border-color:var(--warn)}
.ev{margin-top:6px;font-size:13px;color:var(--mute);overflow-wrap:anywhere}.ev a{color:var(--accent)}.before{margin-top:6px;font-size:13px;color:var(--warn)}
.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(240px,1fr));gap:8px;margin-top:8px}
label{display:block;font-size:12px;color:var(--mute)}label input,label select{display:block;width:100%;margin-top:2px;font-size:14px;background:var(--bg)}
</style></head><body>
<header><h1>Décisions de vérification <span class="count" id="count"></span></h1>
<div class="bar"><input id="q" type="search" placeholder="Rechercher…" aria-label="Rechercher">
<button id="rec">Appliquer les recommandations</button>
<button class="primary" id="export">Exporter en CSV</button>
<button id="reset">Tout effacer</button></div></header>
<main><p class="help">Les quatre premières sections demandent une réponse ; les trois dernières seulement si une ligne pose problème. « Appliquer les recommandations » ne remplit que les relations et les faits des sections 2 à 4 encore vides : les décisions générales restent à choisir une à une. Le travail est gardé dans ce navigateur ; exporte le CSV à la fin.</p>
<div id="list"></div></main>
<script>
const SECTIONS=${JSON.stringify(sections).replace(/</g, '\\u003c')};
const KEY='kb-decisions-v1';let state={};try{state=JSON.parse(localStorage.getItem(KEY)||'{}')}catch(e){}
const save=()=>{try{localStorage.setItem(KEY,JSON.stringify(state))}catch(e){}};
const $=id=>document.getElementById(id);const esc=s=>String(s??'').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/"/g,'&quot;');
const get=k=>state[k]||{decision:'',comment:''};
const ALL={};SECTIONS.forEach(s=>s.items.forEach(r=>ALL[r.k]={r:r,s:s}));
const NEED=SECTIONS.filter(s=>s.need).flatMap(s=>s.items);
const PAGE=60;const shown={};
const tg=(t,c)=>'<span class="tag '+(c||'')+'">'+esc(t)+'</span>';
function card(r,s){const v=get(r.k);
let top='<span class="s">'+esc(r.s)+'</span>';
if(r.p)top+=(r.st?tg(r.st):'')+'<span>→</span><span class="pred">'+esc(r.p)+'</span><span>→</span><span class="t">'+esc(r.t)+'</span>'+(r.tt?tg(r.tt):'');
if(r.role)top+=tg('rôle : '+r.role);if(r.fresh)top+=tg('nouvelle cible','w');if(r.kind)top=tg(r.kind)+top;if(/^[rc]\d/.test(r.k))top+=tg(r.k);
let more='';if(r.why&&r.why!=='Wikidata')more+='<div class="ev">'+esc(r.why)+'</div>';
if(r.ev||r.url)more+='<div class="ev">'+(r.ev?'« '+esc(r.ev)+' » ':'')+(r.url?'<a href="'+esc(r.url)+'" target="_blank" rel="noopener">source</a>':'')+'</div>';
if(r.before)more+='<div class="before">Ton commentaire précédent : '+esc(r.before)+'</div>';
const options=r.options.map((o,i)=>'<option value="'+esc(o)+'"'+(v.decision===o?' selected':'')+'>'+esc(o)+(r.recommended&&i===0?' (recommandé)':'')+'</option>').join('');
const blank=s.need?'— à décider —':'— rien à signaler —';
return '<section class="card '+(v.decision?'done':s.need?'todo':'')+'" data-k="'+esc(r.k)+'"><div class="line">'+top+'</div>'+more+'<div class="grid"><label>Décision<select data-f="decision"><option value="">'+blank+'</option>'+options+'</select></label><label>Commentaire<input data-f="comment" value="'+esc(v.comment)+'"></label></div></section>'}
const matches=r=>{const q=$('q').value.trim().toLowerCase();return !q||(JSON.stringify(r)+' '+get(r.k).comment).toLowerCase().includes(q)};
function body(s){const rows=s.items.filter(matches);const part=rows.slice(0,shown[s.id]||PAGE);
return (part.map(r=>card(r,s)).join('')||'<p class="help">Aucune ligne.</p>')+(rows.length>part.length?'<p><button data-more="'+s.id+'">Afficher plus ('+(rows.length-part.length)+' restantes)</button></p>':'')}
function counts(){const done=NEED.filter(r=>get(r.k).decision).length;$('count').textContent=done+' / '+NEED.length+' décisions prises';
SECTIONS.forEach((s,i)=>{const n=s.items.filter(r=>get(r.k).decision||get(r.k).comment).length;$('sum-'+s.id).textContent=(i+1)+'. '+s.title+' ('+n+' / '+s.items.length+')'})}
function render(){const searching=!!$('q').value.trim();
SECTIONS.forEach(s=>{const d=$('sec-'+s.id);if(searching)d.open=s.items.some(matches);$('body-'+s.id).innerHTML=d.open?body(s):''});counts()}
$('list').innerHTML=SECTIONS.map(s=>'<details id="sec-'+s.id+'"'+(s.open?' open':'')+'><summary id="sum-'+s.id+'"></summary><div id="body-'+s.id+'"></div></details>').join('');
SECTIONS.forEach(s=>$('sec-'+s.id).addEventListener('toggle',()=>{$('body-'+s.id).innerHTML=$('sec-'+s.id).open?body(s):''}));
$('list').addEventListener('input',e=>{const t=e.target,f=t.dataset.f;if(!f)return;const c=t.closest('.card');const k=c.dataset.k;
state[k]=Object.assign({},get(k),{[f]:t.value});save();c.className='card '+(state[k].decision?'done':ALL[k].s.need?'todo':'');counts()});
$('list').addEventListener('click',e=>{const id=e.target.dataset.more;if(!id)return;shown[id]=(shown[id]||PAGE)+200;$('body-'+id).innerHTML=body(SECTIONS.find(s=>s.id===id))});
$('q').addEventListener('input',render);
function armed(button,label,confirm,run){button.addEventListener('click',()=>{if(button.dataset.armed){delete button.dataset.armed;button.textContent=label;run();save();render()}else{button.dataset.armed=1;button.textContent=confirm}})}
armed($('rec'),'Appliquer les recommandations','Confirmer : remplir les lignes vides',()=>SECTIONS.filter(s=>s.need&&s.id!=='general').forEach(s=>s.items.forEach(r=>{if(r.recommended&&!get(r.k).decision)state[r.k]=Object.assign({},get(r.k),{decision:r.options[0]})})));
armed($('reset'),'Tout effacer','Cliquer encore pour confirmer',()=>{state={}});
$('export').addEventListener('click',()=>{const q=v=>'"'+String(v??'').replace(/"/g,'""')+'"';
const lines=[['section','clé','sujet','relation','cible','recommandation','décision','commentaire']];
SECTIONS.forEach(s=>s.items.forEach(r=>{const v=get(r.k);lines.push([s.id,r.k,r.kind?r.kind+' : '+r.s:r.s,r.p||'',r.t||'',r.recommended?r.options[0]:'',v.decision,v.comment])}));
const blob=new Blob(['﻿'+lines.map(l=>l.map(q).join(';')).join('\r\n')],{type:'text/csv;charset=utf-8'});const a=document.createElement('a');a.href=URL.createObjectURL(blob);a.download='revue_decisions_reponses.csv';document.body.appendChild(a);a.click();a.remove()});
render();
</script></body></html>`;
fs.writeFileSync(process.argv[2], html, 'utf8');
console.log(Object.fromEntries(sections.map(s => [s.id, s.items.length])), 'bytes', html.length);
