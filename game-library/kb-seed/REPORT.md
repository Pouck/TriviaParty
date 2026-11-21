# Trivia question bank: cleaned seed data (first pass)

Source: questions.json (schema v4) + your decisions in revue_questions (2).xlsx. Nothing in the original was modified.

## Files
| File | Content |
|---|---|
| categories.json | 32 category nodes (id, label, parentId) |
| entities.json | 1,520 subjects (id, type, label, aliases, categoryIds, verified) |
| facts.json | 1,779 facts in one table: relations (targetId), text facts (value + role + sourceUrl), dated facts (yearFrom/yearTo) |
| questions.json | 1,430 questions, each with its presentations (written / guess-who / multiple choice) |
| media.json | 660 image paths linked to a subject and the questions that use them |
| to_revise.json | 12 questions flagged for a rewrite, with reasons |
| retired.json | the 11 removed questions, complete original data (original ids), with reason and rating |
| id_map.json | new ids -> original ids (questions also list their legacy ids), for traceability |

## IDs and fact format (v2)
- Entity ids are readable slugs of the label: `edvard-munch`, `campbells-soup-cans`. Where two entities share a name, the type is added (`marsupilami-franchise`) or a number.
- Question ids are `<topic>-<first answer>`: `architecture-la-tour-eiffel`, with a number added only when two questions collide (74 cases).
- Facts and presentations no longer have ids (a fact is identified by subject + predicate + value or target; a presentation by its position in the question).
- Dated facts are now `year`, plus `yearEnd` only for a range (2 cases) and `approximate: true` only for "circa" (2 cases). Removed: yearFrom/yearTo duplicates, precision, sourceName, milestone, empty fields.
- Generic roles on image-credit facts ("image credit; not necessarily subject creator" etc.) were dropped because the predicate already says it. Licence notes are kept.
- Still redundant, left for you to decide: 600 of 620 title/name facts repeat the entity label. They carry a sourceUrl, so I kept them.

## Relations between subjects (v3)
- The old game stored most knowledge as clue sentences, not as links. Example: "Nous affrontons souvent Lucky Luke." is the only trace of the Daltons-Lucky Luke tie, and `les-dalton` had no facts at all.
- Real connectivity is low: 842 of 1,520 entities are question placeholders and 840 of them have no relation; only 325 of 1,430 questions have a subject linked to anything.
- Fixed from the data itself: "Manga" was used as a franchise (29 links). 24 characters now point to their real series (Dragon Ball, One Piece); 5 (Naruto, Kakashi, Itachi, Sakura, Edward Elric) were left with the category literature.manga only, since their series is not in the data. One Piece was a placeholder and is now a franchise.
- liens_a_valider.xlsx: 51 suggested links found by matching known names in clues and explanations (14 part_of_franchise, 8 created_by, 29 related_to), each with its source sentence. None were added automatically.

## Cleanup and relations (v5)
- **Labels**: 116 entity labels carried image descriptions ("Hawkeye — official Marvel character image") and were cleaned; 92 ids were renamed to match. Where two entities share a name (Mars the god / the planet), a `qualifier` field keeps them apart.
- **Duplicates merged (10)**: five buildings typed as cities (Golden Gate Bridge, Forbidden City, Alhambra, Sydney Opera House, Colosseum), Easter Island, The Creation of Adam, the two John F. Kennedy entries, Cyclope, La guitare. One wrong link from the original data was removed (Sunflowers -> Tintin).
- **Not changed**: about 840 entities are question placeholders (answers like "B", "5", "Trois") and are not real entities.
- **Extracted relations**: 651 proposed facts across Comics/manga, Architecture, Arts and History, with 256 new entities (75 persons, 44 cities, 29 countries, 21 museums, 18 styles...). They are in `extracted/extracted_relations.json`, NOT merged into facts.json, and listed in relations_a_valider.xlsx.
  - **363 "stated"**: the cited sentence appears in the question (checked by script, not my reading of it).
  - **288 "knowledge"**: from general knowledge, with no source sentence (museum, city, style, year, architect for works whose questions only show an image). They must be checked before use.
  - 143 are dated facts (`year`, optional `yearEnd`, `approximate`), usable for chronology questions. 119 relations link entities from different top-level categories.
- `extracted/relation_types.json` now defines 33 relation types plus the dated predicates, each with French wording and question templates.
- Open: distractors need same-series or same-region candidates; the knowledge tier needs your review; Geography, Science, Music, Literature, Cinema and the other categories are not extracted yet.

## French wording layer (v6)
- `extracted/phrasing.json` holds the question templates: type- and role-aware ("Qui a peint…", "Qui a sculpté…", "Qui a conçu…", "Qui a écrit…"; "Comment s’appelle le chien de…"; "Qui est le cuisinier de…"), in both directions, plus 23 dated templates. The first matching rule wins; the last rule of each relation is a neutral default.
- Entities used in relations now carry `labelFr` (French display name, 121 entities), `article` (le/la/l’/les or empty) and, for 3 works whose titles collide (e.g. Le Baiser), `ambiguousTitle`. French names for works and buildings come from general knowledge and must be reviewed.
- Gender-neutral wording is used where gender is unknown ("Quelle personnalité est née à…", "Quel est le lieu de naissance de…"); places use à / au / aux / en / dans l’.
- `tools/phrase.py` and `tools/phrasing_spec.py` are the reference generator (to be ported to Kotlin). `exemples_formulation.xlsx` lists 374 generated questions and the rules.
- Defaults still guessed: the article of buildings without a French name (le/la), and `related_to` relations, which need hand-written questions.

## What changed
- Removed (archived in retired.json): 8 "Supprimer", 2 "Trop difficile", 1 "Trop facile".
- Difficulty = your 0-5 rating (6 re-ratings from your sheet applied). 422 questions have no rating (null).
- Dropped: legacyIds, legacyReviews, legacyCategory, legacyPackageId, basePoints, penaltyPoints, review history, revision history.
- Clues, options, image settings are now resolved per presentation (question-level defaults merged in). "A — " prefixes removed from options.
- 11 placeholder entities that belonged only to removed questions were dropped. Facts from imageFacts were not duplicated (they repeat the subject facts).

## Checks passed
No duplicate IDs; every subject and fact target resolves; every category id exists in the taxonomy; every multiple-choice correct index is valid and its option text matches a stored answer (17 map-letter questions with randomVariants were excluded from that text check).

## Open issues
1. **Image credits and licences.** 274 of 660 images have no credit fact recorded for their subject. 62 images belong to subjects whose notes say "no open license indicated" or "not an open image license". Check these before publishing; I can't judge the legal position.
2. **Rewrites.** 12 flagged: 5 rated 0 (author or main character named too early), 1 marked Réviser, and 7 whose last clue appears to contain the answer. The leak check is a simple text match: it also catches common words (e.g. "Belle", "Mars"), so review each.
3. **Image-only guess-who.** 481 guess-who presentations have no text clues, only a progressively revealed image (imageRevealMode / imageRevealSteps). They need their image files.
4. **Thin knowledge graph.** Relations are mostly created_by and part_of_franchise. Movement, museum and most dates are absent, so the full painting clue chain needs outside data (e.g. Wikidata).
5. **Not done yet:** French/English cleanup of fact titles, regeneration of multiple-choice distractors, near-duplicate detection (e.g. two Bovary questions), Room entity definitions.
