import json, re, collections
D='/home/claude/seed_clean/'
ents=json.load(open(D+'entities.json')); ex=json.load(open(D+'extracted/extracted_relations.json')); P=json.load(open(D+'extracted/phrasing.json'))
E={e['id']:e for e in ents}; E.update({e['id']:e for e in ex['newEntities']})
WORKS={'painting','sculpture','book','song','document','speech','comic-album','film','musical-work','musical','video-game','album'}
LEAD=re.compile(r"^(Les\s+|Le\s+|La\s+|L’|L')"); VOW=set('AEIOUÉÈÊÀÂÎÔÛHaeiouéèêàâîôû')
ROLE_ART={'cuisinier':'le','médecin':'le','archéologue':'l’','musicien':'le','capitaine':'le','timonier':'le','épéiste':'l’','charpentier naval':'le','tireur d’élite':'le','navigatrice':'la'}
def etype(e):
    t=e['type']
    if t!='question-anchor': return t
    c=' '.join(e.get('categoryIds',[]))
    return 'building-or-site' if 'arts.architecture' in c else 'painting' if 'arts.painting' in c else 'sculpture' if 'arts.sculpture' in c else t
def default_art(e,name):
    t=e['type']
    if t in ('organization','fictional-group'): return 'l’' if name[0] in 'AEIOUÉ' else 'le'
    if t not in ('building-or-site','museum','landscape'): return ''
    w=name.split()[0]
    if w in ('Tour','Cathédrale','Basilique','Église','Mosquée','Galerie','Place','Statue','Abbaye','Pyramide','Muraille','Porte','Chapelle','Sagrada','Cité'): return 'la'
    if w[0] in 'AEIOUÉÎ': return 'l’'
    if w in ('Pétra','Borobudur','Delphes','Carcassonne','Chenonceau','Chambord','Versailles','Angkor'): return ''
    return 'le'
def parts(e):
    name=e.get('labelFr') or e['label']; m=LEAD.match(name); bare=name[m.end():] if m else name
    art=e.get('article')
    if art is None: art=(m.group(1).strip().lower().replace("'",'’') if m else default_art(e,name))
    return art,bare
def title(e): return f"« {e.get('labelFr') or e['label']} »"
def kind_of(e):
    if etype(e) not in WORKS: return None
    k=e.get('kind') or P.get('kinds',{}).get(etype(e))
    if not k: return None
    noun=k.split(' ')[1]
    return None if re.search(rf'(?<![^\W\d_]){re.escape(noun)}(?![^\W\d_])',e.get('labelFr') or e['label'],re.I) else k
def kinded(k,name):
    noun=k.split(' ',1)[1]
    a='l’' if noun[0] in VOW else 'la' if k.startswith('une ') else 'le'
    return a,f'{noun} {name}'
def join(a,b): return a+b if a=='l’' else f'{a} {b}'
def np(e,with_kind=True):
    if etype(e) in WORKS:
        k=kind_of(e) if with_kind else None
        return join(*kinded(k,title(e))) if k else title(e)
    if named_with_article(e): return e.get('labelFr') or e['label']
    a,b=parts(e)
    if (e['type']=='style' and b!='Renaissance') or e['type'] in ('genre','animal'): b=b[0].lower()+b[1:]
    return b if a=='' else (a+b if a=='l’' else f'{a} {b}')
def named_with_article(e): return e['type']=='city' and bool(LEAD.match(e.get('labelFr') or e['label']))
def bare(e): return parts(e)[1] if etype(e) not in WORKS else f"« {e.get('labelFr') or e['label']} »"
def de(e,with_kind=True):
    k=kind_of(e) if with_kind else None
    if etype(e) in WORKS and not k: return 'de '+title(e)
    if k: a,b=kinded(k,title(e))
    else:
        a,b=parts(e)
        if (e['type']=='style' and b!='Renaissance') or e['type'] in ('genre','animal'): b=b[0].lower()+b[1:]
    if a=='la' and named_with_article(e): return f'de La {b}'
    return {'le':f'du {b}','les':f'des {b}','la':f'de la {b}','l’':f'de l’{b}'}.get(a) or (f'd’{b}' if b[0] in VOW else f'de {b}')
def loc(e):
    a,b=parts(e); t=e['type']
    if b.startswith('Île'): return f'à l’{b}'
    if b.startswith('État '): return f'dans l’{b}'
    if t=='continent': return f'en {b}'
    if t in ('country','province','region'):
        if b=='Israël': return 'en Israël'
        return {'la':f'en {b}','l’':f'en {b}','le':f'au {b}','les':f'aux {b}'}.get(a,f'à {b}')
    if t=='city': return {'le':f'au {b}','les':f'aux {b}','la':f'à La {b}','l’':f'à l’{b}'}.get(a,f'à {b}')
    return {'le':f'au {b}','les':f'aux {b}','la':f'à la {b}','l’':f'à l’{b}'}.get(a,f'à {b}')
def clean_role(r): return re.sub(r'\s*\(.*?\)','',r or '').strip().lower()
def fmt(tpl,s,t,role):
    r=clean_role(role) or 'dirigeant'
    rd=('l’' if r[0] in 'aeiouéèêh' else ('la ' if r in ('chatte parlante','navigatrice') else 'le '))+r
    ra=(ROLE_ART.get(r,'le')+(' ' if ROLE_ART.get(r,'le')!='l’' else ''))+r
    values=dict(loc_s=loc(s) if s else '',loc_t=loc(t) if t else '',role=r,role_art=ra,role_def=rd,s_bare=bare(s) if s else '')
    def fill(m):
        name=m.group(1)
        wk=not re.search(r'(?<![^\W\d_])(?:le |la |l’)[^\W\d_]+ $',tpl[:m.start()])
        if name in ('s','t'):
            e=s if name=='s' else t
            return np(e,wk) if e else ''
        if name in ('de_s','de_t'):
            e=s if name=='de_s' else t
            return de(e) if e else ''
        if name in ('a_s','a_t'):
            e=s if name=='a_s' else t
            if not e: return ''
            a,b=parts(e)
            if a=='la' and named_with_article(e): return f'à La {b}'
            return {'le':f'au {b}','les':f'aux {b}','la':f'à la {b}','l’':f'à l’{b}'}.get(a,f'à {b}')
        return values[name]
    return re.sub(r'\{(\w+)\}',fill,tpl)
def cap(x): return x[0].upper()+x[1:]
def pick(rule_list,s,t,role,eff=True):
    ET=etype if eff else (lambda e:e['type'])
    for i,rule in enumerate(rule_list):
        w=rule['when']
        if 'subjectType' in w and s['type'] not in w['subjectType']: continue
        if 'targetType' in w and (t is None or ET(t) not in w['targetType']): continue
        if 'role' in w and clean_role(role) not in w['role']: continue
        if w.get('ownKind') and not s.get('kind'): continue
        return i,rule
EFF_PRED={'created_by','located_in','housed_in','in_style','depicts','commissioned_by','built_for','made_for','built_under','inaugurated_by','residence_of'}
def questions(r):
    s=E[r['subjectId']]
    if 'year' in r:
        tpl=P['dated'].get(r['predicate']+'@'+s['type']) or P['dated'].get(r['predicate'])
        if not tpl: return []
        y=(f"{-r['year']} av. J.-C." if r['year']<0 else str(r['year']))+(f"–{r['yearEnd']}" if r.get('yearEnd') else '')
        return [('année','dated',cap(fmt(tpl,s,None,None)),y)]
    if not r.get('targetId'): return []
    t=E[r['targetId']]; rules=P['relations'].get(r['predicate'])
    if not rules: return []
    i,rule=pick(rules,s,t,r.get('role'),r['predicate'] in EFF_PRED)
    if rule.get('needsHuman'): return [('—',i,'(à formuler à la main)',f"{s.get('labelFr') or s['label']} — {t.get('labelFr') or t['label']}")]
    out=[]
    if s.get('ambiguousTitle')!=True: out.append(('→ cible',i,cap(fmt(rule['target'],s,t,r.get('role'))),t.get('labelFr') or t['label']))
    out.append(('→ sujet',i,cap(fmt(rule['subject'],s,t,r.get('role'))),s.get('labelFr') or s['label']))
    return out
if __name__=='__main__':
    facts=json.load(open(D+'facts.json'))
    rels=[dict(f,basis='original') for f in facts if f.get('targetId')]+ex['relations']
    multi=collections.Counter((r['subjectId'],r['predicate']) for r in rels if 'year' in r)
    seen=collections.Counter(); rows=[]
    for r in rels:
        s=E[r['subjectId']]; key=(r['predicate'],etype(s) if 'year' not in r else '-',clean_role(r.get('role')) if r['predicate'] in('companion_of','member_of') else '')
        if seen[key]>=2: continue
        if 'year' in r and multi[(r['subjectId'],r['predicate'])]>1: continue
        qs=questions(r)
        if not qs: continue
        seen[key]+=1
        for sens,i,q,a in qs: rows.append([etype(s) if 'year' not in r else '(date)',r['predicate'],sens,q,a])
    rows.sort(key=lambda x:(x[1],x[0]))
    json.dump(rows,open('/home/claude/phrase_rows.json','w'),ensure_ascii=False)
    print(len(rows),"sample questions")
    for r in rows[::6][:40]: print(f"{r[1]:16}|{r[0][:12]:12}|{r[2]:8}|{r[3]}  -> {r[4]}")
