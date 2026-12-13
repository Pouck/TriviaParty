# Data needs of the knowledge base

Why: the base was extracted from a bank of questions, so most entities carry one or two facts. Question variety, riddle
clues and wrong options all depend on how much we know about each thing. This file lists (1) what the reviews already asked
for, (2) the facts to record for each type of thing. Nothing here is filled in yet: it is for review first.

## Where we stand

2,115 of 2,570 entities have 0 to 2 facts (599 have none: 186 question anchors, 76 animals, 29 characters). Of 343 persons,
289 have one or two. Only 55 persons and characters of ~640 have 3 or more relations.

| type | n | ≥3 relations | riddle clues | gender | a year | country | region |
|---|---|---|---|---|---|---|---|
| person | 343 | 36 | 66 | 336 | 318 | 0 | 0 |
| city | 312 | 33 | 11 | 0 | 1 | 312 | 312 |
| fictional-character | 294 | 36 | 66 | 282 | 10 | 0 | 0 |
| country | 198 | 52 | 53 | 0 | 0 | 1 | 197 |
| question-anchor | 187 | 0 | 0 | 0 | 1 | 1 | 1 |
| building-or-site | 103 | 19 | 23 | 0 | 94 | 103 | 103 |
| political-figure | 91 | 7 | 26 | 91 | 91 | 0 | 0 |
| animal | 83 | 1 | 43 | 0 | 0 | 0 | 0 |
| painting | 82 | 43 | 6 | 0 | 63 | 0 | 0 |
| book | 70 | 4 | 28 | 0 | 1 | 0 | 0 |
| region | 56 | 1 | 3 | 0 | 0 | 56 | 56 |
| franchise | 41 | 16 | 0 | 0 | 3 | 0 | 0 |
| sculpture | 41 | 3 | 5 | 0 | 12 | 0 | 0 |
| museum | 36 | 12 | 0 | 0 | 0 | 36 | 36 |
| landscape | 35 | 3 | 10 | 0 | 0 | 30 | 32 |
| musical-work | 31 | 0 | 0 | 0 | 0 | 0 | 0 |
| event | 30 | 1 | 6 | 0 | 19 | 0 | 0 |
| mythological-figure | 30 | 1 | 20 | 18 | 0 | 0 | 0 |
| film | 30 | 4 | 14 | 0 | 0 | 0 | 0 |
| song | 29 | 0 | 0 | 0 | 2 | 0 | 0 |
| deity | 26 | 1 | 11 | 26 | 0 | 0 | 0 |
| style | 20 | 5 | 0 | 0 | 0 | 0 | 0 |
| dish | 18 | 0 | 9 | 0 | 0 | 0 | 0 |

Three kinds of data exist today: **relations** (`facts*.json`: subject, predicate, target), **traits** (`traits*.json`: gender,
year, role, country, region) and **riddle clues** (`riddles.json`: first-person clues in three levels, for 499 things).

## 1. What earlier reviews asked for (harvested)

Every comment of every review export was read (sampler 1 and 2, orphans, relations, names, cards, decisions, the 51 checker
cards). Items are grouped by what they need. `src` is the review and row.

### 1a. Missing things and relations (data to add)

| need | src |
|---|---|
| Norse mythology (Thor and the other Norse gods) next to the Greek and Roman ones | checker 30 |
| Villains and monsters of Greek mythology (Minotaure, Méduse…), not only heroes | sampler 39 |
| Better-known Indigenous figures of North American folklore instead of Glooscap and la Femme du ciel | sampler 70 |
| Characters of fiction with their creators: Tarzan (Burroughs), Conan (R. E. Howard), Lupin (Leblanc), Poirot (Christie), Bond (Fleming), Jack Reacher (Lee Child), Maigret (Simenon), Bob Morane (Vernes), Rouletabille (Leroux), Bourne (Ludlum), Jack Ryan (Clancy), Smiley (le Carré), Alex Rider (Horowitz) | sampler 2 #50 |
| Character traits for riddles instead of repeated "On me doit…": a witch, one eye, a queen awaiting her husband (Circé, Polyphème, Pénélope) | checker 20 |
| Facts about painters for varied clues: painter of the Revolution, official painter of Napoléon, very large canvases, century | sampler 16 |
| Story fragments as clues for characters and works, not "on me rencontre dans mes pages" | sampler 4, 19 |
| Number of authors of a work (some have one, some two) | checker 128 |
| Partner pairs both ways: Gin–Vodka and the like (partner_of is one-way today) | relations r61 |
| Containment chain: city located in country (transitivity), so "which country" and "which city is in" both work | r87 |
| Located in Gizeh (the Sphinx and the pyramids), the ancient works found there | r97, r432 |
| Missing `created_by` on several places and works; "several entries lack a full set of relations" | r270, r287, r580 |
| The Great Pyramid built for Khéops | r580 |
| Opponents of a battle (Angleterre / France), who won, the other direction (Marignan) | r565 |
| What was captured in an event (La Bastille in the Revolution) | r595 |
| Founders of organisations (ONU) | r604 |
| Converse of leader_of: Robert Bourassa and others | r483 |
| Socrate → Platon → Aristote teacher chain (chronology question) | r509 |
| The three Guggenheim museums (given two cities, name the third) | r205 |
| Facts about Dallas and other cities used as the object of a clue | r541 |
| Full name of an organisation (FBI) | e:fbi |
| Same person under two names (Kakarot / Goku) | a0 |
| Names given by the meaning of a name (Maison de l'art, Gherkin, Cornichon) as relations | r152, r159 |

### 1b. Attributes the wrong options need (so they stop sticking out)

| attribute | why | src |
|---|---|---|
| Gender of every person, character, deity | "la conjointe" gets women; Furiosa among men | sampler 48, 64, 65, 77, 113, 119 |
| Era of every person and event | no Churchill among 1790s presidents | 62, 132, 135, 136, 139 |
| Nationality or region of a person | Pompidou, "Rome rivals", English actor gets English actors | 40, 44, 65, 77 |
| Country and continent of every place and animal | tigris in another continent; animals not found in Italy; options outside Europe | 32, 42, 75, 86, 144 |
| Kind of landscape (forest, desert, waterfall, canyon) | a forest picture offered against a canyon | 112 |
| Language of a title and of a song | English songs for « La Reine des neiges », French vs English mixes | 69, 163 |
| Universe or company of a character (Marvel, DC, Disney) | DC is not a series; Marvel choices for Marvel | 87, 125, 127 |
| What kind of thing a work is (conte, not livre; battle, not siege) | wording | 80, 60, 55 |
| Cast origin (actor's nationality) | | 77 |
| Is it the title that reveals it? (pluralised, word shape) | "the names have a shape" | 89, 144, 145 |

### 1c. Features of the generator, not data (kept here so nothing is lost)

- **Answer matching:** accept hyphen-less, article-less and accent-less answers (Oresund, Québec for Le Québec, Japon for Le Japon); accept family names; accept the English name of manga characters; accept acronyms (GRC); optional "Lac Louise" forms. Names to complete for about 40 entities (relations review names list: lémur, Gherkin/Cornichon, la Pedrera, Istamboul…).
- **Question forms to add:** "quel ou quels continents ?" accepting one or both (checker 96); accept one of two creators to make a hard question easier (decisions); true/false for medieval trials of animals (orphans); ordering for "largest country"; coins as buzzer questions; logic questions in base 2 and 16 (IDEAS 7); century questions from every date (r191).
- **Map questions:** a map that tags every country, state and province, with several forms (which country is shown, name the neighbour to the north, a "Qui suis-je ?" made of neighbours); map shown without highlighting for identification, highlighted on the reveal only; land borders only; limit identification to well-known countries (cards, orphans).
- **Riddles from old questions:** about 20 orphan questions should become "Qui suis-je ?" with clues (Robin des Bois, Excalibur, Ulysse, Frodon, Sherlock Holmes, Peau d'Âne…).
- **Pictures:** several are only good for a reveal; some are not representative (volcano, canyon); redraw Singapour (IDEAS 8).
- **Retire:** Lou! (done), Cité libre (done).

## 2. What to record for each type

Principle: a thing should have enough facts for at least **five different questions** and **eight riddle clues of mixed
levels**, with **no two clues of the same kind** in one riddle. The generator picks clues by kind, so each fact is tagged with
a kind. Basis is always recorded (`stated`, `knowledge`, `source`).

Existing predicates stay as they are. New ones are written `new`. "Trait" means a scalar attribute in the traits files.

### People (person, political-figure)
- Traits: gender (done), birth year (done for most), **death year**, **nationality**, **occupation(s)** (several), **era** (derived from years), **languages**.
- Relations: created_by results (works), born_in (new for places), died_in (new), spouse_of, parent_of, mentor_of / student_of, member_of, rival_of, nicknamed, named_after (new, place named for a person), pen-name alias (alias entity), award_won (new).
- Clue tidbits: a distinctive fact per level: hard (a lesser-known life detail), medium (a famous episode), easy (the field), each in the first person.

### Fictional characters
- Traits: gender (done), **species/kind** (human, witch, animal, robot), **role** (hero, villain, sidekick), **universe/company** (Marvel, DC, Disney, Tintin…), **language of the original name**, **English and French names** (manga, comics).
- Relations: created_by (author), appears_in, companion_of / enemy_of / friend_of / family_of, played_by, voiced_by, set_in.
- Clue tidbits: distinctive features (one eye, a magic wand), what happens to them (story fragments), name meanings (literal reading).

### Mythology (deity, mythological-figure)
- Traits: gender, **pantheon** (Greek, Roman, Norse, Egyptian…), **domain** (war, sea, love).
- Relations: equivalent_of (done for 13), parent_of, spouse_of, enemy_of, owns (attribute objects: aegis, trident), killed_by / killed, **planet or constellation named after** (new).
- Add: Norse and Egyptian pantheons, Greek monsters and villains.

### Animals
- Traits: **class** (mammal, bird…), **continents where it lives** (several), **habitat**, **diet**, **size class**.
- Relations: home_of (new, country where emblematic), emblem_of (national animal), appears_in (stories).

### Places
- City: country (done), region (done), **continent**, **capital level** (national, regional), **population class** (new), **named_after**, notable feature, river it stands on, famous buildings (inverse of located_in), twin cities.
- Country: continent, capital, borders (done), languages, flag colours, notable people (inverse), emblem, former names.
- Region / state / province: country, capital, abbreviation, notable features, nickname.
- Landscape: **kind** (forest, canyon, waterfall, volcano…), country, continent, famous for.
- Building / site: country, city, **architect**, **year**, style, purpose, height or size, UNESCO flag.
- Museum: city, country, famous works (inverse of housed_in), founder.

### Works
- Painting / sculpture: created_by, year, style, **museum** (housed_in, done for most), **depicts** (subjects, done for 25), **medium**, **size class**, nickname.
- Book / film / song / musical work: created_by (author, director, composer), year, **language**, **genre**, characters (appears_in inverse), **number of authors**, **adaptation of**, series, set_in, played_by cast (film).
- Event / battle: date (done), place, **participants / sides**, **winner**, **cause**, named people.
- Franchise / series: creator, first year, **universe/company**, main characters (inverse).
- Style / movement: period, country of origin, main artists (inverse of in_style), traits.
- Dish / food / object: origin country, ingredients, kind.

### Question anchors (187)
Most are answers that are not things (expressions, numbers, words). Of the others, convert those that are things into their
proper type (Héraclès → mythological-figure) when found; leave the rest alone.

## 3. Proposed order

1. You review this file (the schema above and the harvest list).
2. Fill the harvest list (1a, 1b) first: it is the data the reviews already asked for, so the questions you already judged improve.
3. Fill the per-type schema, type by type, starting with persons and characters (most questions and most riddles), then places,
   then works.
4. Each batch goes through a second check on a sample, and anything marked `unsure` is looked up on the web.
5. Only then build the generator rules from the patterns, since the patterns need these fields.

## 4. Frameworks (added 2026-12-13, from Pierre)

A **framework** is a large, well-known, bounded set of connected things: a legend cycle, a story world, a canon, a historical
episode. The Robin Hood legend (Sherwood, Petit Jean, Frère Tuck, Nottingham, Marianne…) and the Arthurian cycle (Camelot,
the Grail, the Round Table, Excalibur, Merlin, Lancelot…) are the first two. The base touches several of them with a handful
of entities each, so every question about them has a thin pool of options and clues. Completing a framework gives variety for
free: who-is-who, which-is-not-part-of, who-was-with-whom, where-does-this-happen, riddles whose clues come from the story.

**How a framework is stored.** No new structure: the framework is a franchise entity (several exist: Disney, Marvel, Tintin…)
or a circle (47 exist: `table-ronde` has 6 members, `conte-legende` 11), its members are linked with `part_of_franchise` and
its internal relations (companion_of, enemy_of, set_in, owns, spouse_of…) are ordinary facts. What a completed framework adds
is a **completeness card**: the list of canonical members and relations a well-read person would expect, so we can see what is
missing instead of guessing.

**Frameworks the base already touches** (rough count of entities, from a keyword census; noisy, to be verified):

| framework | touched | note |
|---|---|---|
| Greek myths and heroes (Héraclès, Persée, Jason, Cerbère, Pégase, Sirènes, Achille, Circé, Pénélope, Cyclope…) | ~18 | the Odyssey, the Trojan war, the labours are each a small framework |
| Fairy tales (Perrault, Grimm, Andersen) | ~15 | Cendrillon, Chat botté, Barbe bleue, Peau d'Âne, Petit Poucet… |
| The Lord of the Rings / Tolkien | ~14 | |
| Disney classics and Pixar | ~18 | |
| Arthurian legend | ~12 | Camelot, Graal, Lancelot, Guenièvre, Perceval, Excalibur, Merlin |
| French Revolution and Napoléon | ~12 | Bastille, Louis XVI, Marie-Antoinette, Napoléon |
| New France and Canadian history | ~13 | Champlain, Cartier, Durham, Confédération (strong audience fit) |
| Tintin, Astérix, Schtroumpfs, Spirou, Lucky Luke casts | 8 to 14 each | |
| Dragon Ball, One Piece, Pokémon, Mario/Zelda | 6 to 13 each | |
| Harry Potter, Star Wars, Marvel/DC | each a handful | |
| Roman Empire | ~10 | emperors, Colisée, Panthéon |
| Norse mythology | ~5 | Loki, Mjölnir, Thorgal; Thor is missing (checker 30) |
| Robin Hood and Sherwood | 3 | Robin, Petit Jean, Frère Tuck only |
| Wars (WWI, WWII) | 4 each | Vimy, Verdun, Churchill, De Gaulle |
| Sherlock Holmes, Les Mousquetaires, Les Misérables, Shakespeare | 2 to 6 each | |
| **Quebec folklore** (Chasse-galerie, Rose Latulipe, Bonhomme Sept-Heures, Ti-Jean, loup-garou, Wendigo) | 1 | the audience's own culture, almost empty |

**Frameworks to look for** (ideas, not touched yet): the Bible (Noé, Moïse, David et Goliath), the Egyptian pantheon and
pharaohs, Vikings, the Seven Wonders, the Olympic Games, the zodiac, the planets of the solar system, the Oz and Peter Pan and
Alice classics, Canadian provinces and prime ministers and Fathers of Confederation, Québec premiers and the Quiet Revolution,
the Patriotes of 1837, the explorers, the orchestra and its instruments, chess.

**Finding the others.** Two ways, both cheap: (1) a reviewer pass over the whole entity list asking "to which well-known
framework does this belong?", then counting touches per framework, so the ones we already touch rise by themselves; (2) check
each framework candidate against what a quiz player would expect from it (the completeness card). A framework is worth
completing when it has at least 3 touched entities and a bounded canon (a cycle, a cast, a period), and more so when it fits
the audience (Québec first, then North America).

**Proposed order.** Complete the Arthurian cycle and Robin Hood first (small, well known, already asked for), then the Greek
myth cycles, the fairy tales, Quebec folklore and New France, then the story worlds we already host (Tintin, Astérix…).
