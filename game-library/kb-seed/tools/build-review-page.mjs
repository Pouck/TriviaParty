// Builds a standalone review page (revue_noms.html) from review/noms_propositions.csv.
// Usage: node build-review-page.mjs <noms_propositions.csv> <output.html>
import fs from 'node:fs';

const [, , input, output] = process.argv;
function parse(text) {
  const rows = []; let row = [], f = '', q = false;
  text = text.replace(/^﻿/, '');
  for (let i = 0; i < text.length; i++) {
    const c = text[i];
    if (q) { if (c === '"' && text[i + 1] === '"') { f += '"'; i++; } else if (c === '"') q = false; else f += c; }
    else if (c === '"') q = true;
    else if (c === ';') { row.push(f); f = ''; }
    else if (c === '\n') { row.push(f.replace(/\r$/, '')); rows.push(row); row = []; f = ''; }
    else f += c;
  }
  if (f || row.length) { row.push(f.replace(/\r$/, '')); rows.push(row); }
  return rows.filter(r => r.length > 1);
}
const rows = parse(fs.readFileSync(input, 'utf8'));
const ix = Object.fromEntries(rows[0].map((h, i) => [h, i]));
const get = (r, h) => r[ix[h]] ?? '';
const data = rows.slice(1).map(r => ({
  id: r[0], type: get(r, 'type'), cats: get(r, 'catégories'), label: get(r, 'libellé actuel'),
  rels: get(r, 'nb relations'), image: get(r, 'image'), conf: get(r, 'confiance'),
  proposal: get(r, 'titre français (à remplir)'), original: get(r, 'titre original (si œuvre étrangère)'),
  lang: get(r, 'langue d’origine'), remark: get(r, 'remarque'), source: get(r, 'source'),
  core: get(r, 'nom affiché'), reveal: get(r, 'nom complet (révélation)'), aliases: get(r, 'autres réponses acceptées'),
  status: get(r, 'statut'), yours: get(r, 'décision')
}));

const html = String.raw`<!doctype html>
<html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Revue des noms</title>
<style>
:root{--bg:#f6f6f3;--card:#fff;--ink:#1d1d1b;--mute:#6b6b66;--line:#dcdcd5;--accent:#1f6f5c;--warn:#a65a00;--bad:#a63030;--ok:#1f6f5c}
@media(prefers-color-scheme:dark){:root{--bg:#161614;--card:#201f1d;--ink:#ecebe6;--mute:#a09f98;--line:#37362f;--accent:#58c0a4;--warn:#e0a050;--bad:#e07070;--ok:#58c0a4}}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font:15px/1.45 system-ui,sans-serif;padding:0 16px 80px}
header{position:sticky;top:0;background:var(--bg);padding:12px 0;border-bottom:1px solid var(--line);z-index:5}
h1{font-size:18px;margin:0 0 8px}.bar{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.bar input,.bar select,.bar button{font:inherit;padding:6px 8px;border:1px solid var(--line);border-radius:6px;background:var(--card);color:var(--ink)}
.bar button{cursor:pointer}.bar button.primary{background:var(--accent);color:#fff;border-color:var(--accent)}
.count{color:var(--mute);font-size:13px}
.card{background:var(--card);border:1px solid var(--line);border-radius:8px;padding:12px;margin:12px 0}
.card.done{border-left:4px solid var(--ok)}.card.rej{border-left:4px solid var(--bad)}.card.todo{border-left:4px solid var(--warn)}
.top{display:flex;flex-wrap:wrap;gap:6px 12px;align-items:baseline}.label{font-weight:650;font-size:16px}
.meta{color:var(--mute);font-size:13px}.tag{font-size:12px;padding:1px 7px;border-radius:10px;border:1px solid var(--line);color:var(--mute)}
.tag.Haute{color:var(--ok)}.tag.Faible,.tag.Aucune{color:var(--bad)}.tag.Moyenne{color:var(--warn)}
.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(210px,1fr));gap:8px;margin-top:10px}
label.f{display:block;font-size:12px;color:var(--mute)}label.f input,label.f select,label.f textarea{display:block;width:100%;margin-top:2px;font:inherit;font-size:14px;padding:6px 8px;border:1px solid var(--line);border-radius:6px;background:var(--bg);color:var(--ink)}
.remark{margin-top:8px;font-size:13px;color:var(--mute)}.remark b{color:var(--ink);font-weight:600}a{color:var(--accent)}
.help{font-size:13px;color:var(--mute);margin:10px 0}.help code{background:var(--card);border:1px solid var(--line);padding:0 4px;border-radius:4px}
</style></head><body>
<header><h1>Revue des noms <span class="count" id="count"></span></h1>
<div class="bar">
<input id="q" type="search" placeholder="Rechercher…" aria-label="Rechercher">
<select id="fstatut" aria-label="Filtrer par statut"></select>
<select id="ftype" aria-label="Filtrer par type"></select>
<select id="fdec" aria-label="Filtrer par décision"><option value="">Toutes décisions</option><option value="_vide">Non traité</option></select>
<button class="primary" id="export">Exporter en CSV</button>
<button id="reset" title="Efface tout ce qui est enregistré dans ce navigateur">Tout effacer</button></div></header>
<p class="help">Le <b>nom affiché</b> est le nom court, montré dans les questions et les choix. Le <b>nom complet</b> n’apparaît qu’à la révélation.
Les <b>autres réponses</b> sont séparées par <code>|</code> ; <code>[ ]</code> = partie facultative, <code>[a/b]</code> = au choix, par exemple <code>Tortue [verte] [de mer/marine]</code>.
Tes changements sont enregistrés dans ce navigateur au fur et à mesure.</p>
<main id="list"></main>
<script>
const DATA=${JSON.stringify(data).replace(/</g, '\\u003c')};
const DECISIONS=['Accepter','Modifier','Rejeter (garder le nom actuel)','Supprimer l’entité','À discuter'];
const KEY='kb-names-review-v1';let state={};
try{state=JSON.parse(localStorage.getItem(KEY)||'{}')}catch(e){state={}}
const save=()=>{try{localStorage.setItem(KEY,JSON.stringify(state))}catch(e){}};
const get=r=>state[r.id]??(state[r.id]={decision:'',core:r.core,reveal:r.reveal,aliases:r.aliases,original:r.original,lang:r.lang,comment:''});
const $=id=>document.getElementById(id);
const uniq=a=>[...new Set(a)].sort();
const opts=(el,first,vals)=>{el.innerHTML='<option value="">'+first+'</option>'+vals.map(v=>'<option>'+v.replace(/&/g,'&amp;').replace(/</g,'&lt;')+'</option>').join('')};
opts($('fstatut'),'Tous les statuts',uniq(DATA.map(r=>r.status.split(' :')[0])));
opts($('ftype'),'Tous les types',uniq(DATA.map(r=>r.type)));
DECISIONS.forEach(d=>$('fdec').insertAdjacentHTML('beforeend','<option>'+d+'</option>'));
const esc=s=>String(s??'').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/"/g,'&quot;');
const cls=(r,s)=>s.decision.startsWith('Rejeter')?'rej':s.decision?'done':(r.status==='sans changement'?'':'todo');
function card(r){const s=get(r);
const decOpts='<option value="">— non traité —</option>'+DECISIONS.map(d=>'<option'+(s.decision===d?' selected':'')+'>'+d+'</option>').join('');
return '<section class="card '+cls(r,s)+'" data-id="'+esc(r.id)+'"><div class="top"><span class="label">'+esc(r.label)+'</span><span class="meta">'+esc(r.type)+' · '+esc(r.cats)+' · image : '+esc(r.image)+' · relations : '+esc(r.rels)+'</span>'+(r.conf?'<span class="tag '+esc(r.conf)+'">'+esc(r.conf)+'</span>':'')+'<span class="tag">'+esc(r.status)+'</span></div>'
+'<div class="remark">Proposition web : <b>'+esc(r.proposal||'—')+'</b>'+(r.remark?' · '+esc(r.remark):'')+(r.source&&r.source.startsWith('http')?' · <a href="'+esc(r.source)+'" target="_blank" rel="noopener">source</a>':'')+(r.yours?'<br>Ta décision précédente : <b>'+esc(r.yours)+'</b>':'')+'</div>'
+'<div class="grid"><label class="f">Décision<select data-k="decision">'+decOpts+'</select></label>'
+'<label class="f">Nom affiché<input data-k="core" value="'+esc(s.core)+'"></label>'
+'<label class="f">Nom complet (révélation)<input data-k="reveal" value="'+esc(s.reveal)+'"></label>'
+'<label class="f">Autres réponses acceptées<input data-k="aliases" value="'+esc(s.aliases)+'"></label>'
+'<label class="f">Titre original<input data-k="original" value="'+esc(s.original)+'"></label>'
+'<label class="f">Langue d’origine<input data-k="lang" value="'+esc(s.lang)+'"></label>'
+'<label class="f" style="grid-column:1/-1">Commentaire<input data-k="comment" value="'+esc(s.comment)+'"></label></div></section>'}
function visible(r){const s=get(r);const q=$('q').value.trim().toLowerCase();
if(q&&!(r.id+' '+r.label+' '+r.proposal+' '+s.core).toLowerCase().includes(q))return false;
const fs=$('fstatut').value;if(fs&&r.status.split(' :')[0]!==fs)return false;
if($('ftype').value&&r.type!==$('ftype').value)return false;
const fd=$('fdec').value;if(fd==='_vide'&&s.decision)return false;if(fd&&fd!=='_vide'&&s.decision!==fd)return false;return true}
function render(){const rows=DATA.filter(visible);$('list').innerHTML=rows.map(card).join('')||'<p class="meta">Aucune ligne.</p>';
const done=DATA.filter(r=>get(r).decision).length;$('count').textContent=rows.length+' affichées · '+done+' / '+DATA.length+' traitées'}
$('list').addEventListener('input',e=>{const t=e.target,k=t.dataset.k;if(!k)return;const id=t.closest('.card').dataset.id;const r=DATA.find(x=>x.id===id);const s=get(r);s[k]=t.value;
if(k!=='decision'&&k!=='comment'&&!s.decision)s.decision='Modifier',t.closest('.card').querySelector('[data-k=decision]').value='Modifier';
save();const c=t.closest('.card');c.className='card '+cls(r,s);const done=DATA.filter(x=>get(x).decision).length;$('count').textContent=document.querySelectorAll('.card').length+' affichées · '+done+' / '+DATA.length+' traitées'});
['q','fstatut','ftype','fdec'].forEach(id=>$(id).addEventListener('input',render));
$('reset').addEventListener('click',function(){if(this.dataset.armed){state={};save();delete this.dataset.armed;this.textContent='Tout effacer';render()}else{this.dataset.armed=1;this.textContent='Cliquer encore pour confirmer'}});
$('export').addEventListener('click',()=>{const H=['id','type','libellé actuel','décision','nom affiché','nom complet (révélation)','autres réponses acceptées','titre original','langue d’origine','commentaire','proposition web','statut'];
const q=v=>'"'+String(v??'').replace(/"/g,'""')+'"';
const lines=[H.map(q).join(';')].concat(DATA.map(r=>{const s=get(r);return [r.id,r.type,r.label,s.decision,s.core,s.reveal,s.aliases,s.original,s.lang,s.comment,r.proposal,r.status].map(q).join(';')}));
const blob=new Blob(['﻿'+lines.join('\r\n')],{type:'text/csv;charset=utf-8'});const a=document.createElement('a');a.href=URL.createObjectURL(blob);a.download='revue_noms_decisions.csv';document.body.appendChild(a);a.click();a.remove()});
render();
</script></body></html>`;
fs.writeFileSync(output, html, 'utf8');
console.log('rows', data.length, 'bytes', html.length);
