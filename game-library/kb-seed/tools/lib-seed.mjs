// Loads the knowledge-base seed with its overlays the way KnowledgeBase.fromSeed does, plus the
// unmerged relation proposals, for the audit and verification scripts. Read-only.
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

export const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '../../..');
const SEED = path.join(ROOT, 'app/src/main/assets/kb-seed');
const read = file => JSON.parse(fs.readFileSync(file, 'utf8'));
export const seedFile = (name, fallback = []) => {
  const file = path.join(SEED, name);
  return fs.existsSync(file) ? read(file) : fallback;
};

/** Same expansion as NamePattern: "[x] y" and "[x/y] z". */
export function expand(pattern) {
  const m = pattern.match(/\[([^\]]*)\]/);
  if (!m) return [pattern.replace(/\s+/g, ' ').trim()];
  const choices = m[1].includes('/') ? [...m[1].split('/'), ''] : [m[1], ''];
  return [...new Set(choices.flatMap(c => expand(pattern.slice(0, m.index) + c + pattern.slice(m.index + m[0].length))))];
}

/** Same comparison as AnswerMatcher.key. */
export function key(text) {
  return String(text ?? '').trim().toLowerCase().normalize('NFD').replace(/\p{Mn}+/gu, '')
    .replace(/ø/g, 'o').replace(/œ/g, 'oe').replace(/æ/g, 'ae').replace(/ß/g, 'ss')
    .replace(/[’‘`]/g, "'").replace(/'/g, "' ")
    .replace(/[\s\-‐‑–—_]+/g, ' ').trim()
    .replace(/^((le|la|les|un|une)\s+|l'\s*)/, '').replace(/\s+/g, ' ').trim();
}

export function load({ proposals = false } = {}) {
  const dropped = new Set(seedFile('dropped.json'));
  const names = new Map(seedFile('names.json').map(n => [n.id, n]));
  const mediaSubjects = new Map(seedFile('media_subjects.json').map(m => [m.path, m.subjectId]));
  const extracted = read(path.join(ROOT, 'game-library/kb-seed/extracted/extracted_relations.json'));
  let entities = [...seedFile('entities.json'), ...seedFile('entities_extra.json')];
  let facts = [...seedFile('facts.json'), ...seedFile('facts_extra.json')];
  if (proposals) {
    const have = new Set(entities.map(e => e.id));
    entities = entities.concat(extracted.newEntities.filter(e => !have.has(e.id)).map(e => ({ ...e, proposed: true })));
    facts = facts.concat(extracted.relations.map((r, i) => ({ ...r, row: i + 1 })));
  }
  const merged = new Map(seedFile('merged.json').map(m => [m.from, m.into]));
  const target = id => merged.get(id) ?? id;
  const factKey = f => JSON.stringify([f.subjectId, f.predicate, f.targetId ?? null, f.value ?? null, f.year ?? null]);
  const removed = new Set(seedFile('facts_removed.json').map(factKey));
  const all = entities.filter(e => !dropped.has(e.id)).map(e => ({ aliases: [], categoryIds: [], ...e }));
  entities = all.filter(e => !merged.has(e.id)).map(base => {
    const same = all.filter(e => target(e.id) === base.id && e.id !== base.id);
    const aliases = [...base.aliases, ...same.flatMap(e => [e.labelFr, e.label, ...e.aliases])].filter(Boolean);
    const categoryIds = [...new Set([...base.categoryIds, ...same.flatMap(e => e.categoryIds)])];
    const n = names.get(base.id);
    if (!n) return { ...base, aliases: [...new Set(aliases)], categoryIds };
    return {
      ...base, categoryIds, type: n.type || base.type, article: n.article || base.article,
      labelFr: n.labelFr || base.labelFr, originalTitle: n.originalTitle || base.originalTitle,
      revealName: n.revealName || base.revealName,
      aliases: [...new Set([...aliases.filter(a => !(n.removeAliases ?? []).includes(a)), ...(n.aliases ?? []).flatMap(expand)])],
    };
  });
  facts = facts.filter(f => !removed.has(factKey(f)) && !dropped.has(f.subjectId) && !dropped.has(f.targetId))
    .map(f => ({ ...f, subjectId: target(f.subjectId), ...(f.targetId && { targetId: target(f.targetId) }) }));
  const questions = seedFile('questions.json').map(q => ({ ...q, subjectIds: q.subjectIds.filter(i => !dropped.has(i)).map(target) }));
  const media = seedFile('media.json').map(m => ({ ...m, subjectId: target(mediaSubjects.get(m.path) ?? m.subjectId) }));
  return { entities, facts, questions, media, extracted, byId: new Map(entities.map(e => [e.id, e])) };
}

export const display = e => e.labelFr || e.label;
/** Every name the entity answers to. */
export const namesOf = e => [...new Set([display(e), e.label, e.originalTitle, ...(e.aliases ?? [])].filter(Boolean))];
