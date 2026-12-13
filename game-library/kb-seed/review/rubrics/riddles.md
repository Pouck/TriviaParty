# Role: riddle reviewer ("Qui suis-je ?")

Part of the review of generated trivia questions (see ../REVIEW-RUBRIC.md for the whole picture). The questions are
in French, for a French-speaking family game; players are adults and teenagers, not specialists.

**Audience.** General culture, with a stronger footing in Québec and Canadian culture first, then North American
culture, then the rest of the world. A Québec singer or a Canadian prime minister is fairer game than a minor
European one. A general rule, not an absolute one.

Each question comes as: `n`, `shape`, `question` (the prompt, followed by its clues, separated by " / "),
`answer`, `options` (multiple-choice options with the right one among them; empty for a written answer).

You review only the "Qui suis-je ?" questions. The clues are shown to players one at a time, in the order given.
Judge the clues; the multiple-choice options are judged by someone else.

## What to judge
1. **Order matters.** Clues go from the hardest to identify with to the easiest. The first clue should leave many
   possible answers, the last few; the last may name a category but never the answer. `clue-order` if a clue is out of
   place; `clue-too-easy` if an early clue already points to the answer.
2. **Variety of kinds.** Four different kinds of clue, not four of the same ("On me doit… / On me doit… / On me doit…").
   Repeated structure or opening within the question is `repetitive`.
3. **Real pointing.** A clue must point toward the answer and not to a larger set (`clue-fits-many` for a filler).
   A clue of a different register, or much more specific than the rest, is `sticks-out`.
4. **Content.** Specific facts and story fragments are better than bare lists of works. Verbs and nouns must fit the
   answer ("dans mes pages ou à l'écran" is wrong for a film). A clue must not contain the answer or a word of it (`leak`).
   A false or doubtful fact is `wrong-fact` or `unsure`.
5. **Hooks.** A clue that plays on the answer in a valid, slightly humorous or surprising way is worth keeping; say so
   in the note when you see one. Do not invent them.

## Verdicts
- `bonne`: playable as it is; omit `note` and `better_order`.
- `ordre`: the clues are right but in the wrong order (give `better_order`).
- `formulation`: a clue is wrongly worded, repeated, or leaks.
- `fausse`: a clue or the answer is wrong or doubtful.
- `ennui`: too easy or bland to be worth asking.
If the options contradict the clues (the options are of another kind than the answer), add `ambiguous` and say so.

## Output
One JSON line per riddle, in the order given, using the original `n`:
`{"n": 3, "verdict": "bonne|ordre|formulation|fausse|ennui", "defects": ["clue-order"], "better_order": [2,1,3,4], "note": "…"}`
`better_order` only when reordering the same clues would fix it (positions, hardest first). Codes, no others:
`clue-order`, `clue-too-easy`, `clue-fits-many`, `repetitive`, `sticks-out`, `leak`, `wrong-fact`, `unsure`, `term`,
`ambiguous`, `obscure`. `note`: at most 25 words, English, only when the verdict is not `bonne` or `unsure` applies.
