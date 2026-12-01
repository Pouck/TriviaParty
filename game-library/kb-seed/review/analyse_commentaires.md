# Relation review: coverage test and answers to the comments

Nothing from the relation proposals has been merged. The numbers in sections 1 and 2 are from before the verification pass; they come from `QuestionCoverageTest` (real generator,
proposals added in memory only) and from checks over the seed plus proposals, with row 106 left out.

## 1. Can the generator rebuild the original questions?

Not today. This is not expected to work yet, and it makes a good test.

| Original questions (1430) | Current data | With all proposals |
|---|---:|---:|
| Same picture, identification question, same answer | 480 | 480 |
| Same answer, generated question uses something the original names | 20 | 105 |
| **Roughly rebuilt** | **500 (35 %)** | **585 (41 %)** |
| Same answer, but asked through a different clue | 44 | 75 |
| Answer is a date or number | 24 | 24 |
| Answer is not a typed entity (placeholder or none) | 798 | 713 |
| Answer entity has no relation | 64 | 28 |
| Its relations give no question | 0 | 5 |

"Rebuilt" is generous: the answer and one named clue match, but details such as a year, a ship or a nickname may be missing.
The question-by-question list is in `couverture_questions.csv` (with proposals).

What blocks the rest, largest first:

1. **Untyped answers.** About half of the original answers are not a typed entity, so nothing can be generated for them.
2. **Information only in the question text.** The ship Matthew, the 1980 referendum or the opponents of a battle were never stored as relations.
3. **Fact kinds that produce no question.** All dated facts (178) and `related_to` (35).
4. **Question shapes that don't exist.** Several clues ("Qui suis-je ?", 807 original presentations), sets ("name the third"), chronology.

## 2. Your comments, applied to the whole database

State: **Fixed** = done now. **Data** = needs facts or names, for your review. **Generator** = needs code.

| Comment | Finding across the database | Proposed action | State |
|---|---|---|---|
| English names for manga characters | 61 manga characters. English names can't be derived by rule. | Add an English alias per character where it differs. | Data |
| Why no Gin → Vodka row? | One row is enough: both directions are asked. The same holds for friend, rival, spouse, enemy. | Mark these relations symmetric and drop mirrored rows (one pair, partner_of). | Generator |
| Transitivity (Barcelone → Espagne) | 48 cities or regions are used as locations; 18 have no parent country. | Store the most precise place, add the parents, derive "which country" questions. Wrong options must respect the chain. | Generator + Data |
| Khéops should be in Gizeh | Same chain problem. Also two entities for the Giza pyramids. | Needs a choice: the town of Gizeh and the pyramids are two things (not a duplicate). Pyramid → pyramids → Gizeh → Égypte. | Open |
| Panthéon in the Colosseum | Wrong. Also wrong: Beijing National Stadium in the Forbidden City (row 176). Orléans "in" the Loire should be "on the river" (row 550). | Rows 106 and 176 rejected; Panthéon is now in Rome, the stadium in Pékin. Orléans (row 550) still needs a river relation. | Rows rejected |
| Meaning of names (Kunsthaus) | No relation for it. | New `name_meaning` relation. Candidates to check: Kunsthaus, Mauritshuis, Rijksmuseum, Sagrada Família, Casa Milà. | Data |
| Gherkin not shown; are earlier edits included? | Yes, they are applied (`names.json`, as accepted answers). The page did not show aliases. An alias never produces a question. | Separate nicknames from spelling variants; add a `nickname` relation so it can be asked. Show aliases on review pages. | Data + Generator |
| French museum names accepted | 9 museums have no French name: MoMA, Mauritshuis, National Gallery, Art Institute of Chicago, Belvédère, Rijksmuseum, Metropolitan Museum, Wallace Collection, Kunsthistorisches Museum. | French or long names added as accepted answers. | **Fixed** |
| Century questions | 178 dated facts, none asked. | Generate century (easy) and year (hard) questions. | Generator |
| Guggenheims; two works at Giza | Set questions don't exist. Only New York and Bilbao are present, and New York has no location. | Add the missing museum and a group relation; build "name the third", "which cities", "how many". "How many" is only safe for groups marked complete. | Generator + Data |
| Answer inside the question | 74 questions on current data, 95 with proposals. | Such questions are now dropped. | **Fixed** |
| "La France", "Le Japon" | Only 1 of 30 typed countries has an article. The others are placeholders named from an old answer (250 placeholder names start with an article). 15 places used as locations are placeholders, so they get no multiple choice and generic wording. | Main places retyped as city, country, region and so on, name without article. Other placeholders remain. | Partly fixed |
| David has no creator; incomplete works | Sculptures (39): 23 without creator, 34 without date. Paintings (83): 43 without date, 44 without museum. Buildings (75): 17 without place, 38 without architect, 42 without date. | A completion pass per type, each fact with a source, reviewed like this one. | Data |
| Where is the 1812 / Cabot information? | Only in the original question text. Dated facts produce nothing. | Capture the missing facts (participants, ship, destination) and generate from them. | Data + Generator |
| Titanic: island or province | `related_to` (35 rows) produces nothing. Terre-Neuve is both an island and part of a province. | Replace `related_to` with precise relations; allow an entity to have both names or types. | Data |
| Bourassa converse | Bourassa is only a wrong option in that question; no entity, no relation. Lévesque is the only Quebec leader stored. | Add Quebec premiers with their terms. | Data |
| Socrate, Platon, Aristote chronology | All three exist. No chronology question type; almost no birth dates. | Add dates; build "put in order". | Generator + Data |
| parent_of → "père de" | It never does: the wording is "un enfant de" / "un parent de". None of the 10 rows has a role. | Add role père or mère and use it in the wording. | Data + Generator |
| JFK / Dallas from any angle | No multi-clue generation. | Compose "Qui suis-je ?" from several facts of one entity, and about places. | Generator |
| Marignan | Only `related_to` and a date, so no question. Note: the opponents in 1515 were the Swiss, not the English (France, with Venice, against the Swiss defending Milan). | Add `won_by` and `fought_against`; same for other events (13 event entities). | Data + Generator |
| Pyramids vs Great Pyramid | The `part_of` link is missing. | See Khéops above. | Data |
| Last names accepted | 154 of 177 people have several words. A blind rule fails on "Philippe II", "van Gogh", or the two Wrights. | A reviewed `lastName` per person, proposed automatically, skipped when shared. | Data |
| Bastille / Révolution | Event links are largely missing. | Add the event entity and links, across events. | Data |
| ONU, FBI long names | ONU already accepts "Organisation des Nations unies" (not shown on the page). FBI does not. | FBI long names added. Other acronyms not swept. | FBI **fixed** |
| Why are Kakarot and Usagi different? | They aren't. The extraction filed them as accepted answers, not relations. | Fold into the `nickname` relation. | Data + Generator |

## 3. Verification pass

Duplicates and aliases were checked by script; facts and dates against Wikidata and Wikipedia (only entity names sent).
Corrections are overlay files: the seed and the classic bank are unchanged.

**Existing data, corrected**

- The Calling of Saint Matthew was credited to the photographer; now Caravaggio.
- Fantasio was credited to a later artist (now Jean Doisy); Spirou had a composite creator (now Rob-Vel).
- Lou! first appeared in 2004, not 2003.
- "Nature" was stored as a franchise; dropped.
- 14 duplicate entities merged; 9 wrong, mirrored or self-referring facts removed.
- Aliases that accepted wrong answers removed. Cities that were such aliases (Rome, Sydney, San Francisco, Grenade, Pékin) are now entities with "located in" links.
- One classic question shows two different heroes under "Captain Marvel"; the lab now separates them. The classic question is unchanged.

**Relation proposals** (`relations_verification.csv`; nothing merged)

| Verdict | Rows |
|---|---:|
| Confirmed | 629 |
| Believed correct, not confirmed online | 13 |
| Reject (67, 106, 176, 466, 490, 550) | 6 |
| Value rows not checked | 3 |

Confirmed rows that matched the expected Wikidata property were not read one by one; weaker matches were.

**Missing facts** (`completion_proposals.csv`; nothing added)

117 facts for artworks and buildings: 101 proposed, 16 with a choice to make. 20 of the 218 works and buildings looked up
had no reliable match.

**Coverage after the corrections** (proposals without rejected rows): image 476, same clue 106, other clue 72,
date or number 24, untyped 704, no relation 45, relations give no question 3. The image count fell from 480 because
the removed city aliases had counted as matches, among other cleanup.

## 4. Problems found before the verification pass (first two fixed)

- **Aliases that accept wrong answers:** typing "Michelangelo" is accepted for the Pietà and the David, "Manet" for Olympia, "sculpture" for Puppy and Maman, "statue" for La Petite Sirène and Christ Rédempteur, "1889" for the self-portrait.
- **Duplicate people:** `leonardo-da-vinci` and `leonard-de-vinci` are separate entities, which splits their relations.
- **Several right answers:** 145 prompts (53 on current data) have more than one correct answer, such as "Qui a sculpté cette œuvre ?" or "Quel personnage a été créé par Akira Toriyama ?". Multiple choice excludes the other right answers; a typed answer would be wrongly rejected. Image prompts that look identical but show different images are included in this count.

## 5. Suggested order

1. **Clean what exists:** wrong rows, junk aliases, duplicates, placeholder places retyped. Small, and it improves everything after it.
2. **Generator:** date questions, place chains, symmetric relations, accept every right answer for a typed reply.
3. **Completion pass:** missing facts by type, starting with works and events, reviewed in batches.
4. **New shapes:** nickname and name meaning, multi-clue, sets, chronology.

The coverage test is the measure of progress for steps 2 to 4.
