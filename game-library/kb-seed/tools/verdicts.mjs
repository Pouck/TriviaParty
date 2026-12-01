// Turns review/verification.json plus the hand-checked exceptions below into one verdict per
// relation proposal: review/relations_verification.csv. Nothing is merged. Usage: node verdicts.mjs
import fs from 'node:fs';
import path from 'node:path';
import { ROOT } from './lib-seed.mjs';

const REVIEW = path.join(ROOT, 'game-library/kb-seed/review');
const read = f => JSON.parse(fs.readFileSync(f, 'utf8'));
const { results } = read(path.join(REVIEW, 'verification.json'));
const proposals = read(path.join(ROOT, 'game-library/kb-seed/extracted/extracted_relations.json'));

/** Rows judged by hand, by page key (r<index> in revue_relations.html). */
export const REJECT = {
  r67: 'Créateur dans l’histoire seulement : le principal Yaga fabrique Panda. L’auteur est Gege Akutami.',
  r106: 'Faux : le Panthéon n’est pas dans le Colisée.',
  r176: 'Faux : le Stade national de Pékin n’est pas dans la Cité interdite.',
  r466: '1870 est l’année du transfert de la Terre de Rupert, pas une date de la Compagnie (fondée en 1670).',
  r490: 'Riel était secrétaire du Comité national des Métis ; John Bruce le présidait. Riel a présidé le gouvernement provisoire.',
  r550: 'Orléans est sur la Loire, pas « dans » la Loire. À reprendre avec une relation « ville sur un fleuve ».',
};
/** Correct as far as I know, but neither Wikidata nor the article settled it automatically. */
const BELIEVED = ['r78', 'r79', 'r132', 'r278', 'r455', 'r471', 'r472', 'r477', 'r533', 'r547', 'r646', 'r411', 'r462'];

// Properties that express each relation; a Wikidata link through anything else was read by hand.
const OK = {
  created_by: ['P170', 'P50', 'P84', 'P287', 'P86', 'P175', 'P61', 'P178', '^P800', 'P112', 'P1779'],
  part_of_franchise: ['P1441', 'P1080', 'P8345', 'P361', 'P179', '^P674', '^P527', 'P5800', 'P463', '^P1445'],
  located_in: ['P131', 'P17', 'P276', 'P361', 'P706', 'P30', '^P150', '^P527', '^P1376', 'P1376', 'P159', 'P206', 'P4552', '^P36', '^P1383'],
  housed_in: ['P195', 'P276', '^P527', 'P127'], member_of: ['P463', 'P361', '^P527', 'P54', 'P102', '^P1308'],
  leader_of: ['P39', '^P35', '^P6', 'P598', '^P488', '^P1037', 'P488', 'P1001', '^P169', '^P112'],
  friend_of: ['P3342', 'P1327'], rival_of: ['P7047', 'P1327', 'P3342'], enemy_of: ['P7047', '^P7047'],
  parent_of: ['P40', '^P22', '^P25', '^P40'], spouse_of: ['P26', 'P451'], partner_of: ['P1327', 'P451', 'P26'],
  mentor_of: ['P802', '^P1066', '^P737'], in_style: ['P135', 'P149', 'P136'], depicts: ['P180', 'P547', 'P921'],
  capital_of: ['P1376', '^P36'], built_for: ['P547', 'P793', '^P793'], commissioned_by: ['P88', 'P1431'],
  born_in: ['P19'], named_after: ['P138'], successor_of: ['P1365', '^P1366', 'P155'], founded_by: ['P112'],
  part_of: ['P361', '^P527', 'P131'], killed: ['^P157', 'P157'], appears_in: ['P1441', '^P674'], same_person_as: ['P460', 'P1889'],
};
const verdict = r => {
  const k = 'r' + (r.row - 1);
  if (REJECT[k]) return ['rejeter', REJECT[k]];
  if (BELIEVED.includes(k) || r.status === 'unconfirmed') return ['à confirmer', 'Non confirmé en ligne ; je le crois correct.'];
  if (r.status === 'wikidata-chain') return ['confirmé', 'Wikidata (lieu englobant)'];
  if (r.status === 'wikidata') return !r.targetId || r.predicate === 'related_to' || r.properties.some(p => OK[r.predicate]?.includes(p))
    ? ['confirmé', 'Wikidata'] : ['confirmé', 'Lien Wikidata indirect, relu à la main'];
  return ['confirmé', 'Phrase de l’article Wikipédia, relue à la main'];
};

const esc = s => '"' + String(s ?? '').replace(/"/g, '""') + '"';
const rows = results.filter(r => r.row).map(r => {
  const [v, why] = verdict(r);
  const link = r.evidence ? `https://${r.evidence.lang}.wikipedia.org/wiki/${encodeURIComponent(r.evidence.title.replace(/ /g, '_'))}` : r.subjectQid ? `https://www.wikidata.org/wiki/${r.subjectQid}` : '';
  return ['r' + (r.row - 1), r.subject, r.predicate, r.target ?? r.year, r.role, v, why, r.evidence?.sentence?.replace(/\s+/g, ' ') ?? '', link];
});
const checked = new Set(results.filter(r => r.row).map(r => r.row));
const skipped = proposals.relations.length - checked.size;
const order = { rejeter: 0, 'à confirmer': 1, confirmé: 2 };
rows.sort((a, b) => order[a[5]] - order[b[5]] || Number(a[0].slice(1)) - Number(b[0].slice(1)));
fs.writeFileSync(path.join(REVIEW, 'relations_verification.csv'), '﻿' + [['clé', 'sujet', 'relation', 'cible / année', 'rôle', 'verdict', 'raison', 'phrase', 'source'], ...rows].map(r => r.map(esc).join(';')).join('\r\n'));
console.log(rows.reduce((m, r) => (m[r[5]] = (m[r[5]] || 0) + 1, m), {}), 'not checked (value rows, repeats):', skipped);
