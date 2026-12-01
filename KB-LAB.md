# Knowledge-base lab: coexistence with the classic game

Work on the knowledge base lives on branch `feature/knowledge-base`. `main` stays buildable and unchanged.
Full background and rules: `game-library/kb-seed/HANDOFF.md` and `REPORT.md`.

## What the classic game uses (unchanged)
- Question bank: `game-library/bank/questions.json` (schema 4), loaded through `CanonicalQuestionBank` / `QuestionBankRepository`.
- Saves: `host-review.json` (`HostReviewStore`), SharedPreferences `host-audio`, imported packages in `filesDir/game-packages`.
- App id `com.example.triviaparty`. No Room database, no product flavours.

## What the lab adds (isolated)
- Package `com.example.triviaparty.kb`: models, `KnowledgeBase` (indexes + integrity checks), `KbFeature` switch.
- Data: `app/src/main/assets/kb-seed/` (categories, entities, facts, questions, media). Read-only; read by nothing in the classic game.
- Reference material (relations proposals, phrasing templates, review sheets, Python generator): `game-library/kb-seed/`.
- Switch: `KbFeature` (SharedPreferences `kb-lab`, key `experimental_mode`), **off by default**. While off, nothing loads the kb package.

## Rules
- Do not point the classic loader at the seed `questions.json`; it is not a drop-in replacement.
- Do not modify the classic bank files **until the question generator is ready** (temporary). The goal after that is to trim the classic game, not to keep overlays on top of old data. The lab's images are in `game-library/bank/media/`, so they must be kept or moved. Removed questions live in `game-library/kb-seed/retired.json`.
- Relation proposals are merged only after review; see "Review decisions applied" below.
- A separate `.lab` application id was deliberately not used: Google Cast is registered against `com.example.triviaparty`.

## Baseline (before the lab)
- Classic code at commit `0c8c106` on `main`; the full unit-test suite passed.
- Classic bank at that commit: 1,441 questions, 1,531 subjects (schema 4).
- Acceptance check: after any lab change, `./gradlew :app:testDebugUnitTest` still passes and no classic file under `game-library/bank/` or `app/src/main/java/.../data/` changed.

## Phrasing (French question wording)
- `kb/Phrasing.kt` is a Kotlin port of `game-library/kb-seed/tools/phrase.py`; rules live in `assets/kb-seed/phrasing.json`.
- `PhraserGoldenTest` compares it with the Python output for every seed relation plus the proposed relations (1,059 cases, 1,865 questions; fixture `app/src/test/resources/kb/phrasing-golden.json`). The Python output itself reproduces `exemples_formulation.xlsx` (374/374 rows).
- Pierre's corrections in that sheet (column "Correction proposée") are not filled in yet; when they are, they override the templates and the golden fixture must be regenerated.

## Tests
- Unit tests now run one JVM per test class (`forkEvery = 1` in `app/build.gradle.kts`): `QuestionBankRepository` is a global singleton and class order used to change results.

## Question generator (`kb/QuestionGenerator.kt`)
- Turns every relation fact into questions in both directions using `Phraser`; 733 questions from the seed, 724 multiple choice (4 options), the rest written-answer.
- Distractors: same type as the answer; ranked by same fact role (e.g. other architects), same franchise, then shared category. Never an entity linked to the answer or to the asked-about entity by any relation, never a question placeholder or a duplicate of the answer's name or aliases. Fewer than 3 candidates: written-answer fallback.
- Entities named "Unknown" are skipped (data gap in the seed).
- Dated facts and hand-written (`related_to`) questions are not generated yet.
- Known limit: the seed does not list every true relation, so a distractor can occasionally be a correct answer the data does not know about.
- Tests: `QuestionGeneratorTest` (ids unique, no linked distractors, written fallback, franchise preference).

### Suffixes and ambiguous titles
- Answers and options use `plainName`: a trailing "(Botticelli)" is dropped for works and sites (it clashed with the other options and could give the answer away). People keep theirs. The plain title is an accepted written answer. Two works with the same plain title are never offered together.
- A work flagged `ambiguousTitle` is not asked "who made it?" with its title in the prompt. If it has an image, an image variant is generated instead ("Qui a peint ce tableau ?", direction `→ cible (image)`) and `GeneratedQuestion.imagePath` says which image the game must show. Whether to play it that way is the game's decision; the generator only guarantees the prompt is not ambiguous.
- Only the "who made it" wording is derived for the image variant; other templates are not (returns nothing rather than guessing).
- Spoiler rule: a question whose prompt, options or answer contains the work's name (display name, plain title, label or alias) has `showsSubjectTitle = true` and must never be played with that work's image revealed. Image questions are generated only when the title is absent everywhere; otherwise they are dropped. (Tests: `imageQuestionsNeverNameTheWorkAndTitleQuestionsAreFlagged`, `imageQuestionIsDroppedWhenItsAnswerWouldSpoilTheTitle`.)

### The pool is every angle; sampling is separate
- `generateAll` returns the full pool of valid questions. For one subject that can include: relation asked with the title shown, relation asked with the image shown ("Qui a peint ce tableau ?", "Quel est le style de cette sculpture ?"), the reverse direction, and identification ("Quel est le titre de ce tableau ?"). Each has an `angle` and unique id.
- The image variant exists for every entity with an image (not only ambiguous titles). Ambiguous titles are the only ones whose title-shown "who made it" is suppressed.
- Spoiler rule refined: an image question never names the work, except identification where the title is the answer (only its prompt must be clean).
- Seed pool today: 1,475 questions (364 relation→target, 369 relation→subject, 277 relation→target with image, 465 identification).
- Picking among angles, and keeping one subject's angles from giving each other away in the same game, is the sampler's job (not built yet). A style angle needs `in_style` facts, which exist only in the unmerged proposals.
- Distractors for relation questions now prefer entities that play the same role towards the same kind of subject (another comic author for a character question, not a painter). Image wording: sculpture -> "cette œuvre", building -> "cet édifice".
- Data issues seen when reviewing samples (not fixed, belong to the seed): animals, landscapes and many sculptures have no `labelFr` so English names reach French players; some question-anchors typed as buildings are really countries or rivers ("Cambodge", "Le Cher") and show up as building options; odd labels such as "Jan van Eyck / Presumably Hubert van Eyck" and the partial creator "Gos".

### Names: French by default, original title for foreign works
- Rule: questions and answers are in French. A work whose original title is in another language is named « Original » (Titre français) where the question names it, shown as "Original (Titre français)" among options, and either title (plus the stored label and aliases) is accepted as a written answer. If no original title is recorded the French name is used alone.
- Data: entities gain optional `originalTitle` / `originalLanguage`. The seed does not say which works are foreign originals, and its `label` is not reliably the original (the Botticelli Venus label is an English description), so nothing is inferred.
- Review sheet `game-library/kb-seed/review/noms_a_completer.csv`: the 576 real entities without a French name (197 high priority: works, animals, places, styles; 379 low: people, characters, franchises, mostly already French). Columns to fill: titre français, titre original, langue d'origine. Placeholder anchors are excluded.
- Reviewed answers go in `assets/kb-seed/names.json` (optional overlay, `[{id, labelFr, originalTitle, originalLanguage}]`), applied on load; the seed files stay untouched.

### Web-sourced name proposals
- `game-library/kb-seed/review/noms_propositions.csv`: proposals for the 197 high-priority rows of `noms_a_completer.csv`, produced by `tools/lookup-names.mjs` (English Wikipedia title -> French language link and Wikidata French label; only entity names are sent). Columns added: source, confiance (Haute/Moyenne/Faible/Aucune), décision (blank, for Pierre).
- These are proposals, not facts: nothing is merged into `names.json` until a row is marked accepted. Wikipedia/Wikidata often give the Latin name for animals (left blank), and search-based matches (Faible) are sometimes wrong.
- Original titles are proposed only for books and films: Wikidata gives an English title for many paintings that are not English works, and visual art has no original language.

### Second lookup pass (blank rows)
`tools/retry-blank-names.mjs` retries rows left blank: it picks the article by entity type
(planet, mythology, painting...) instead of stopping at a disambiguation page, then tries French
Wikipedia directly for labels that are already French. Wikipedia's own "(…)" suffix is stripped from
the proposed name. 11 more rows filled; they are marked "deuxième passe" and rated Moyenne.

### Dropped entities (`dropped.json`)
Five placeholder answers that are sentences, not things ("Un clocher", "Spectacles et combats",
"Un oculus circulaire", and two long explanations) are removed at load time. The seed is untouched;
the original hand-written questions still exist. The remaining incomplete placeholders (Le Pérou,
L'Égypte, Le bouddhisme...) are the targets of proposed relations (`machu-picchu located_in le-perou`
etc.) and become whole once those proposals are merged.

### Images re-pointed to what they show (`media_subjects.json`)
31 images were attached to the *answer* of a question ("Le Pérou" for a photo of Machu Picchu)
instead of the photographed thing. The same image also served a "Qui suis-je ?" question whose subject
is the real one, so the rule is: an image belongs to the subject of its "Qui suis-je ?" question.
The overlay lists path -> subject; the seed is untouched. One image (Sonic / hedgehog) has two
candidate subjects and is left as is. Images of dropped placeholders (Colosseum, Pisa tower) are
rescued this way. With the proposed `located_in` relations merged, "Dans quel pays se trouve ce site ?"
becomes an image question on Machu Picchu.

### Core name, full name and accepted answers (`names.json`)
A name has three roles. `labelFr` is the core name: shown in questions and options and the minimum a
player must give. `revealName` is the full form shown when the answer is revealed ("Autruche d'Afrique").
`aliases` are other accepted answers; a pattern such as `Tortue [verte] [de mer/marine]` expands to every
combination (`NamePattern`). Generated questions carry `reveal` for the full form. First batch: 25 rows
decided by hand in `review/update.csv`.

### Review sheet revision (names)
`noms_propositions.csv` now carries four extra columns: nom affiché (core), nom complet (reveal),
autres réponses acceptées, statut. "homonymie" was a lookup-tool artifact (a Wikipedia disambiguation
page); it is gone. A homonym remark now appears only when another entity in the base shares the name
(Mars god/planet, Mercure god/planet; Le Cri / The Scream is a duplicate to merge). 68 more names are
applied in `names.json` (93 in total, including the 25 you decided); 11 web proposals are marked
rejected (wrong article); 8 are left "à vérifier". The phrasing golden test loads the raw seed without
the names overlay, since the Python reference does not know it.

## Review of the name page (revue_noms_decisions.csv)

The HTML review produced 37 comments and no drop-down decisions; they were applied to `names.json` (now 113 entries):
core/full/alias splits for the event photos (Éclipse, Geyser, Ouragan, Tornade, Vêlage, Feu de forêt, Éruption volcanique),
extra accepted answers (Gherkin, Casa Batlló, Pedrera, Porte de l'Ouest, Istamboul, Lac Louise, Vierge de pitié...),
Serpentaire as the core name of the secretarybird, and "L'Ombre" for The Shade.
Not changed: proposals the user called invalid (Grenade, Ming et Qing, L'Île-du-Prince-Édouard, Le Nunavut, Puppy, Salvator Mundi);
La Chine is still unclear (painting or country?).
General rules from the review are implemented in `AnswerMatcher` (accents and special letters, hyphens, apostrophes, leading article
never matter). The engine's answer validation should use it; the generator's own `normalize` is unchanged.
The raw export is kept as `game-library/kb-seed/review/revue_noms_decisions.csv`.

## Second review round ("left unchanged" entries)

Checked against the questions and images: Grenade (the Spanish city; the image is the Alhambra), Ming et Qing, L'Île-du-Prince-Édouard,
Le Nunavut, La Chine (the country), Puppy and Salvator Mundi keep their names; the web proposals were the wrong part.
Applied: "Le Sauveur du monde" alias for Salvator Mundi, "Autoportrait (1889)" as reveal name of the Van Gogh self-portrait,
Alhambra and Forbidden City images re-pointed to their own entities (`media_subjects.json`), and Puppy created by Jeff Koons.
Two new optional overlays: `entities_extra.json` and `facts_extra.json` add entities and facts on top of the seed (seed files untouched).

## Third review round ("à vérifier" rows)

Cattle is named "Vache" (aliases Bétail, Bovin: the only question is Jack and the Beanstalk); Goat stays "Chèvre";
Château de Chambord loses its article; the New York Guggenheim is "Musée Guggenheim de New York" (reveal "Musée Solomon R. Guggenheim");
Campbell's Soup Cans accepts "Boîtes de soupe Campbell". Burj Al Arab, Le Cher, La France and Le Yukon keep their names; Beryl was settled earlier.

## Coverage test and relation review comments

`QuestionCoverageTest` measures how many original questions the generator can rebuild (report in `app/build/reports/kb-coverage/`).
The answers to the relation review comments are in `game-library/kb-seed/review/analyse_commentaires.md`.
The generator now drops questions whose prompt contains the answer. No relation proposal has been merged.


## Verification pass (duplicates, facts, aliases)

- New overlays: `merged.json` (`[{from, into}]`: names, categories and facts move to `into`) and `facts_removed.json`
  (facts matched on subject, predicate, target, value, year). `names.json` rows may also set `type`, `article` and
  `removeAliases`. One row is kept per relation triple, preferring the one with a role.
- Scripts in `game-library/kb-seed/tools/`: `lib-seed.mjs` (seed plus overlays, mirrors `fromSeed`), `wiki.mjs` (batched,
  cached Wikidata/Wikipedia client; only entity names and public ids are sent; `KB_CACHE` names the cache folder),
  `verify.mjs` -> `review/verification.json`, `verdicts.mjs` -> `review/relations_verification.csv`,
  `complete.mjs` -> `review/completion.json`, `completion-proposals.mjs` -> `review/completion_proposals.csv`.
- The hand judgments live in `verdicts.mjs` and `completion-proposals.mjs`. Neither CSV is merged into the lab.
- `QuestionCoverageTest` leaves out proposal rows marked "rejeter".
- Findings: `review/analyse_commentaires.md`, section 3.
- Decision page: `tools/build-decisions-page.mjs review/revue_decisions.html` (paths under `game-library/kb-seed/`); its export is `revue_decisions_reponses.csv`.

## Review decisions applied (2026-11-30)

Source: `game-library/kb-seed/review/revue_decisions_reponses.csv`.

- Merged into `entities_extra.json` / `facts_extra.json`: 641 reviewed relations, the replacements for the rejected rows,
  the approved missing facts and the Gizeh chain. Not merged: row r646 (no decision) and the three unchecked value rows
  (r288, r290, r293). Proposed aliases were not reviewed and are not merged. `extracted/extracted_relations.json` is now
  history; `verify.mjs`, `verdicts.mjs` and `complete.mjs` load it on top of the lab and would double count.
- New relation `on_river`.

## Naming things in questions

- A work always says what it is (`kinds` in `phrasing.json`: "le tableau « … »"). An entry whose type word is wrong
  sets `kind` in `names.json` ("une fresque", "une estampe"; empty for none).
- Other things say it only when something else has the same name (`sharedKinds`, `KnowledgeBase.sharesName`).
- Wording can depend on the answer ("Dans quel musée" only for museums, otherwise "Où").
- Several right answers: every such question accepts any of them. For two or three co-creators or countries there is also
  a harder question that needs all of them (`GeneratedQuestion.answersNeeded` / `requiredAnswers`); the engine that
  validates answers must honour those fields.
- `QuestionWordingTest` fails when new data breaks these rules. Run it after each expansion.
