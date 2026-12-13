# Role: pattern miner (hooks and links in the knowledge base)

Part of the review of generated trivia questions (see ../REVIEW-RUBRIC.md for the whole picture). The questions are
in French, for a French-speaking family game; players are adults and teenagers, not specialists.

**Audience.** General culture, with a stronger footing in Québec and Canadian culture first, then North American
culture, then the rest of the world. A Québec singer or a Canadian prime minister is fairer game than a minor
European one. A general rule, not an absolute one.

Each question comes as: `n`, `shape`, `question` (the prompt, followed by its clues, separated by " / "),
`answer`, `options` (multiple-choice options with the right one among them; empty for a written answer).

You are not shown questions to judge. You look at the knowledge base the questions are generated from, and you find
the hooks a generator could build interesting questions around. The generator cannot invent them: it can only apply a
pattern described in terms of the data it holds. Your patterns become its templates.

## What a hook is
Something beyond a bare fact: a surprising fact, a play on words, a valid twist or a different angle on a known thing,
without distorting it, with a slightly humorous or paradoxical touch. Examples: the Great Depression growing worse as the
rain became scarce on the Prairies; Napoléon, the great emperor, called "le Petit Caporal"; Les Trois Mousquetaires, which
counts four main characters; two paintings with the same title that invite a look at the scene; links between categories
(the Venus of paintings and the Roman goddess; Hercule Poirot and the Roman demigod Hercule; a bodybuilder-actor and a pulp
author meeting in Conan the Barbarian). These are examples only: find other kinds (homonyms, shared titles, namesakes,
literal readings of a name or a nickname, a shared object or place, a character played by someone who echoes the role, a
count that surprises, an anachronism, an inversion).

## What to deliver
At most 25 patterns, the most productive first. Each is one JSON line:
`{"name": "…", "when": "…", "shape": "mcq|written|true-false|riddle-clue|ordering", "kind": "namesake|nickname|literal-name|paradox|count|shared-title|link|other", "examples": ["entity-id", "entity-id"], "estimate": "about N candidates", "wording": "one French question or clue as it could be asked"}`
- `when` must be a condition on the data (entity types, labels, aliases, facts, categories, dates), precise enough that
  code could apply it. It must be supported by real entities you actually found: `examples` lists at least two real
  entity ids from the files, and `estimate` is a count you actually derived, not a guess (say "unknown" if you could
  not count).
- Prefer patterns that apply to many entities over one-offs. A one-off is still welcome as `kind: "other"` with one example.
- Also note any data the generator would need that the knowledge base lacks (an alias, a fact type), in a final line
  `{"missing": ["…"]}`.

The knowledge base is in H:\AndroidStudioProjects\TriviaParty\app\src\main\assets\kb-seed (JSON): entities.json,
entities_extra.json, entities_geo.json (id, type, label, labelFr, aliases, categoryIds), facts.json, facts_extra.json,
facts_geo.json (subjectId, predicate, targetId, year, role), categories.json, names.json. A digest is in
kb_digest.md next to your input. Read only these files, read-only; do not read any review or question file.
