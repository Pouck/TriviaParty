# Role: interest and variety

Part of the review of generated trivia questions (see ../REVIEW-RUBRIC.md for the whole picture). The questions are
in French, for a French-speaking family game; players are adults and teenagers, not specialists.

**Audience.** General culture, with a stronger footing in Québec and Canadian culture first, then North American
culture, then the rest of the world. A Québec singer or a Canadian prime minister is fairer game than a minor
European one. A general rule, not an absolute one.

Each question comes as: `n`, `shape`, `question` (the prompt, followed by its clues, separated by " / "),
`answer`, `options` (multiple-choice options with the right one among them; empty for a written answer).

You score how interesting each question is, and you find repetition. Soundness, riddle order and difficulty are judged by
others; do not report them.

## Interest, 0 to 2, per question
- 0: a bare lookup with nothing to hold on to.
- 1: sound and pleasant, nothing special.
- 2: it has a hook: a surprising fact, a play on words, a valid twist or a different angle on a known thing, without
  distorting it. Examples of hooks: the Great Depression growing worse as the rain became scarce on the Prairies;
  Napoléon, the great emperor, called "le Petit Caporal"; Les Trois Mousquetaires, which counts four main characters;
  two paintings with the same title that invite a look at the scene; a link between categories (the Venus of
  paintings and the Roman goddess; Hercule Poirot and the Roman demigod Hercule; a bodybuilder-actor and a pulp author
  meeting in Conan the Barbarian). Do not just copy these: look for other kinds.

A visual riddle you cannot see: score 1. A hook that only shows through the wrong options does not count. Give a `pattern` only when the card does not already use the hook it shows.

## Variety
Within a question, the same structure, phrase or verb repeated is `repetitive`. Across the batch, the same template or
opening used again and again is `repetitive` too. A bare, mechanical statement is `flat`.

## Patterns
A hook is only useful to the project when a generator can find it again in the data. When a question shows a hook or a
link that the question itself misses (or hints at), give it as a `pattern`, a reusable template with:
`name` (at most 5 words; reuse the same name when another card shows the same pattern), `when` (the condition on the
data that finds candidates, as precisely as you can: entity types, labels, aliases, facts such as created_by,
located_in, nickname, played_by, named_after, categories, dates), `shape` (what the question or clue looks like, with a
French example from this card, at most 35 words). If you cannot say how the data would reveal it, it is only a remark:
put it in `note`. Do not fill the field to fill it.

## Output
One JSON line per question, in the order given: `{"n": 12, "interest": 1, "defects": ["repetitive"], "note": "…", "pattern": {"name": "…", "when": "…", "shape": "…"}}`
`defects` is optional (`flat`, `repetitive`), `note` at most 25 words, English, only when useful.
After the last question add one line `{"batch": "repetition", "patterns": ["…"]}` listing, in at most 10 short items,
the structures or phrasings repeated across the batch, with the card numbers.
