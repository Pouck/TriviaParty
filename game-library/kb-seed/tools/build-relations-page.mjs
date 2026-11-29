// Builds a standalone review page for the unmerged relation proposals.
// Usage: node build-relations-page.mjs <output.html>   (reads extracted_relations.json and the app seed)
import fs from 'node:fs';
const root = new URL('../../../', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1');
const seed = n => JSON.parse(fs.readFileSync(root + 'app/src/main/assets/kb-seed/' + n, 'utf8'));
const d = JSON.parse(fs.readFileSync(root + 'game-library/kb-seed/extracted/extracted_relations.json', 'utf8'));
const E = Object.fromEntries(seed('entities.json').map(e => [e.id, e]));
const names = Object.fromEntries(seed('names.json').map(n => [n.id, n]));
const Q = Object.fromEntries(seed('questions.json').map(q => [q.id, q]));
const NE = Object.fromEntries(d.newEntities.map(e => [e.id, e]));
const nameOf = id => { const e = E[id] || NE[id]; if (!e) return id; return (names[id]?.labelFr || e.labelFr || e.label) };
const typeOf = id => (E[id] || NE[id])?.type || '?';
const have = new Set(seed('facts.json').map(f => `${f.subjectId}|${f.predicate}|${f.targetId ?? f.value ?? f.year}`));
const used = {};
d.relations.forEach(r => { for (const k of ['subjectId', 'targetId']) if (NE[r[k]]) used[r[k]] = (used[r[k]] || 0) + 1; });

const rels = d.relations.map((r, i) => ({
  k: 'r' + i, sec: 'relation', s: nameOf(r.subjectId), st: typeOf(r.subjectId), sn: !!NE[r.subjectId],
  p: r.predicate, role: r.role || '', t: r.targetId ? nameOf(r.targetId) : (r.value ?? (r.year != null ? String(r.year) : '')),
  tt: r.targetId ? typeOf(r.targetId) : (r.year != null ? 'année' : 'valeur'), tn: !!NE[r.targetId],
  ev: r.evidence || '', q: Q[r.questionId]?.prompt || r.questionId || '', basis: r.basis,
  dup: have.has(`${r.subjectId}|${r.predicate}|${r.targetId ?? r.value ?? r.year}`)
}));
const ents = d.newEntities.map(e => ({
  k: 'e:' + e.id, sec: 'entité', id: e.id, label: e.label, type: e.type, cats: (e.categoryIds || []).join(', '),
  al: (e.aliases || []).join(' | '), used: used[e.id] || 0
}));
const als = d.aliases.map((a, i) => ({ k: 'a' + i, sec: 'alias', s: nameOf(a.entityId), alias: a.alias, ev: a.evidence, q: Q[a.questionId]?.prompt || '' }));
const data = [...rels, ...ents, ...als];

const html = String.raw`<!doctype html>
<html lang="fr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Revue des relations</title>
<style>
:root{--bg:#f6f6f3;--card:#fff;--ink:#1d1d1b;--mute:#6b6b66;--line:#dcdcd5;--accent:#1f6f5c;--warn:#a65a00;--bad:#a63030}
@media(prefers-color-scheme:dark){:root{--bg:#161614;--card:#201f1d;--ink:#ecebe6;--mute:#a09f98;--line:#37362f;--accent:#58c0a4;--warn:#e0a050;--bad:#e07070}}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--ink);font:15px/1.45 system-ui,sans-serif;padding:0 16px 80px}
header{position:sticky;top:0;background:var(--bg);padding:12px 0;border-bottom:1px solid var(--line);z-index:5}
h1{font-size:18px;margin:0 0 8px}.bar{display:flex;flex-wrap:wrap;gap:8px;align-items:center}
.bar input,.bar select,.bar button{font:inherit;padding:6px 8px;border:1px solid var(--line);border-radius:6px;background:var(--card);color:var(--ink)}
.bar button{cursor:pointer}.bar button.primary{background:var(--accent);color:#fff;border-color:var(--accent)}.count{color:var(--mute);font-size:13px}
.card{background:var(--card);border:1px solid var(--line);border-radius:8px;padding:10px 12px;margin:10px 0}
.card.ok{border-left:4px solid var(--accent)}.card.no{border-left:4px solid var(--bad)}.card.todo{border-left:4px solid var(--warn)}
.line{display:flex;flex-wrap:wrap;gap:4px 8px;align-items:baseline}.s,.t{font-weight:650}.pred{font-family:ui-monospace,monospace;font-size:13px;background:var(--bg);border:1px solid var(--line);padding:0 6px;border-radius:4px}
.tag{font-size:12px;padding:1px 7px;border-radius:10px;border:1px solid var(--line);color:var(--mute)}.tag.w{color:var(--warn);border-color:var(--warn)}.tag.n{color:var(--accent);border-color:var(--accent)}
.ev{margin-top:6px;font-size:13px;color:var(--mute)}.ev i{color:var(--ink)}
.grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(170px,1fr));gap:8px;margin-top:8px}
label.f{display:block;font-size:12px;color:var(--mute)}label.f input,label.f select{display:block;width:100%;margin-top:2px;font:inherit;font-size:14px;padding:5px 7px;border:1px solid var(--line);border-radius:6px;background:var(--bg);color:var(--ink)}
.help{font-size:13px;color:var(--mute);margin:10px 0}
</style></head><body>
<header><h1>Revue des relations <span class="count" id="count"></span></h1>
<div class="bar"><input id="q" type="search" placeholder="Rechercher…" aria-label="Rechercher">
<select id="fsec" aria-label="Section"><option value="">Tout</option><option>relation</option><option>entité</option><option>alias</option></select>
<select id="fpred" aria-label="Relation"></select>
<select id="fbasis" aria-label="Origine"><option value="">Toutes origines</option><option value="stated">Citée dans la question</option><option value="knowledge">Connaissance générale</option></select>
<select id="fdup" aria-label="Déjà présente"><option value="">Nouvelles et existantes</option><option value="1">Déjà dans la base</option><option value="0">Pas encore dans la base</option></select>
<select id="fdec" aria-label="Décision"><option value="">Toutes décisions</option><option value="_vide">Non traité</option></select>
<button id="bulk" title="Met « Accepter » sur toutes les lignes affichées qui n’ont pas de décision">Accepter les lignes affichées</button>
<button class="primary" id="export">Exporter en CSV</button>
<button id="reset">Tout effacer</button></div></header>
<p class="help"><b>Relations</b> : sujet → relation → cible. « Citée » = la phrase de la question la confirme ; « connaissance » = proposée sans source, à vérifier.
<b>Entités</b> : les nouvelles entités que ces relations supposent ; rejeter une entité rejette aussi les relations qui l’utilisent. <b>Alias</b> : autres noms acceptés.
Modifier la relation ou le nom met la décision à « Modifier ». Ton travail est enregistré dans ce navigateur.</p>
<main id="list"></main>
<script>
const DATA=${JSON.stringify(data).replace(/</g, '\\u003c')};
const DECISIONS=['Accepter','Modifier','Rejeter','À discuter'];
const KEY='kb-rel-review-v1';let state={};try{state=JSON.parse(localStorage.getItem(KEY)||'{}')}catch(e){}
const save=()=>{try{localStorage.setItem(KEY,JSON.stringify(state))}catch(e){}};
const $=id=>document.getElementById(id);const esc=s=>String(s??'').replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/"/g,'&quot;');
const get=r=>state[r.k]??(state[r.k]={decision:'',p:r.p??'',role:r.role??'',label:r.label??'',type:r.type??'',comment:''});
const preds=[...new Set(DATA.filter(r=>r.sec==='relation').map(r=>r.p))].sort();
$('fpred').innerHTML='<option value="">Toutes relations</option>'+preds.map(p=>'<option>'+esc(p)+'</option>').join('');
DECISIONS.forEach(d=>$('fdec').insertAdjacentHTML('beforeend','<option>'+d+'</option>'));
const cls=s=>s.decision==='Rejeter'?'no':s.decision?'ok':'todo';
const tg=(t,c)=>'<span class="tag '+(c||'')+'">'+esc(t)+'</span>';
const decSel=s=>'<label class="f">Décision<select data-k="decision"><option value="">— non traité —</option>'+DECISIONS.map(d=>'<option'+(s.decision===d?' selected':'')+'>'+d+'</option>').join('')+'</select></label>';
const inp=(k,l,v)=>'<label class="f">'+l+'<input data-k="'+k+'" value="'+esc(v)+'"></label>';
function card(r){const s=get(r);let top='',fields='';
if(r.sec==='relation'){top='<span class="s">'+esc(r.s)+'</span>'+tg(r.st)+(r.sn?tg('nouvelle entité','n'):'')+'<span>→</span><span class="pred">'+esc(s.p)+'</span><span>→</span><span class="t">'+esc(r.t)+'</span>'+tg(r.tt)+(r.tn?tg('nouvelle entité','n'):'')+(r.role?tg('rôle : '+r.role):'')+tg(r.basis==='stated'?'citée':'connaissance',r.basis==='stated'?'':'w')+(r.dup?tg('déjà dans la base','w'):'');
fields=decSel(s)+inp('p','Relation',s.p)+inp('role','Rôle',s.role)+inp('comment','Commentaire',s.comment)}
else if(r.sec==='entité'){top='<span class="s">'+esc(s.label)+'</span>'+tg(r.type)+tg('entité à créer','n')+tg('utilisée par '+r.used+' relation(s)')+(r.cats?tg(r.cats):'')+(r.al?tg('alias : '+r.al):'');
fields=decSel(s)+inp('label','Nom',s.label)+inp('type','Type',s.type)+inp('comment','Commentaire',s.comment)}
else{top='<span class="s">'+esc(r.s)+'</span><span>aussi appelé</span><span class="t">'+esc(r.alias)+'</span>'+tg('alias','n');fields=decSel(s)+inp('comment','Commentaire',s.comment)}
const ev=r.ev||r.q?'<div class="ev">'+(r.ev?'<i>« '+esc(r.ev)+' »</i>':'')+(r.q&&r.q!==r.ev?' · question : '+esc(r.q):'')+'</div>':'';
return '<section class="card '+cls(s)+'" data-k="'+esc(r.k)+'"><div class="line">'+top+'</div>'+ev+'<div class="grid">'+fields+'</div></section>'}
function visible(r){const s=get(r);const q=$('q').value.trim().toLowerCase();
if(q&&!(JSON.stringify(r)+' '+s.label+' '+s.p).toLowerCase().includes(q))return false;
if($('fsec').value&&r.sec!==$('fsec').value)return false;
if($('fpred').value&&r.p!==$('fpred').value)return false;
if($('fbasis').value&&r.basis!==$('fbasis').value)return false;
if($('fdup').value&&(r.sec!=='relation'||String(+!!r.dup)!==$('fdup').value))return false;
const fd=$('fdec').value;if(fd==='_vide'&&s.decision)return false;if(fd&&fd!=='_vide'&&s.decision!==fd)return false;return true}
const LIMIT=150;let shown=LIMIT;
function counts(rows){const done=DATA.filter(r=>get(r).decision).length;$('count').textContent=rows+' affichées · '+done+' / '+DATA.length+' traitées'}
function render(){const rows=DATA.filter(visible);const part=rows.slice(0,shown);
$('list').innerHTML=part.map(card).join('')+(rows.length>part.length?'<p><button id="more">Afficher plus ('+(rows.length-part.length)+' restantes)</button></p>':'')||'<p class="help">Aucune ligne.</p>';
counts(rows.length);const m=$('more');if(m)m.onclick=()=>{shown+=LIMIT;render()}}
$('list').addEventListener('input',e=>{const t=e.target,k=t.dataset.k;if(!k)return;const c=t.closest('.card');const r=DATA.find(x=>x.k===c.dataset.k);const s=get(r);s[k]=t.value;
if(k!=='decision'&&k!=='comment'&&!s.decision){s.decision='Modifier';c.querySelector('[data-k=decision]').value='Modifier'}
save();c.className='card '+cls(s);counts(document.querySelectorAll('.card').length)});
['q','fsec','fpred','fbasis','fdup','fdec'].forEach(id=>$(id).addEventListener('input',()=>{shown=LIMIT;render()}));
$('bulk').addEventListener('click',function(){if(this.dataset.armed){DATA.filter(visible).forEach(r=>{const s=get(r);if(!s.decision)s.decision='Accepter'});save();delete this.dataset.armed;this.textContent='Accepter les lignes affichées';render()}else{this.dataset.armed=1;this.textContent='Confirmer : accepter les lignes affichées sans décision'}});
$('reset').addEventListener('click',function(){if(this.dataset.armed){state={};save();delete this.dataset.armed;this.textContent='Tout effacer';render()}else{this.dataset.armed=1;this.textContent='Cliquer encore pour confirmer'}});
$('export').addEventListener('click',()=>{const H=['clé','section','sujet / nom','relation','cible / type','rôle','origine','décision','relation modifiée','rôle modifié','nom modifié','type modifié','commentaire','phrase source'];
const q=v=>'"'+String(v??'').replace(/"/g,'""')+'"';
const lines=[H.map(q).join(';')].concat(DATA.map(r=>{const s=get(r);return [r.k,r.sec,r.sec==='entité'?r.label:r.s,r.p||r.alias||'',r.sec==='entité'?r.type:r.t,r.role||'',r.basis||'',s.decision,r.sec==='relation'?s.p:'',r.sec==='relation'?s.role:'',r.sec==='entité'?s.label:'',r.sec==='entité'?s.type:'',s.comment,r.ev||''].map(q).join(';')}));
const blob=new Blob(['﻿'+lines.join('\r\n')],{type:'text/csv;charset=utf-8'});const a=document.createElement('a');a.href=URL.createObjectURL(blob);a.download='revue_relations_decisions.csv';document.body.appendChild(a);a.click();a.remove()});
render();
</script></body></html>`;
fs.writeFileSync(process.argv[2], html, 'utf8');
console.log('rows', data.length, 'bytes', html.length);
