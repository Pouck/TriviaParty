# Handoff: trivia game knowledge base

Written from a claude.ai chat for a coding session in VS Code. If you use Claude Code, add a line to the project's `CLAUDE.md` pointing here, or copy this file to `CLAUDE.md`.

## Context
- Pierre's Android trivia game (Android Studio, Kotlin). Players see **French**; Pierre writes to you in English.
- The old question bank (a ~5 MB JSON file, schema v4) was cleaned and converted in the chat into this folder: entities, facts and questions, so questions can be **generated from relations** (e.g. "Qui a peint « La Joconde » ?", "Quel personnage est un proche de Tintin ?") instead of being stored one by one.
- I (the chat assistant) have **not seen the app's source code**. Everything about the app below is a proposal to verify.

## Hard requirement: the current app must stay playable
Pierre wants to keep using the app **as it is today, for fun**, while the new data and generator are built. He is not sure how to do that. Before writing any code:
1. Read the existing code: how questions are loaded, how scoring and progress are saved, which UI toolkit is used. Tell Pierre what you found.
2. Propose a way to coexist. My recommendation, to adapt after step 1:
   - Work on a **separate Git branch**; keep the main branch buildable and unchanged.
   - Give the experimental build its own identity so both can be installed side by side: a `lab` product flavor, or at least `applicationIdSuffix ".lab"`. Separate app = separate saved progress.
   - Put new code in a **new package** (e.g. `kb`) and use a **new Room database file** with a different name. Do not touch the legacy loader or the legacy JSON.
   - If a runtime switch inside the app is preferred ("Mode expérimental"), default it to **off**.
3. Acceptance check: the classic build gives the same questions, scoring and saves as before the work started.

Do **not** point the current app at the new `questions.json`: it is not a drop-in replacement. Points and ranking fields (`basePoints`, `penaltyPoints`, old reviews), legacy ids and presentation ids were removed on purpose, and ids were renamed.

## Files in this folder
| File | What it is |
|---|---|
| `questions.json` | 1,430 questions: `id`, `topics`, `subjectIds`, `categoryIds`, `prompt`, `answers`, `difficulty`, optional `explanation`, `presentations[]` (kind `guessWho` / `multipleChoice` / `textAnswer`, clues, options, `correctOptionIndex`, image settings) |
| `entities.json` | 1,508 entities: `id`, `type`, `label`, `labelFr?`, `article?`, `aliases`, `categoryIds`, `verified`, `qualifier?`, `ambiguousTitle?` |
| `facts.json` | 1,760 facts: relations (`subjectId`, `predicate`, `targetId`, `role?`), dated facts (`year`, `yearEnd?`, `approximate?`), value facts; optional `sourceUrl` |
| `categories.json` | 32-node category tree |
| `media.json` | 660 image paths linked to a subject and questions. **The image files are not included.** |
| `extracted/extracted_relations.json` | **Proposed** additions: 651 relations (363 `stated`, 288 `knowledge`), 256 new entities, aliases |
| `extracted/relation_types.json` | The 33 relation types and dated predicates |
| `extracted/phrasing.json` | French question templates (see below) |
| `tools/phrase.py`, `tools/phrasing_spec.py` | Reference Python generator for the templates, to port to Kotlin |
| `retired.json` | 11 questions removed on Pierre's decision, with full original data |
| `to_revise.json` | 12 questions flagged for a rewrite |
| `id_map.json` | New ids to original ids |
| `REPORT.md` | Detailed change log |

## Spreadsheets (in `review/`)
| File | Content | State |
|---|---|---|
| `revue_questions_decisions.xlsx` | Pierre's review of the 142 questions rated 0, 1 or 5 (column "Décision", re-rated "Note"). Already applied: the removals are in `retired.json`, the new ratings are in `questions.json`. | Done, for reference |
| `relations_a_valider.xlsx` | 651 proposed relations in 3 tabs (cited in questions / general knowledge / weak name matches) with columns "Décision" and "Correction". | **Not reviewed yet.** Nothing in it is accepted until Pierre sends back his copy. |
| `exemples_formulation.xlsx` | 374 generated French questions and the wording rules, with a "Correction proposée" column. | **Under review by Pierre.** His corrections override the templates. |

Expect updated copies of the last two from Pierre. If a copy you receive has filled-in decisions, it supersedes the one in this folder.

## Rules to respect
- Never modify the original legacy file. Removed questions live in `retired.json`.
- **`difficulty` 0-5** is Pierre's own rating: 0 = too easy or needs rework, 5 = hardest, `null` = never rated (422 questions). The planned play mode picks only a few 0/1 and 5 questions per session.
- **Extracted relations are proposals, not facts.** `basis: "stated"` means the cited `evidence` sentence appears in the question. `basis: "knowledge"` means general knowledge with no source sentence; keep it flagged and unverified until Pierre accepts it. Merge only rows he marks "Accepter" (or "Corriger" with his correction) in `relations_a_valider.xlsx`. Do not assume acceptance.
- Do not invent facts or add sources.
- Images: 274 of 660 have no credit recorded and 62 belong to subjects noted as having no open licence. Pierre must check these before the app is published or shared.

## French wording
`extracted/phrasing.json`: per relation, a list of rules; the **first** whose conditions match wins (`subjectType`, `targetType`, `role`); the last rule is a neutral default. Each rule has a template for asking for the target (given the subject) and for asking for the subject (given the target). Placeholders: `{s}` `{t}` (noun phrases; works in « guillemets »), `{de_s}` `{de_t}` (de/du/des/de la/de l'/d'), `{loc_s}` `{loc_t}` (à/au/aux/en/dans l'), `{role}`, `{role_art}`, `{role_def}`, `{s_bare}`. Gender is avoided where unknown. Skip "who made it" questions for entities with `ambiguousTitle`. `related_to` relations need hand-written questions. Pierre is reviewing `exemples_formulation.xlsx`; his corrections override the templates.

## Suggested order of work
1. Inspect the app and settle coexistence (above). Report to Pierre before changing anything.
2. Room entities and a seed importer for `entities`, `facts`, `questions`, `presentations`, `media`, `categories`, in a **new database**.
3. Kotlin port of `tools/phrase.py` (article, contraction and place-preposition helpers) with unit tests; use the reviewed `exemples_formulation.xlsx` as fixtures.
4. Question generator: relation-based questions in both directions plus the stored questions. **Distractors:** same type, preferring the same series, region or non-root category; exclude every entity linked to the target by any relation; if fewer than 3 candidates, fall back to a written-answer question.
5. Difficulty-aware sampling; then merge accepted relations.

## Known issues
- About 840 entities are question placeholders (answers like "B", "5", "Trois"), not real entities.
- French names and articles come partly from general knowledge; the article of buildings without a French name is a guess (le/la).
- 481 guess-who presentations have no text clues, only a progressively revealed image.
- Wrong answers drawn only by type and category are often too easy.
- The conversion scripts ran in the chat sandbox and are not included; this folder is the source of truth.
