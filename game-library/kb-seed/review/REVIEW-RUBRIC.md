# Reviewing generated questions with models

The review is split by goal, one role per file in `rubrics/`, so each reviewer gets a short, sharp brief and each can
use the model that suits it. Mechanical checks (same type, gender, number, era, duplicates) are done by code first.

| Role | File | Sees | Output |
|---|---|---|---|
| Checker: truth, options, homogeneity, wording | `rubrics/checker.md` | every question | verdict, defect codes |
| Riddle reviewer: clue order, kinds, pointing | `rubrics/riddles.md` | "Qui suis-je ?" only | verdict, defect codes, better order |
| Difficulty rater | `rubrics/difficulty.md` | every question | 1 to 3 |
| Interest and variety | `rubrics/interest.md` | every question, as a batch | 0 to 2, repetition, patterns |
| Pattern miner | `rubrics/pattern-miner.md` | the knowledge base, not questions | reusable templates (name, when, shape) with examples |

Goals that hold for all roles (from the author's reviews):
- Audience: general culture, stronger on Québec and Canadian first, then North American.
- Riddle clues go from hardest to easiest, in that order.
- Within a set (options, clues) homogeneity: no element may stick out and make the question too easy.
- Variety of structure and wording, within a question and across questions.
- Hooks and cross-category links make a question interesting; the generator cannot invent them, so the reviewers hand
  over reusable patterns (a name, a condition on the data, a shape) that the generator is built around.

Calibration: the first run reviews the 176 questions of the author's second sampler review, blind, and the results are
compared with the author's verdicts and difficulty ratings (`revue_echantillon_2_reponses.csv`).
