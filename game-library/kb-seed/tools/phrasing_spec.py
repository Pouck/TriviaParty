import json
WORKS=['painting','sculpture','book','song','document','speech','comic-album','film']
BUILD=['building-or-site','museum','landscape','place']

def _loc():
    nouns=[(['city'],'Quelle ville se trouve {loc_t} ?'),(['museum'],'Quel musée se trouve {loc_t} ?'),(BUILD,'Quel site se trouve {loc_t} ?'),(['school','organization'],'Quelle institution se trouve {loc_t} ?'),(['event'],'Quel événement a eu lieu {loc_t} ?')]
    tg=[(['country'],'Dans quel pays se trouve {s} ?'),(['city'],'Dans quelle ville se trouve {s} ?'),(['province','region'],'Dans quelle région se trouve {s} ?')]
    out=[{"when": {"subjectType": ["city"], "targetType": ["island"]}, "target": "Sur quelle île se trouve {s} ?", "subject": "Quelle ville se trouve sur {t} ?"},{"when": {"targetType": ["island"]}, "target": "Sur quelle île se trouve {s} ?", "subject": "Quel lieu se trouve sur {t} ?"},{"when": {"subjectType": ["country"], "targetType": ["continent"]}, "target": "Sur quel continent situe-t-on {s} ?", "subject": "Quel pays se trouve {loc_t} ?"},{"when": {"targetType": ["continent"]}, "target": "Sur quel continent situe-t-on {s} ?", "subject": "Quel lieu se trouve {loc_t} ?"},{"when": {"subjectType": ["landscape"], "targetType": ["mountain-range"]}, "target": "Dans quelle chaîne de montagnes se trouve {s} ?", "subject": "Quel sommet se trouve dans {t} ?"},{"when": {"subjectType": ["mountain-range"], "targetType": ["country"]}, "target": "Dans quel pays situe-t-on {s} ?", "subject": "Quelle chaîne de montagnes situe-t-on {loc_t} ?"},{"when": {"subjectType": ["mountain-range"]}, "target": "Où situe-t-on {s} ?", "subject": "Quelle chaîne de montagnes situe-t-on {loc_t} ?"},{"when": {"subjectType": ["river"], "targetType": ["region", "province"]}, "target": "Dans quelle région coule {s} ?", "subject": "Quel cours d’eau coule {loc_t} ?"}]
    for st,sq in nouns:
        for tt,tq in tg: out.append({'when':{'subjectType':st,'targetType':tt},'target':tq,'subject':sq})
        out.append({'when':{'subjectType':st},'target':"Où se trouve {s} ?",'subject':sq})
    for tt,tq in tg: out.append({'when':{'targetType':tt},'target':tq,'subject':"Quel lieu se trouve {loc_t} ?"})
    out.append({'when':{},'target':"Où se trouve {s} ?",'subject':"Quel lieu se trouve {loc_t} ?"})
    return out

# Lab extension (not in the reference phrase.py): rules may carry oddSubject / oddTarget, the "which of these is not ..."
# wording used when a thing has three or more known answers. They are added to phrasing.json by the lab, see KB-LAB.md.
RULES={
 'created_by':[
  {'when':{'subjectType':['policy']},'target':"Qui a lancé {s} ?",'subject':"Quelle politique a été lancée par {t} ?"},
  {'when':{'role':['jardins']},'target':"Qui a dessiné les jardins {de_s} ?",'subject':"Quel château a des jardins dessinés par {t} ?"},
  {'when':{'targetType':['civilization']},'target':"Quelle civilisation a construit {s} ?",'subject':"Quel site a été construit par {t} ?"},
  {'when':{'subjectType':['invention']},'target':"Qui a inventé {s} ?",'subject':"Quelle invention est due {a_t} ?"},
  {'when':{'subjectType':['fictional-character-pair']},'target':"Qui a créé le duo {s} ?",'subject':"Quel duo a été créé par {t} ?"},
  {'when':{'subjectType':['painting','sculpture'],'ownKind':True},'target':"Qui est l’auteur {de_s} ?",'subject':"{quel_s} est l’œuvre {de_t} ?"},
  {'when':{'subjectType':['painting']},'target':"Qui a peint {s} ?",'subject':"Quel tableau a été peint par {t} ?",'choice':"Lequel de ces tableaux est {de_t} ?"},
  {'when':{'subjectType':['sculpture']},'target':"Qui a sculpté {s} ?",'subject':"Quelle sculpture est l’œuvre {de_t} ?",'choice':"Laquelle de ces sculptures est {de_t} ?"},
  {'when':{'subjectType':BUILD},'target':"Qui a conçu {s} ?",'subject':"Quel édifice a été conçu par {t} ?",'choice':"Lequel de ces édifices a été conçu par {t} ?"},
  {'when':{'subjectType':['book']},'target':"Qui a écrit {s} ?",'subject':"Quel livre a été écrit par {t} ?"},
  {'when':{'subjectType':['song']},'target':"Qui a composé {s} ?",'subject':"Quelle chanson a été composée par {t} ?"},
  {'when':{'subjectType':['document']},'target':"Qui a rédigé {s} ?",'subject':"Quel texte a été rédigé par {t} ?"},
  {'when':{'subjectType':['speech']},'target':"Qui a prononcé {s} ?",'subject':"Quel discours a été prononcé par {t} ?"},
  {'when':{'subjectType':['fictional-character','fictional-character-pair','fictional-group','animal']},'target':"Qui a créé le personnage {s} ?",'subject':"Quel personnage a été créé par {t} ?",'choice':"Lequel de ces personnages a été créé par {t} ?"},
  {'when':{'subjectType':['franchise']},'target':"Qui a créé la série {s} ?",'subject':"Quelle série a été créée par {t} ?"},
  {'when':{},'target':"Qui est l’auteur {de_s} ?",'subject':"Quelle œuvre est {de_t} ?"}],
 'located_in':_loc(),
 'housed_in':[
  {'when':{'targetType':['museum']},'target':"Dans quel musée peut-on voir {s} ?",'subject':"Quelle œuvre peut-on voir {loc_t} ?"},
  {'when':{},'target':"Où peut-on voir {s} ?",'subject':"Quelle œuvre peut-on voir {loc_t} ?"}],
 'in_style':[
  {'when':{'subjectType':BUILD},'target':"Quel style architectural caractérise {s} ?",'subject':"Quel édifice relève {de_t} ?"},
  {'when':{},'target':"À quel mouvement artistique se rattache {s} ?",'subject':"Quelle œuvre relève {de_t} ?"}],
 'near':[{"when": {}, "target": "Près de quelle ville se trouve {s} ?", "subject": "Quel lieu se trouve près {de_t} ?"}],
 'borders':[{"when": {"subjectType": ["sea"], "targetType": ["continent"]}, "target": "{s} borde quel continent ?", "subject": "Quelle mer ou quel océan borde {t} ?", "oddSubject": "Lequel de ces océans ou mers ne borde pas {t} ?", "oddTarget": "Lequel de ces continents n’est pas bordé par {s} ?"}, {"when": {"subjectType": ["sea"], "targetType": ["country"]}, "target": "{s} borde quel pays ?", "subject": "Quelle mer ou quel océan borde {t} ?", "oddSubject": "Lequel de ces océans ou mers ne borde pas {t} ?", "oddTarget": "Lequel de ces pays n’est pas bordé par {s} ?"}, {"when": {"subjectType": ["sea"]}, "target": "{s} borde quel lieu ?", "subject": "Quelle mer ou quel océan borde {t} ?", "oddSubject": "Lequel de ces océans ou mers ne borde pas {t} ?", "oddTarget": "Lequel de ces lieux n’est pas bordé par {s} ?"}],
 'on_river':[{'when':{},'target':"Sur quel fleuve se trouve {s} ?",'subject':"Quelle ville se trouve sur {t} ?"}],
 'depicts':[{'when':{},'target':"Que représente {s} ?",'subject':"Quelle œuvre représente {t} ?"}],
 'friend_of':[{'when':{},'target':"Quel personnage est un proche {de_s} ?",'subject':"Quel personnage est un proche {de_t} ?"}],
 'enemy_of':[{'when':{},'target':"Qui est l’ennemi {de_s} ?",'subject':"Qui est l’ennemi {de_t} ?"}],
 'rival_of':[{'when':{},'target':"Qui est le rival {de_s} ?",'subject':"Qui est le rival {de_t} ?"}],
 'companion_of':[
  {'when':{'role':['chien','cheval','chat','écureuil','chatte parlante']},'target':"À qui appartient {role_def} {s_bare} ?",'subject':"Comment s’appelle {role_def} {de_t} ?"},
  {'when':{},'target':"{s} accompagne quel personnage ?",'subject':"Qui accompagne {t} ?"}],
 'parent_of':[{'when':{},'target':"Qui est un enfant {de_s} ?",'subject':"Qui est un parent {de_t} ?"}],
 'spouse_of':[{'when':{'subjectGender':['m'],'targetGender':['f']},'target':"Qui est la conjointe {de_s} ?",'subject':"Qui est le conjoint {de_t} ?"},
  {'when':{'subjectGender':['f'],'targetGender':['m']},'target':"Qui est le conjoint {de_s} ?",'subject':"Qui est la conjointe {de_t} ?"},
  {'when':{},'target':"Qui est le conjoint {de_s} ?",'subject':"Qui est le conjoint {de_t} ?"}],
 'mentor_of':[{'when':{},'target':"De qui {s} est-il le mentor ?",'subject':"Qui est le mentor {de_t} ?"}],
 'partner_of':[{'when':{},'target':"Qui est le partenaire {de_s} ?",'subject':"Qui est le partenaire {de_t} ?"}],
 'member_of':[
  {'when':{'role':['cuisinier','médecin','archéologue','musicien','capitaine','timonier','épéiste','charpentier naval','tireur d’élite']},'target':"Dans quel groupe {s} est-il {role_art} ?",'subject':"Qui est {role_art} {de_t} ?"},
  {'when':{'role':['navigatrice']},'target':"Dans quel groupe {s} est-elle {role_art} ?",'subject':"Qui est {role_art} {de_t} ?"},
  {'when':{},'target':"De quel groupe fait partie {s} ?",'subject':"Qui fait partie {de_t} ?"}],
 'leader_of':[{'when':{'targetType':['country','city-state']},'target':"{s} a été {role} de quel pays ?",'subject':"Qui a été {role} {de_t} ?"},
  {'when':{'targetType':['island']},'target':"{s} a été {role} de quelle île ?",'subject':"Qui a été {role} {de_t} ?"},
  {'when':{'targetType':['people-group','civilization']},'target':"{s} a été {role} de quel peuple ?",'subject':"Qui a été {role} {de_t} ?"},
  {'when':{'targetType':['region','province']},'target':"{s} a été {role} de quelle région ?",'subject':"Qui a été {role} {de_t} ?"},
  {'when':{},'target':"{s} a été {role} de quel pays ou groupe ?",'subject':"Qui a été {role} {de_t} ?"}],
 'same_person_as':[{'when':{},'target':"Quelle est l’autre identité {de_s} ?",'subject':"Quelle est l’autre identité {de_t} ?"}],
 'appears_in':[{'when':{},'target':"Dans quelle œuvre apparaît {s} ?",'subject':"Quel personnage apparaît dans {t} ?"}],
 'part_of_franchise':[{'when':{'targetType':['major-franchise']},'target':"De quelle grande franchise fait partie {s} ?",'subject':"Quel personnage fait partie de l’univers {de_t} ?"},
  {'when':{},'target':"De quelle série fait partie {s} ?",'subject':"Quel personnage fait partie de l’univers {de_t} ?"}],
 'capital_of':[{"when": {"targetType": ["region", "province"]}, "target": "De quelle province ou de quel territoire {s} est-elle la capitale ?", "subject": "Quelle est la capitale {de_t} ?"},{'when':{'targetType':['country']},'target':"De quel pays {s} est-elle la capitale ?",'subject':"Quelle est la capitale {de_t} ?"},{'when':{'targetType':['people-group','civilization']},'target':"De quel peuple {s} est-elle la capitale ?",'subject':"Quelle est la capitale {de_t} ?"},{'when':{},'target':"De quel pays ou peuple {s} est-elle la capitale ?",'subject':"Quelle est la capitale {de_t} ?"}],
 'named_after':[{'when':{},'target':"Quelle personnalité a donné son nom {a_s} ?",'subject':"Quel lieu porte le nom {de_t} ?"}],
 'founded_by':[{'when':{},'target':"Qui a fondé {s} ?",'subject':"Qu’a fondé {t} ?"}],
 'commissioned_by':[{'when':{},'target':"Qui a commandé {s} ?",'subject':"Quel édifice a été commandé par {t} ?"}],
 'built_for':[{'when':{},'target':"Pour quel événement a-t-on construit {s} ?",'subject':"Qu’a-t-on construit pour {t} ?"}],
 'made_for':[{'when':{},'target':"Pour quel événement a-t-on réalisé {s} ?",'subject':"Quelle œuvre a été réalisée pour {t} ?"}],
 'built_under':[{'when':{},'target':"Sous quel règne a-t-on construit {s} ?",'subject':"Quel édifice a été construit sous {t} ?"}],
 'inaugurated_by':[{'when':{},'target':"Qui a inauguré {s} ?",'subject':"Qu’a inauguré {t} ?"}],
 'residence_of':[{'when':{},'target':"Quel souverain a résidé {loc_s} ?",'subject':"Quel lieu fut la résidence {de_t} ?"}],
 'given_by':[{'when':{},'target':"Quel pays a offert {s} ?",'subject':"Qu’a offert {t} ?"}],
 'killed':[{'when':{},'target':"Qui a été tué par {s} ?",'subject':"Qui a tué {t} ?"}],
 'successor_of':[{'when':{},'target':"Qui était le prédécesseur {de_s} ?",'subject':"Qui a succédé {a_t} ?"}],
 'symbol_of':[{'when':{},'target':"{s} est le symbole de quel pays ?",'subject':"Quel symbole représente {t} ?"}],
 'part_of':[{'when':{},'target':"De quel ensemble fait partie {s} ?",'subject':"Qu’est-ce qui fait partie {de_t} ?"}],
 'born_in':[{'when':{},'target':"Quel est le lieu de naissance {de_s} ?",'subject':"Quelle personnalité est née {loc_t} ?"}],
 'related_to':[{'when':{},'target':None,'subject':None,'needsHuman':True}]}
DATED={'completed':"De quand date l’achèvement {de_s} ?",'captured':"En quelle année a-t-on pris {s} ?",'besieged':"En quelle année a-t-on assiégé {s} ?",'fall':"Quand s’est produite la chute {de_s} ?",'destruction':"En quelle année a-t-on détruit {s} ?",'release':"En quelle année a-t-on libéré {s} ?",'circumnavigation':"De quand date le tour du monde {de_s} ?",'coronation':"En quelle année a eu lieu le couronnement {de_s} ?",'first.south.pole':"En quelle année a été atteint le pôle Sud par {s} ?",'artwork.creation':"De quand date {s} ?",'building.completed':"De quand date {s} ?",'event.date':"En quelle année a eu lieu {s} ?",'founded':"Quand a-t-on fondé {s} ?",'inauguration':"Quand a-t-on inauguré {s} ?",
 'construction.start':"En quelle année a débuté la construction {de_s} ?",'person.birth':"Quelle est l’année de naissance {de_s} ?",'person.death':"Quelle est l’année de décès {de_s} ?",'publication':"En quelle année a paru {s} ?",
 'voyage':"De quand date le voyage {de_s} ?",'took_office':"En quelle année a débuté le mandat {de_s} ?",'speech':"De quand date le discours {de_s} ?",'joined.confederation':"En quelle année {s} a-t-elle rejoint la Confédération ?",'design.competition':"De quand date le concours remporté pour {s} ?",
 'first.spaceflight':"En quelle année {s} a-t-il... ?" }
DATED.pop('first.spaceflight')
json.dump({'placeholders':{'{s} {t}':'subject / target as a noun phrase: « Title » for works, article + name for places and buildings, bare name for people','{de_s} {de_t}':'de / du / des / de la / de l’ / d’ + name','{loc_s} {loc_t}':'à / au / aux / en + name (cities, countries, museums)','{role}':'the relation role, lower-cased, without parentheses','{role_art}':'le / la / l’ + role','{s_bare}':'name without article'},
 'relations':RULES,'dated':DATED,'kinds':{'painting': 'un tableau', 'sculpture': 'une sculpture', 'book': 'un livre', 'song': 'une chanson', 'document': 'un texte', 'speech': 'un discours', 'comic-album': 'un album', 'film': 'un film', 'musical-work': 'une œuvre', 'musical': 'une comédie musicale', 'video-game': 'un jeu vidéo'},'sharedKinds':{'franchise': 'une série', 'fictional-character': 'un personnage', 'fictional-character-pair': 'un duo', 'fictional-group': 'un groupe', 'deity': 'un dieu', 'planet': 'une planète', 'animal': 'un animal', 'city': 'une ville de'},'conditions':'first rule whose conditions match wins: subjectType, targetType, role (list of accepted values; empty = always)'},open('/home/claude/seed_clean/extracted/phrasing.json','w'),ensure_ascii=False,indent=1)
print(len(RULES),"relation rule sets,",sum(len(v) for v in RULES.values()),"rules,",len(DATED),"dated templates")
