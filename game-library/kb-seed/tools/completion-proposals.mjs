// Hand-filtered facts from review/completion.json (see complete.mjs): what artworks and buildings
// are missing, as proposals in review/completion_proposals.csv. Nothing is added to the lab.
// Usage: node completion-proposals.mjs
import fs from 'node:fs';
import path from 'node:path';
import { load, display, namesOf, key, ROOT } from './lib-seed.mjs';

const REVIEW = path.join(ROOT, 'game-library/kb-seed/review');
const { entities, byId } = load({ proposals: true });
const found = new Map(JSON.parse(fs.readFileSync(path.join(REVIEW, 'completion.json'), 'utf8')).map(r => [r.id, r]));

// "subject|value|note": a note means there is a choice to make; without one the fact is proposed.
const CREATORS = `
borghese-gladiator|Agasias d’Éphèse
adams-memorial|Augustus Saint-Gaudens
arc-de-triomphe|Jean-François-Thérèse Chalgrin
madonna-of-bruges|Michel-Ange
the-walking-man|Auguste Rodin
man-with-the-broken-nose|Auguste Rodin
the-burghers-of-calais|Auguste Rodin
the-shade|Auguste Rodin
saint-basils-cathedral|Postnik Yakovlev
the-veiled-virgin|Giovanni Strazza
veiled-vestal|Raffaelle Monti
discobolus|Myron
perseus-with-the-head-of-medusa|Benvenuto Cellini
the-three-graces|Antonio Canova
worker-and-kolkhoz-woman|Vera Moukhina
manneken-pis|Jérôme Duquesnoy l’Ancien
ecstasy-of-saint-teresa|Le Bernin
solomon-r-guggenheim-museum|Frank Lloyd Wright
chrysler-building|William Van Alen
marina-bay-sands|Moshe Safdie
golden-gate-bridge-building-or-site|Joseph Strauss|Ingénieur en chef ; la conception est partagée avec d’autres.
parthenon|Ictinos et Callicratès|Deux architectes : accepter l’un ou l’autre.
hagia-sophia|Anthémius de Tralles et Isidore de Milet|Deux architectes : accepter l’un ou l’autre.
palace-of-westminster|Charles Barry et Augustus Pugin|Deux auteurs : accepter l’un ou l’autre.
taj-mahal|Ustad Ahmad Lahauri|Attribution habituelle ; Wikidata donne « Ustad Isa », considéré comme légendaire.
cn-tower|John Andrews|Un des architectes du projet.
oresund-bridge|Georg Rotne|Architecte ; plusieurs bureaux ont participé.
forbidden-city-building-or-site|Kuai Xiang|Attribution traditionnelle.
borobudur|Gunadharma|Architecte légendaire.
tokyo-skytree|Nikken Sekkei|Un bureau d’études, pas une personne.
oriental-pearl-tower|East China Architectural Design & Research Institute|Un institut, pas une personne.
`;
const COLLECTIONS = `
campbells-soup-cans|Museum of Modern Art
borghese-gladiator|Musée du Louvre
the-milkmaid|Rijksmuseum
medusa|Galerie des Offices
the-surrender-of-breda|Musée du Prado
the-blue-boy|Bibliothèque Huntington
the-lady-of-shalott|Tate Britain
carnation-lily-lily-rose|Tate Britain
madonna-of-bruges|Église Notre-Dame de Bruges
the-fallen-angel|Musée Fabre
grande-odalisque|Musée du Louvre
the-coronation-of-napoleon|Musée du Louvre
the-massacre-at-chios|Musée du Louvre
saint-john-the-baptist|Musée du Louvre
winged-victory-of-samothrace|Musée du Louvre
the-angelus|Musée d’Orsay
starry-night-over-the-rhone|Musée d’Orsay
the-potato-eaters|Musée Van-Gogh
wheatfield-with-crows|Musée Van-Gogh
annunciation|Galerie des Offices
venus-of-urbino|Galerie des Offices
portrait-of-adele-bloch-bauer-i|Neue Galerie
return-of-the-prodigal-son|Musée de l’Ermitage
ecstasy-of-saint-teresa|Église Santa Maria della Vittoria
the-dog|Musée du Prado
the-goldfinch|Mauritshuis
the-scream|Musée national de Norvège
ghent-altarpiece|Cathédrale Saint-Bavon de Gand
the-hay-wain|National Gallery
the-fighting-temeraire|National Gallery
apollo-and-daphne|Galerie Borghèse
barberini-faun|Glyptothèque de Munich
transfiguration|Pinacothèque vaticane
venus-of-willendorf|Muséum d’histoire naturelle de Vienne
the-nightmare|Detroit Institute of Arts
pieta|Basilique Saint-Pierre
cafe-terrace-at-night|Musée Kröller-Müller
where-do-we-come-from-what-are-we-where-are-we-going|Musée des Beaux-Arts de Boston
ivan-the-terrible-and-his-son-ivan-on-november-16-1581|Galerie Tretiakov
perseus-with-the-head-of-medusa|Loggia dei Lanzi
adams-memorial|Cimetière de Rock Creek
great-buddha-of-thailand|Wat Muang
the-concert|Musée Isabella-Stewart-Gardner|Volé en 1990 : « conservé au musée » serait trompeur.
the-veiled-virgin|Couvent de la Présentation, Saint-Jean de Terre-Neuve|Wikidata indique la cathédrale voisine.
le-baiser|Musée Rodin|Plusieurs exemplaires.
salvator-mundi|Louvre Abou Dabi|Localisation actuelle incertaine.
`;
const PLACES = `
taj-mahal|Agra
notre-dame-de-paris-building-or-site|Paris
solomon-r-guggenheim-museum|New York
leaning-tower-of-pisa|Pise
hagia-sophia|Istanbul
palace-of-versailles|Versailles
st-peters-basilica|Vatican
cathedrale-de-chartres|Chartres
chateau-de-chenonceau|Chenonceaux
angkor-wat|Cambodge
oresund-bridge|Danemark et Suède|Le pont relie deux pays.
`;
// Single years Wikidata gives for paintings and sculptures that exist in one version.
const YEARS = ['the-milkmaid', 'the-blue-boy', 'the-lady-of-shalott', 'the-concert', 'the-fallen-angel', 'grande-odalisque', 'the-angelus',
  'the-potato-eaters', 'venus-of-urbino', 'the-veiled-virgin', 'the-coronation-of-napoleon', 'the-massacre-at-chios', 'return-of-the-prodigal-son',
  'ecstasy-of-saint-teresa', 'the-goldfinch', 'ghent-altarpiece', 'wheatfield-with-crows', 'the-fighting-temeraire', 'maman', 'lady-with-an-ermine',
  'the-nightmare', 'pieta', 'starry-night-over-the-rhone', 'cafe-terrace-at-night', 'ivan-the-terrible-and-his-son-ivan-on-november-16-1581',
  'portrait-of-adele-bloch-bauer-i', 'manneken-pis', 'annunciation', 'puppy'];

const known = new Map();
for (const e of entities) for (const n of namesOf(e)) if (!known.has(key(n))) known.set(key(n), e.id);

const rows = [];
const add = (id, predicate, value, note, targetId) => {
  const e = byId.get(id), w = found.get(id);
  if (!e || !w?.qid) throw new Error('unknown subject ' + id);
  rows.push([`c${rows.length + 1}`, id, display(e), predicate, value, targetId ?? '', note ? 'à choisir' : 'proposé',
    note ?? (w.confidence === 'check' ? 'Fiche Wikidata vérifiée à la main.' : 'Wikidata'), `https://www.wikidata.org/wiki/${w.qid}`]);
};
for (const [table, predicate] of [[CREATORS, 'created_by'], [COLLECTIONS, 'housed_in'], [PLACES, 'located_in']]) {
  for (const line of table.trim().split('\n')) {
    const [id, value, note] = line.split('|');
    if (value) add(id, predicate, value, note, known.get(key(value)));
  }
}
for (const id of YEARS) {
  const years = found.get(id)?.inception ?? [];
  if (years.length === 1) add(id, 'artwork.creation', years[0], null);
}

const esc = s => '"' + String(s ?? '').replace(/"/g, '""') + '"';
fs.writeFileSync(path.join(REVIEW, 'completion_proposals.csv'), '﻿' + [['clé', 'id', 'sujet', 'relation', 'cible / année', 'cible déjà connue', 'verdict', 'raison', 'source'], ...rows]
  .map(r => r.map(esc).join(';')).join('\r\n'));
const count = f => rows.reduce((m, r) => (m[f(r)] = (m[f(r)] || 0) + 1, m), {});
console.log(rows.length, 'rows', count(r => r[3]), count(r => r[6]), 'targets already known', rows.filter(r => r[5]).length);
