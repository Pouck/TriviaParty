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

## Questions the generator cannot rebuild (review of 2026-12-01)

Coverage level 5 (687 original questions, answer not a typed entity) sorted into 15 groups in
`game-library/kb-seed/review/revue_questions.html`; full list in `questions_non_reproductibles.csv`; the user's export is
`revue_questions_reponses.csv`. Decisions: every group takes the recommended treatment (add to the base: places, people,
works and characters, myth, history, "specific question with clues", science proper names; new shape: hand-written
"Qui suis-je ?", definitions, objects/materials/symbols; keep hand-written for now: visual puzzles, logic, map letters,
counting, long explanations). 36 individual questions are retired (listed as `question … drop` in the CSV); retiring a
question does not retire its facts, which may still support other questions. Nothing was removed from the classic bank
(temporary rule). Dates: exact year only for 1492, 1776, 1789 (Révolution, Bastille), 1793 (Louis XVI) and the added
events Charlemagne 800, Hastings 1066, Constantinople 1453, Jules César -44, Québec 1608, plaines d'Abraham 1759; every
other pre-1800 fact is asked as a century or era; 1800 and later, exact year.

### TODO (user notes, review of 2026-12-01)

Content
- Music needs contemporary content: rock, pop, Québec singers and groups.
- Add Norse mythology. Thor is not only Marvel: tie characters to their source, not only to a franchise.
- Characters are tied too strictly to a film (Harry Potter, Frodo): they belong to the book too. Same for the original
  name: "Frodon Sacquet" in French; "Frodo" is the likeliest answer and must be accepted (unless the question asks for
  the family name).
- Books (and films) need a short plot synopsis as a relation, to generate varied questions.
- Famous excerpts from poems, plays, films: identify the title, author, or event/place (e.g. "La Bohème" → Rimbaud's
  death).
- Science is weak: most questions too easy (microscope), some too hard (BCG vaccine).
- Modern dates that are mere nuggets (Palme d'or 1994) are too specialized to be an answer on their own.

Formats
- Visual charades are images like the others, only not revealed gradually. Some (capitals) already match an existing entity
  and just add another picture.
- Maps: show every country of a continent with a tag (not four); MCQ with a limited set of tags, or "identify this tag".
  Flip relations: "in which continent is X", "which of these is not in continent Y".
- Common objects and well-known animals are only valid as a picture reveal; as a text question they are too easy.
- Too-niche answers (e.g. "which beings could be tried in medieval France for harming someone") belong in true/false or MCQ.
- Hard-to-guess answer shapes (Guernica palette) are better as MCQ.
- Answers with several parts ("Québec et Ontario"): "et" must be optional when typing.

Quality
- Imprecise answers: "hero → Heracles" also fits Hercules; "Bête du Gévaudan" also "loup du Gévaudan".
- Some kept questions give away their answer (Phantom of the Opera).
- "Qui suis-je ?" clue lists are hard to judge without the clues; some are probably too easy.
- The facts finally retained must be validated, as for the first set.
- Watch the "same as the group" default: inside one group, rows suit different relations. Review per row, not only per group.

### Places added (2026-12-01)

First of the "add to the base" groups. Script: scratchpad `places.py` (not kept; the result is in the overlays).
- 31 entities (cities, countries, continents, regions) and 119 facts in `entities_extra.json` / `facts_extra.json`; 40 existing
  anchors retyped in `names.json` (rivers, islands, mountain ranges, landscapes, continents, cities).
- New relation `near` ("Près de quelle ville…"); new types `river`, `island`, `mountain-range`, `continent`.
- New wording rules in `phrasing.json` (and `phrasing_spec.py`): city on an island ("Sur quelle île se trouve Tokyo ?"), country
  on a continent ("Sur quel continent situe-t-on …"), summit in a range, range in a country, capital of a province or territory.
  Continents say "en Europe" (`Phrasing.kt` and `phrase.py` `loc`).
- Every country already in the base is placed on a continent; Russia and Turkey on two (answers "Europe et Asie").
- Coverage of the places group: 46 questions, 37 now rebuilt, 3 retired by the user, 6 still missing: Arctic Ocean, New
  Brunswick/Nova Scotia isthmus, 110th meridian, North Sea, Mediterranean, equator. They need a `borders` / `separates`
  relation (two things on either side of a sea or line).
- Questions like "Quelle ville se trouve en Australie ?" have an open set of right answers: serve them as multiple choice only.
- Duplicate check by name found `london` (already Londres), `lamerique-du-nord` and `forest` (the Amazon forest, now "forêt
  amazonienne", alias Amazonie): reused, not duplicated. Do the same name check for every group still to come.
- The new facts are unverified; they go through the verification pass with the rest of the retained facts.

### "Which of these is not …" and `borders` (2026-12-02)

Naming one of several known right answers is too easy, so the one-of-n questions ("(une réponse suffit)") are gone wherever a
rule has odd-one-out wording (`oddSubject` / `oddTarget` in `phrasing.json`; lab extension, the Python reference ignores them):
- three or more known answers: "Lequel de ces pays ne se trouve pas en Asie ?" = three right options and one intruder;
- two or three co-creators or countries: only the written "(N réponses)" form, which needs all of them;
- the intruder must be known to stand in the same relation elsewhere (a museum with a known other city), never just an
  unlinked entity: an entity with no known links could still be a right answer;
- relations with a rule flag `oddOnly` (`borders`) are never asked plainly, because their known answers are never the full list
  (France borders the Atlantic too); only the odd form, and only with three or more known answers.
- Rules that have odd wording: `located_in`, `on_river`, `created_by`, `borders`. Others still use the old one-of-n forms.
- Fixed on the way: "dans l'États-Unis" (the "État …" rule matched "États-Unis"); the Phraser golden fixture was regenerated (6 cases).
- Seas and oceans (type `sea`) with `borders` facts; Egypt and the USSR are on two continents so they are never a safe intruder.
- Still open: the combined creator entity "René Goscinny / Albert Uderzo" sits beside the two separate ones (Astérix gets a
  "3 réponses" question); province neighbours need complete neighbour lists before they can use `borders`; the 110th meridian
  and the equator are not relations.

### People group F1 (2026-12-02): authors, composers, directors, actors, performers

44 questions; 38 are now rebuilt (coverage: untyped answers 645 -> 588, generated questions 2868 -> 2939).
- The answers were untyped anchors; they are retyped through `names.json` (person, band, book, film, song, musical-work,
  musical, fictional-group) instead of being duplicated. Name check done first: only Tom Sawyer, Capitaine Nemo, Germinal,
  L'Homme rapaillé, Dune, Clair de lune, Concertos brandebourgeois, Boléro, five songs, the Rolling Stones, Gamora, Rocket
  and five films/roles were new. Hokusai is merged into Katsushika Hokusai.
- New types: `musical-work` ("l'œuvre"), `musical` ("la comédie musicale"), `band`, `film-role`. `film-role` is a role in one
  film, named with the film ("Gandalf dans Le Seigneur des anneaux"), linked to the actor by the new `played_by` relation
  ("Qui incarne … ?"). It is the simplest way to put the film in the question without a per-fact qualifier.
- New `created_by` rules, by role: films ("Qui réalise le film … ?"), songs by `interprète` (band: "Quel groupe a enregistré …",
  person: "Quel artiste chante …"), musical works, musicals (composer, or `chansons` for ABBA). `member_of` has odd wording
  ("Lequel de ces personnages ne fait pas partie des Gardiens de la Galaxie ?") and the role "chanteur principal".
- Books carry the French title and the original one as an alias (an `originalTitle` shows as "Original (Français)" in answers,
  which the disambiguation test rejects). Add `originalTitle` only if that display is wanted.
- Goscinny / Uderzo / Tabary are separate people sharing `created_by`; the combined entities are dropped
  (`dropped.json`), Astérix characters and Iznogoud point at the two people.
- `Phraser`: "œ" counts as a vowel ("l'œuvre", "d'œuvre"); `phrase.py` WORKS list mirrors the new work types.
- Not rebuilt (6): Rochester, la Créature, Mathilde Loisel (character-by-description, go with the characters group);
  Johnny Hallyday and Aretha Franklin (nickname clue: needs a value relation, "surnommé …"); La Bottine Souriante (genre).
- Open: reverse questions ("Quelle œuvre a été composée par Debussy ?") need at least three other works of the same type
  before they have options; distractor choice is by type only, so "Rocket Man" gets Rouget de Lisle as a wrong option
  (too easy: the difficulty-aware sampler on the TODO list should pick distractors from the same field).

### Works and characters group F2 (2026-12-02)

85 questions; 70 are now covered (44 same clue, 12 same answer other clue, 14 only as options of an odd-one-out question).
- New relations (all in `phrasing.json`, `relation_types.json`): `set_in` (work -> place: "Où se déroule …", "Quel lieu fictif sert de
  cadre à …", multi-answer "(2 réponses)"), `belongs_to` (Mjolnir, Death Note), `sibling_of` (Luigi), `genre` (video games),
  plus rules for `appears_in` (families), `born_in` (fictional characters: "De quelle planète … est-il originaire ?"), `named_after`
  (a series named after a character), `part_of` (a piece in a work: Ode à la joie in the Ninth, a song in a film).
- New types: `fictional-place`, `video-game` ("le jeu vidéo « … »"), `genre` (lower-case in questions, capitalised as an option), `family`,
  `object`. `kind` in `names.json` is used for works that are not what their type says (a play, a poem, a chanson de geste).
- About 40 authors/books, 20 characters (appears_in + created_by), 25 more entities; Frodon accepts Frodo / Frodo Baggins /
  Frodon Sacquet; Hogwarts is an alias of Poudlard; alter egos (Bruce Wayne/Batman, Clark Kent/Superman, Peter Parker/Spider-Man,
  Tony Stark/Iron Man) use `same_person_as`; "Londres et Paris" and "Québec et Ontario" are now `set_in` with two answers.
- Several originals now reach players as an odd-one-out option, not as the answer: Persuasion, La Reine Margot, La Comédie humaine,
  La Chanson de Roland, Miyazaki's films (five known, so only "lequel n'a pas été réalisé par …").
- Not rebuilt (15): the four art questions (Laocoon image, Guernica palette, MoMA, bronze: MCQ one-offs), the five award/date nuggets
  (Parasite Oscar, Shrek, Pulp Fiction, Toy Story, Les Invasions barbares), the Zelda princess (the series name gives it away),
  "titre original de La Mélodie du bonheur" (needs an original-title question shape), Les Félix, Flash, Magnavox Odyssey (date).
- Reverse questions on a work that has the character's name in its title ("Quel personnage apparaît dans Le Portrait de Dorian Gray")
  are dropped by the self-answering filter; the character is reached through `created_by` instead.
- Gotcha met on the way: a quiet gradle run printed nothing while the seed-size test was failing; check the XML or run without `-q`.

### Mythology and tales E2, history G1, date questions (2026-12-02 / 03)

Written while the user was offline: everything below needs a review pass.
- **E2 (27 questions):** 11 same clue, 8 same answer with another clue, 5 only as options of an odd-one-out (Petit Jean, Petit Chaperon rouge,
  Peau d'âne, Perceval, Brocéliande), 3 not rebuilt (Tom Pouce, the name "Personne" Ulysses gives the Cyclops, the round table).
  New relations: `equivalent_of` (Roman -> Greek: Jupiter/Zeus, Vénus/Aphrodite, Minerve/Athéna, Vesta/Hestia, Mars/Arès, Neptune/Poséidon,
  Hercule/Héraclès; also Gaule -> France), `seat_of` (Camelot), `won_by` (Marignan). Existing relations reused: `killed` (Thésée/Minotaure),
  `companion_of` (Cerbère/Hadès, Pégase/Bellérophon, Robin des Bois' companions, with odd wording), `parent_of` (Ulysse/Télémaque,
  Lancelot/Galahad), `spouse_of`, `leader_of` (Jason, chef des Argonautes; Ulysse, roi d'Ithaque), `created_by` (Homère, Perrault, Chrétien de Troyes),
  `located_in` (Ys and Brocéliande in Bretagne). Type `mythological-figure`. Heracles accepts Hercule.
- **Not yet done for mythology:** Norse mythology and Thor not exclusive to Marvel (TODO list), what each god is the god of, the 12 labours.
- **G1 (33 questions):** only the part that fits existing shapes: Édit de Nantes (law created_by Henri IV), Rapport Durham, ONU/SDN (`successor_of`),
  Marignan, Chenonceau on the Cher (`on_river` now has a building wording), Prise de la Bastille and Comité de salut public part_of the Révolution.
  Most of the rest are clue questions whose natural form is "which X happened in year Y": **not built** (the answer would be one of
  several known events of the same year; needs a reverse date shape with distractors from other years). Also pending: titles
  (premier ministre provincial, gouverneur général), Cabot/Perry/Gagarine ("first to …"), Ambroise Paré, Ibn Battûta, the Berlin principle.
- **Dates (new generator shape):** `QuestionGenerator.generateDated`. From 1800 on: "En quelle année …" with four years (spread, never two a year apart).
  Before 1800: "À quel siècle …" (roman numerals; BCE with "av. J.-C."), except `MEMORABLE_YEARS` (476, 800, 1066, 1453, 1492, 1515, 1789).
  Approximate dates and ranges are never an exact year (the Kiss 1907-1909 gets the century). Century options never go past the 21st.
  A prompt that already contains the answer (title with the year) is dropped. About 176 questions. The accepted answers for centuries are
  "XVIIe siècle", "XVIIe", "17e siècle", "17e". Everything is unverified data: dates come from the seed and the lab overlays.
- `dated` wording is chosen by subject type through keys like `event.date@law` (a law or a text does not "take place"): "De quand date …".
  The reference `phrase.py` mirrors it; golden fixture regenerated (5 cases).
- Data fixes found by reading the date questions: the `titanic` film carried the 1912 sinking (now its own event `naufrage-du-titanic`);
  Lord Durham (a person) carried the 1839 date of his report (now the report's `publication`); Terre-Neuve's long label is cleaned.
- `names.json` article "-" now means "no article" (a blank value still means unchanged): used for Lancelot, Terre-Neuve-et-Labrador.

## Date question rules and group C2 (2026-12-04 / 05)

Date rules changed after review: art and buildings are never asked as an exact year (famous works get a decade, others nothing from 1800 on);
lesser-known Canadian dates are decade only (`DECADE_ONLY_DATES`), two are not asked (`NOT_ASKED_DATES`); ranges and approximate dates from
1800 on are decades when they stay inside one; options are chronological; wrong centuries are the neighbouring ones.

C2 ("who am I" with several clues): music people and songs, albums (new type `album`), film composers, nicknames (new relation `nicknamed`),
Quebec literature, a few tales and legends, legendary objects. 42 of 80 originals are now reachable (37 same clue, 5 same answer).
The rest are mostly dishes, animals, instruments, places and inventions, which need the common-noun shapes (D1/D3).
All new facts are unverified.

## Common-noun shape: written clues (2026-12-05)

`definitions.json` holds written clues for common things and concepts (`id`, `clues`, `group`, `exclude`); the generator asks the thing among
three others of its type, its own group first (insects for an insect). A thing may have several clues. Clues containing the answer are dropped.
219 clues: 129 are the original question's own wording (coverage level "2 written clue": copied, not generated), the rest are new, written to
give each type enough siblings. Dishes and instruments with a photo also get identification questions.
Not covered: answers that are phrases or very specific details (see coverage.csv); cellules souches; "le fer ou l'or" (the clue holds the answer).
Weak point: small groups always show the same four options (Grands Lacs, chemical symbols, commissions).
All new clues and facts are unverified.

Next (requested): return to what is not covered, drawing clues about animals and places from artworks that depict them or name them in their title.

## Animals and places drawn from artworks (2026-12-05)

`depicts` / `set_in` facts for works that show or involve an animal or a place without saying so in the title (Maman, Arnolfini, Carmen...).
These links are meant as extra clues for "Qui suis-je ?" questions about the animal or place (see "Qui suis-je ?" below).
`title_groups.json`: titles naming an animal, a place or a watercourse, asked as odd-one-out.
Facts come from general knowledge and are unverified (e.g. which animals appear in Guernica, Constable's Hay Wain, Napoleon crossing the Alps).

## "Qui suis-je ?" with several clues (2026-12-05)

New shape `riddle`: prompt "Qui suis-je ?", `GeneratedQuestion.clues` hardest first, four options (a game can reveal clues for a buzzer,
or offer the options). Works for any topic:
- `riddles.json` `hard`/`medium`/`easy`: hand-written pool (59 animals, places, water, deserts, mountains, valleys, sky);
- `riddles.json` `fixed`: the original complete clue lists, copied as they are (228; 70 skipped, their answer matching no single entity);
- first-person clues from relations (`riddles` templates in phrasing.json, a lab extension phrase.py ignores);
- art: "Un célèbre tableau de X me représente." (the author, not the title).
A drawn question has four clues (never fewer than three), at most one giveaway, placed last, and at least one clue that is hand-written
or true of that thing only. Clues naming the answer are dropped.
Weak points: relation-only riddles are uneven (lists of "On peut voir X chez moi."); wrong options are chosen by type, so they do not
always fit the clues. All new clues are unverified.

All 70 unused original clue lists are now attached: their answers were retyped in names.json (people, characters, films, books, gods,
everyday objects, new type `math-concept`; the Acropolis merged). Greek/Roman equivalents added (Bacchus, Diana, Juno, Vulcan, Mercury;
Hera and Hephaestus created). Countries and continents have hand-written clues (unverified). A relation clue about something a written
clue already names is left out.

`circles.json` groups characters, people, gods and legends (composers, painters, comic heroes, Canadian politics...); wrong options come
from the answer's circle first, in every question shape. The circles were assigned from categories and creator roles, then by hand.
"Le Havre" / "La Haye" keep their capital (Kotlin and phrase.py). Countries no longer get the clue "On me trouve en <continent>".

Tighter circles: film characters grew from 5 to 16 (11 added); animation is split into `disney`, `pixar` and `studio-ghibli`; world
politics into `presidents-americains`, `dirigeants-europe`, `dirigeants-asie`, `droits-civiques`, `amerique-latine` (Che Guevara, Zapata,
Allende added) and `souverains-asie` (Genghis Khan, Akbar added). Missing `leader_of` facts were added (US presidents, Canadian prime
ministers, French kings, de Gaulle, Victoria, Allende), so a real leader is never offered as a wrong answer. All unverified.

Leaders by period: "who led the United States?" left only foreign leaders as wrong options, since every other president is also right.
`terms.json` gives each leader of France, Canada, the United States, the United Kingdom and India their years in office and one
hand-written period question ("... au début des années 1960 ?"); the bare question is no longer generated for those countries. Wrong
options held the same office in that country outside the period asked, nearest in time first; where there are too few (India),
other leaders from the answer's circle. Added: Pompidou, Giscard d'Estaing, Mitterrand, Chirac, Sarkozy, Hollande, Chamberlain, Blair,
Boris Johnson. All years and wordings are unverified.

British monarchs added so reigns are asked among monarchs: George III, Edward VII, George V, George VI and Charles III (the last four for
Canada too), in a `monarques-britanniques` circle with Victoria and Elizabeth II. Unverified.

Picture puzzles: `puzzles.json` lists the 113 original rebuses, visual charades and drawn expressions. They are replayed as written
(same picture, prompt and accepted answers, typed answer). Their pictures are removed from the entities' media: a rebus for
"Arc-en-ciel" had been shown as the Yakari character of that name.

## Review of the orphans (December 2026)

`game-library/kb-seed/review/revue_orphelines_reponses.csv` holds the answers. A question marked
"drop" is no longer wanted (the coverage report counts it as retired); every other one is to be kept.

Most orphans were not missing topics. Coverage matches on the answer, and the answer was either a
placeholder entity never given a type ("Pulp Fiction"), a duplicate of a typed one, a detail about a
thing the base knows ("Bronze" for Donatello's David), or a thing whose relations never single it
out (Frodo). Such content now lives as "Qui suis-je ?" clues about the thing itself, and the riddle
row lists the originals it takes over in `covers`. These clues are written from general knowledge and
are not verified.

Wishes from the same review, not built yet:

- Pictures: some need replacing (volcano, glacier calving, forest fire, hurricane, Versailles) or
  cropping (Johan et Pirlouit); a few are superfluous (Apollo 11, The Bell Jar).
- Maps: one map per continent or country with every state tagged, giving multiple choice, "point to
  it", the converse, neighbour questions ("north of X, east of Y") and map-backed "Qui suis-je ?".
- True or false, for special rounds (animals put on trial in medieval France and similar).
- Ordering (largest countries), buzzer questions on coins (Canadian and American).

## Picture reveals

Nothing about how a picture is uncovered is stored with it. A picture is linked to the entry it
shows (`media_subjects.json`), and that entry's type and categories are the only source of its hint.
`generator.pictureRound(count, random)` builds a round at game time: it draws a category (the type's
plural name such as "Animaux", or any category the entry belongs to) among those with at least
`count + 3` pictured things of one type and at most 120, takes `count` of them, shows the category
as the only clue and draws one effect (`RevealEffect.ALL`: pixels, blur, tiles, shuffled tiles) for
the whole round. A category that holds the very same things as another is the same clue. Wrong
choices come from the round's own pool first, and a category that names the answer is not used for it.
`GeneratedQuestion.revealOnly` marks pictures that make a trivial question shown whole (animals,
dishes, instruments, natural phenomena, fictional characters). A picture of a monument or a city
also gives the ordinary relation questions ("Dans quelle ville se trouve ce monument ?"). Pictures
not to be shown until replaced or cropped carry `excluded` in `media_subjects.json` (volcano, glacier
calving, forest fire, hurricane, Versailles, Johan et Pirlouit). The game does not play these yet.

## Maps

Eight maps (`maps.json`, SVGs in `maps/`): the six continents, the United States and Canada. Generated by
`tools/maps/build_kb_maps.py` (Natural Earth, public domain, via world-atlas and natural-earth-vector; run it with
`--data <folder holding countries-50m.json and admin1.geojson>`). It also writes `entities_geo.json`, `names_geo.json`
(types and alternate names of entities that already existed: Côte d’Ivoire/Ivory Coast, Eswatini/Swaziland, Congo-Kinshasa…
never demonyms) and `facts_geo.json` (capital_of, located_in continent). The French names, capitals and "well known" flags
are in `tools/maps/countries.py`, written by hand: check them when reviewing.

Four question shapes per region (`QuestionGenerator.mapQuestions`): which one is it (only regions flagged `known`), which
letter, which neighbour lies north/south/east/west (only when one neighbour clearly is), and "Qui suis-je ?" ending on the
first-letter clue. Only "which one is it" colours the map. Contested territories are drawn but never asked.
Not built: tapping a region on the map (the app has no tap support yet).

## Wrong answers that resemble the right one (traits)

`traits.json` (written by `tools/kb/build_traits.py`) and `traits_geo.json` (written by `tools/maps/build_kb_maps.py`) give an
entity a **gender** (people, characters, gods), an approximate **birth year**, a **role** (mythological: hero / monster / beast /
sovereign), a **country** and a **continent** (places). `QuestionGenerator.distractors` keeps only wrong answers that share them:
a queen is not offered among kings, a Greek monster among heroes, a river among rivers of its continent, a title in French among
titles in French, singular with singular. Gender is never given up; the continent, the number, the language and the role are, in
that order, when too few candidates remain (the question then falls back to a written answer rather than a wrong-looking choice).
The nearer in birth year, the better the distractor. All tables are written by hand from general knowledge; entities not listed
simply have no trait.

Also from the sampler review: questions needing several answers offer whole sets as choices ("Danemark et Suède" against
"Danemark et Norvège"); wrong answers to "Qui a lancé…", "Qui règne à…", "de quelle grande franchise…" come from the right kind
(DC with Marvel, Disney, Pixar, Star Wars… are the new type `major-franchise`); the word of "conjoint/conjointe" follows the
gender of the answer (`subjectGender`/`targetGender` conditions, ignored by the Python reference); "pays ou groupe" is split by
target type; an answer that contains the name of what is asked about is dropped; a riddle clue about a thing whose name is part
of the answer's name (Chihiro in "Le Voyage de Chihiro") is dropped; successive clues of one kind use different wordings
(`||` separates variants in the riddle templates).

Map data was checked against Natural Earth (`ne_50m_admin_0_countries`, `ne_50m_populated_places`): French names, continents,
capitals and landlocked flags agree (differences are deliberate: Gitega, Astana, Guatemala, Ngerulmud; Kazakhstan has only a
sea border on the Caspian). "Well known" flags and the regional groupings are judgment calls, not checked.

## New question shapes and difficulty

`QuestionGenerator.generateAll` is unchanged (multiple choice of four, plus a `difficulty` on every question). `generateWithShapes` adds:

- **True or false** (`direction = "vrai-faux"`, id `gen:tf:<predicate>:<subject>:<target>:<role>`): a statement shown on its own, with the options Vrai and Faux ("Edward Hopper a peint le tableau « Nighthawks »."). Each relation rule in `phrasing.json` has a `statement` template (`{t} a peint {s}.`), filled by `Phraser.statement`; the rule is chosen from the real fact, so the wording fits even when one name is swapped. One fact in three among those that make a multiple-choice question; half are true. A false one replaces the target with a believable wrong entity (the same `distractors` as multiple choice; the subject only when no target can be found), and its reveal is the true statement, so it corrects what was shown ("Le Pont de l'Øresund se trouve au Danemark."). A verb after a plural name at the start agrees with it ("… ont créé"). The choice is a hash of the fact, so it is stable. About 570 questions. Known weakness: a swapped event can make an absurd statement ("La Prise de la Bastille fait partie du Naufrage du Titanic").
- **Ordering** (`direction = "classement"`, id `gen:order:<predicate>:<ids>`): four things with an exact date of one kind (artworks, buildings, events, comics), at least 40 years apart for works and buildings and 12 for the rest, listed in a shuffled order; the four choices are four orders ("A → B → C → D"), one right. Only the dated predicates in `ORDER_PROMPTS`; the pool is small (about 20 questions) because few dated facts are exact.
- **Difficulty** (`difficulty` 1 easy, 2 medium, 3 hard): a first guess. A century is 1, a decade 2, a year 3; a known country on a map 1; reveal-only pictures 1; otherwise how well known the things are (`fame`: number of relations plus 2 for a picture, averaged; at least 6 is easy, at least 3 medium). A true/false question is one level easier than its source. About 45% / 29% / 26% easy / medium / hard. To be corrected by reviews; it is meant for choosing rounds and excluding easy questions. In the sampler page each card has a Facile / Moyenne / Difficile row with the computed level preselected; clicking another one records a correction, exported in the columns "difficulté proposée" and "difficulté selon vous" (empty when the reviewer agreed).


## Wrong options after the second sampler review (2026-12-11)

- **Era:** `eraOf` gives every entity a year: a person's birth, else the first dated fact (built, created, took place), else traits. Closeness loses a point per 25 years, and a wrong option more than `MAX_ERA_GAP` (300) years from the answer is not used while anything closer exists. About 45 buildings got a year in `traits_geo.json`.
- **Circles:** members of the answer's circle are candidates whatever their type (`sameKind`: same type, or both people), and sharing a circle counts +12. New circles: `dirigeants-france`, `dirigeants-royaume-uni`, `batailles`, `monuments-romains`; US presidents completed (terms and entities for Taft to Biden).
- **Definitions:** `wrong` in `definitions.json` gives hand-written wrong options (three or more) for a clue no other entity resembles.
- **Complete lists:** `COMPLETE_LISTS` names things whose known answers are all of them (Mount Rushmore): "which of these is not on it" may then use any intruder.
- **Difficulty:** `difficulty.json` holds the ratings given in the sampler review (id -> 1 to 3); they win over `difficultyOf`. The guess itself agreed with the reviewer on 88 of 176 cards, so it is only a fallback. Odd-one-out and identify-a-picture are one level easier, visual puzzles medium, true/false two levels easier than its source.
- **Retired:** the title odd-one-out (`title_groups.json` is empty), "Lou !", "Cité libre", the sabre laser definition.

## One database, English ids

- **Each thing is stored once.** `dropped.json`, `merged.json` and `facts_removed.json` are applied and now empty; the seed files hold the consolidated data (2,570 entities, 3,405 facts). The tool is `game-library/kb-seed/tools/consolidate_ids.py`; the old to new ids are in `game-library/kb-seed/id_migration.json`.
- **Ids come from the English name.** Every entity has `labelEn` and its id is the slug of it (`mars-deity`, `mars-planet` when two different things share a name). Names in other languages are properties (`label`, `labelFr`, `originalTitle`, aliases), never part of a key. Placeholders for answers that are no thing keep `...-question-anchor-N`.
- **The loader checks it** (`validate()`): an id must come from its `labelEn`, and two entities of one type cannot share an English name. A new import that stores a thing twice fails the seed test.
- **Phrasing golden fixture:** 28 cases about merged or dropped entities were removed from `phrasing-golden.json`; the rest still match the old Python reference.

