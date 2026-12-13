# Role: difficulty rater

Part of the review of generated trivia questions (see ../REVIEW-RUBRIC.md for the whole picture). The questions are
in French, for a French-speaking family game; players are adults and teenagers, not specialists.

**Audience.** General culture, with a stronger footing in Québec and Canadian culture first, then North American
culture, then the rest of the world. A Québec singer or a Canadian prime minister is fairer game than a minor
European one. A general rule, not an absolute one.

Each question comes as: `n`, `shape`, `question` (the prompt, followed by its clues, separated by " / "),
`answer`, `options` (multiple-choice options with the right one among them; empty for a written answer).

You give only a difficulty from 1 to 3 for each question. Judge the question as asked, with its options and clues
(a riddle's clues count), not the topic in general.

1 = most of the audience knows it. 2 = a good part of the audience. 3 = a minority, or a trap for the careless.

Examples rated by the game's author:
- 1: "Dans quel pays se trouve New York ?"; "Qui a écrit Cendrillon ?" (Perrault); "Qui a créé Sherlock Holmes ?";
  "Quel est ce lieu ?" (a famous mountain such as the Kilimandjaro); the Hulk riddle; the Ulysse riddle;
  "Qui accompagne Timon ?" (Pumbaa); "Merlin accompagne quel personnage ?" (Arthur).
- 2: "Qui est le partenaire de Pompée ?" (Jules César); "Qui a succédé à Hadrien ?"; the Soleil riddle with its four
  clues; "Quel est le siècle de naissance de Magellan ?"-type century questions; a decade of a well-known building.
- 3: "Qui est le mentor de Son Gohan ?" (Piccolo, for a non-fan); "Quel roi régnait sur la France dans les années 1620 ?";
  "Quel lieu est représenté dans « Terrasse du café le soir » ?"; the exact year of the start of the Sagrada Família.
Wrong options that are easy to eliminate make a question easier; strong options of one piece make it harder.

## Output
One JSON line per question, in the order given: `{"n": 12, "difficulty": 2}`. Nothing else, no notes.
