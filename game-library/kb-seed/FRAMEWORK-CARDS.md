# Framework completeness cards

A card lists what a well-read player expects of a framework (see DATA-NEEDS.md, section 4), what the base has now, and what
to add. Status: **have** = already an entity, **new** = to add. All new facts are written `basis: knowledge`, unverified, and
go through the sample check before they are used. Ids are the English slugs the base uses. Proposals only; nothing is added yet.

---

## Card 1: the Arthurian cycle (la Légende arthurienne)

**Sources a quiz would use.** Geoffroy de Monmouth (*Historia Regum Britanniae*, about 1136), Chrétien de Troyes
(*Lancelot ou le Chevalier de la charrette*, *Perceval ou le Conte du Graal*), Robert de Boron, Thomas Malory
(*Le Morte d'Arthur*, 1485), T. H. White, Disney's *Merlin l'Enchanteur* (1963), Monty Python (1975), *Excalibur* (1981),
**Kaamelott** (Alexandre Astier, a French series very well known in the francophone audience).

### Characters
| id | French name | status | main facts to record |
|---|---|---|---|
| king-arthur | Arthur | have | son of Uther Pendragon and Ygraine; pulls the sword from the stone; husband of Guenièvre; killed at Camlann by Mordred; carried to Avalon; seat Camelot |
| guinevere | Guenièvre | have | wife of Arthur; loves Lancelot |
| lancelot | Lancelot du Lac | have | best knight; loves Guenièvre; father of Galaad; raised by the Lady of the Lake; knight of the cart |
| merlin | Merlin | have | enchanter; advises Arthur; son of a demon in the old tales; trapped by Viviane (Brocéliande) |
| percival | Perceval | have | young knight of the Grail; the Fisher King's story |
| galahad | Galaad | have (in circle) | son of Lancelot; the pure knight who achieves the Grail |
| uther-pendragon | Uther Pendragon | new | father of Arthur |
| igraine | Ygraine | new | mother of Arthur; Tintagel |
| mordred | Mordred | new | traitor, Arthur's son or nephew, kills Arthur at Camlann |
| morgan-le-fay | Morgane | new | Arthur's half-sister, sorceress |
| lady-of-the-lake | Viviane / la Dame du Lac | new | gives Excalibur; raises Lancelot; traps Merlin |
| gawain | Gauvain | new | nephew of Arthur; the Green Knight |
| kay | Keu | new | seneschal, foster-brother of Arthur |
| bedivere | Bédivère | new | returns Excalibur to the lake |
| tristan-and-isolde | Tristan et Iseut | new | related cycle: roi Marc, Cornouailles; often asked with Arthur |
| fisher-king | le Roi Pêcheur | new | wounded keeper of the Grail |
| morgause, elaine, nimue | Morgause, Élaine | new | optional |
| leodagan, perceval-kaamelott… | Kaamelott cast | new | optional second layer (see below) |

### Places
| id | name | status | facts |
|---|---|---|---|
| camelot | Camelot | have | seat of Arthur (have); the Round Table is kept there |
| avalon | Avalon | new | island where Arthur is taken; Excalibur forged there in some versions |
| broceliande | Forêt de Brocéliande | have (place) | Merlin and Viviane; Bretagne, Paimpont |
| tintagel | Tintagel | new | Cornouailles; Arthur's birth in Geoffroy |
| glastonbury | Glastonbury | new | claimed as Avalon; the tomb of Arthur |
| logres | Logres | new | the kingdom of Arthur |
| camlann | Camlann | new | last battle, Arthur killed |
| corbenic | Château du Graal (Corbenic) | new | the Fisher King's castle |

### Objects
| id | name | status | facts |
|---|---|---|---|
| excalibur | Excalibur | have | Arthur's sword (have); given by the Lady of the Lake, thrown back by Bédivère |
| holy-grail | Saint Graal | have | cup of the Last Supper; quest of the knights; has no relations yet |
| round-table | Table ronde | have | no relations yet; made by Merlin or Uther; round so no one sits above another |
| sword-in-the-stone | l'Épée dans la pierre | new | the proof of kingship (distinct from Excalibur in most versions) |
| scabbard | le Fourreau d'Excalibur | new | optional |

### Works and creators
| id | name | status | facts |
|---|---|---|---|
| perceval-the-story-of-the-grail | Perceval ou le Conte du Graal | have | by Chrétien de Troyes (have) |
| chretien-de-troyes | Chrétien de Troyes | have | author of Lancelot, Perceval, Yvain, Érec |
| lancelot-knight-of-the-cart | Lancelot ou le Chevalier de la charrette | new | Chrétien de Troyes |
| historia-regum-britanniae | Histoire des rois de Bretagne | new | Geoffroy de Monmouth, about 1136 |
| geoffrey-of-monmouth | Geoffroy de Monmouth | new | |
| le-morte-d-arthur | La Mort d'Arthur | new | Thomas Malory, 1485 |
| thomas-malory | Thomas Malory | new | |
| the-sword-in-the-stone-film | Merlin l'Enchanteur | new | Disney 1963 (also T. H. White's novel *The Once and Future King*) |
| monty-python-holy-grail | Sacré Graal ! (Monty Python) | new | 1975 |
| excalibur-film | Excalibur | new | John Boorman, 1981 |
| kaamelott | Kaamelott | new | Alexandre Astier; Arthur played by Astier; Perceval, Karadoc, Léodagan, Guenièvre, Lancelot, Merlin |

### Relations to record (predicates already in the schema unless noted)
spouse_of (Arthur–Guenièvre), parent_of (Uther–Arthur, Ygraine–Arthur, Lancelot–Galaad, Arthur–Mordred), companion_of
(Merlin, Keu, Bédivère, Gauvain with Arthur), enemy_of (Mordred, Morgane with Arthur), mentor_of (Merlin–Arthur, Dame du
Lac–Lancelot), lover_of (new: Lancelot–Guenièvre), owns / belongs_to (Excalibur, Table ronde), seat_of (Camelot), located_in
(Brocéliande in Bretagne, Tintagel in Cornouailles, Glastonbury), gives / gave (new: Dame du Lac gives Excalibur), kills
(Mordred kills Arthur), sought (new: Perceval and Galaad seek the Graal), created_by for every work, appears_in for the
characters of each work, part_of_franchise (the cycle) for every member.

### Question angles this unlocks
Who gave Excalibur / who drew the sword from the stone; who is Arthur's wife / son / half-sister / nephew; who loves whom;
which knight achieves the Grail; where is Merlin trapped; which is **not** a knight of the Round Table; match the place with
the episode (Tintagel, Avalon, Camlann); which author wrote which work (Chrétien, Malory, Geoffroy, Astier); which of these
is a Monty Python / Disney / Boorman film; a "Qui suis-je ?" per character with story fragments; true/false (Excalibur and
the sword in the stone are the same, false in most versions).

### Riddle clue seeds (hardest to easiest, first person)
- **Merlin:** "Je suis, selon certains récits, fils d'un démon." / "Je suis prisonnier d'un arbre ou d'une prison d'air par une femme que j'ai instruite." / "Je conseille un roi dont j'ai arrangé la naissance."
- **Excalibur:** "Je reviens à un lac." / "Je suis rendue par Bédivère."
- **Lancelot:** "J'ai été élevé au fond d'un lac." / "Je monte, un jour, dans une charrette."
- **Guenièvre:** "Je suis aimée de deux hommes de la cour."

### Hooks and namesake links (for the pattern rules)
- Excalibur and the sword in the stone are two swords in most versions (a common confusion; paradox hook).
- **Perceval is also a character in Kaamelott**, played as a fool: the same name for a hero and a comic idiot (twist).
- **Merlin** also names the Merlin of the Disney film and a magician in several series.
- **Arthur** shares his name with Arthur Conan Doyle, who has the first name of the king.
- Lancelot **du Lac** and the Lady of the Lake who raises him; Viviane and Brocéliande link to Brittany.
- "Table **ronde**" is also a service club and a debate format (loose reading of the name).

### Answer matching and names
Arthur, Roi Arthur; Guenièvre / Guenièvre; Lancelot / Lancelot du Lac; Perceval / Parsifal / Percival; Galaad / Galahad;
Graal / Saint Graal / Saint-Graal; Table ronde; Excalibur / Caliburn.

### Open questions for the card
- Is Kaamelott in or out? (Strong francophone recognition, but modern; I recommend adding it as a separate framework, linked.)
- Tristan and Iseut: a separate framework, linked from Arthur.

---

## Card 2: Robin des Bois (Robin Hood and Sherwood)

**Sources.** *A Gest of Robyn Hode* (15th c. ballad), Walter Scott's *Ivanhoé* (1819), Howard Pyle (1883), films: *The
Adventures of Robin Hood* (1938, Errol Flynn), Disney (1973, animated foxes), *Robin Hood: Prince of Thieves* (1991, Kevin
Costner, Alan Rickman), *Robin Hood: Men in Tights* (Mel Brooks, 1993), Ridley Scott (2010), the TV series *Robin of
Sherwood* (1984).

### Characters
| id | French name | status | main facts to record |
|---|---|---|---|
| robin-hood | Robin des Bois | have | outlaw archer; Robin of Locksley; steals from the rich to give to the poor; archery tournament |
| little-john | Petit Jean | have | his companion (have); a giant, so the name is ironic |
| friar-tuck | Frère Tuck | have | his companion (have); a fat, jolly monk |
| will-scarlet | Will l'Écarlate | have | companion (have) |
| maid-marian | Marianne (Lady Marian) | new | beloved of Robin |
| much-the-millers-son | Much, fils du meunier | new | companion |
| alan-a-dale | Alan-a-Dale | new | minstrel companion |
| sheriff-of-nottingham | le shérif de Nottingham | new | main enemy |
| guy-of-gisborne | Guy de Gisbourne | new | enemy, the sheriff's man |
| prince-john | le prince Jean (Jean sans Terre) | new | usurper in the absence of his brother; later King John (Magna Carta) |
| richard-the-lionheart | Richard Cœur de Lion | new | the absent king, on crusade; Robin's loyalty |
| robin | Robin (DC) | have (other entity) | the sidekick of Batman, a namesake, **not** Robin Hood |

### Places
| id | name | status | facts |
|---|---|---|---|
| sherwood-forest | forêt de Sherwood | new | hideout of the outlaws, in Nottinghamshire |
| nottingham | Nottingham | new | the sheriff's city, England |
| nottingham-castle | château de Nottingham | new | the sheriff's seat |
| major-oak | le Major Oak | new | an ancient tree in Sherwood, a legend of the hideout |
| locksley | Locksley (Loxley) | new | Robin's birthplace in some versions |

### Objects and events
| id | name | status |
|---|---|---|
| longbow | arc long | new (also an English symbol of Agincourt) |
| lincoln-green | le vert de Lincoln | new (the outlaws' clothing) |
| archery-contest | le tournoi de tir à l'arc (la flèche d'argent) | new |
| third-crusade | la troisième croisade | new (Richard's absence) |
| magna-carta | la Grande Charte | new (King John, 1215; link, not part) |

### Works and creators
| id | name | status | facts |
|---|---|---|---|
| ivanhoe | Ivanhoé | new | Walter Scott, 1819; Robin appears as Locksley |
| walter-scott | Walter Scott | new | (also a namesake: Ridley Scott and R. F. Scott) |
| robin-hood-1938 | Les Aventures de Robin des Bois | new | Errol Flynn |
| robin-hood-disney | Robin des Bois (Disney, 1973) | new | animated foxes: Robin is a fox, Petit Jean a bear, Frère Tuck a badger |
| robin-hood-prince-of-thieves | Robin des Bois, prince des voleurs | new | Kevin Costner, Alan Rickman as the sheriff |
| robin-hood-men-in-tights | Sacré Robin des Bois | new | Mel Brooks, 1993 |
| the-merry-adventures-of-robin-hood | Howard Pyle (1883) | new | |

### Relations to record
companion_of (Petit Jean, Frère Tuck, Will, Much, Alan with Robin), spouse_of / lover_of (Robin–Marianne), enemy_of (Robin–
shérif, Robin–Gisbourne, Robin–Jean), located_in (Sherwood in Nottinghamshire, England), seat_of (Nottingham castle, the
sheriff), serves (Sheriff serves Prince Jean), opposes, loyal_to (Robin–Richard), played_by (per film: Flynn, Costner,
Crowe, Cumberbatch not needed), voiced_by (Disney), created_by for each work, part_of_franchise.

### Question angles this unlocks
Who is Robin's companion / enemy / love; in which forest does he hide; what weapon is he known for; who is the absent king;
which of these is **not** a companion of Robin; which actor played him; in which film is Robin a fox; true/false (Petit Jean
is tiny); "Qui suis-je ?" per companion with story fragments (the giant who is called "Little", the monk who fights).

### Riddle clue seeds (hardest to easiest)
- **Petit Jean:** "Mon nom dit le contraire de ma taille." / "Je rencontre Robin sur un pont et je le fais tomber à l'eau." / "Je fais partie d'une bande qui vit dans une forêt."
- **Frère Tuck:** "Je suis moine et je ne crains pas le combat." / "Je partage le repas des hors-la-loi."
- **Marianne:** "Mon nom est celui d'un symbole de la France." (loose reading: Marianne; hook) / "J'aime un hors-la-loi."
- **Robin:** "Mon nom est aussi celui d'un compagnon de Batman." (hook)

### Hooks and namesake links
- **Robin (DC)** and Robin Hood: same first name, two categories (the loose-reading pattern).
- **Petit Jean** is the ironic nickname of a giant (the miner's `nickname` paradox pattern).
- **Marianne**: the French name of Maid Marian is also the name of the French republic's symbol.
- **Disney's Robin is a fox**, the story is told with animals; a real-world "Robin" is also a bird (the robin red-breast), another loose reading.
- **Walter Scott** (Ivanhoé) shares his surname with Ridley Scott, who directed a Robin Hood film (2010): a namesake chain that goes through the same framework.
- **King John** is the "bad king" here and the signatory of the Magna Carta.

### Answer matching and names
Robin des Bois / Robin Hood; Petit Jean / Little John; Frère Tuck / Friar Tuck; Marianne / Lady Marian / Maid Marian; forêt de
Sherwood / Sherwood.

### Open questions
- Where to draw the line with the films: the base would need one entity per film (actor, year). I'd add the 5 famous ones only.
- Is the sheriff a character that a quiz asks about, or only in combination with Robin? (Both. Add him.)

---

## Sizes at a glance

| card | members now | members after | new relations (approx.) |
|---|---|---|---|
| Arthurian cycle | 11 | ~48 | ~70 |
| Robin des Bois | 5 | ~30 | ~40 |

Next cards (in order): Greek myth cycles, fairy tales, Québec folklore, New France, then the story worlds already in the base.
