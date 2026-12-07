# Hostless mode: implementation plan

Companion to [HOSTLESS-MODE.md](HOSTLESS-MODE.md) (the spec). Draft, 2026-12-06. Nothing is implemented.

## Starting point (what the code does today)
- `GameServer.kt` (1715 lines) holds one `MutableStateFlow<GameSession>`. Every stage is moved by a **host event**: `HostStartGame`, `HostOpenSubjectVote` / `HostCloseSubjectVote` / `HostBreakSubjectTie`, `HostBeginCategorySelect`, `HostSelectCategory`, `HostOfferCategoryWager`, `HostNextQuestion`, `HostStartQuestionTimer`, `HostRevealAnswer`, `HostJudgeWrittenAnswer`, `HostContinueWrittenReview`, `HostJudgeTextBuzz`.
- Players already have: `PlayerReady`, `SubmitSubjectVote`, `SubmitCategoryWager`, `LockAnswer`, buzz.
- `GameState`: LOBBY, SUBJECT_VOTING, CATEGORY_SELECT, CATEGORY_INTRO, WAGER_OPEN, WAGER_RESULTS, QUESTION_ACTIVE, ANSWER_REVIEW, REVEAL_ANSWER, ROUND_SUMMARY, GAME_ENDED.
- `evaluateAnswer` marks text answers correct on exact match (or "contains" when the question allows it). Oral "Qui suis-je ?" answers are never auto-graded.
- Joining: any team name up to 60 characters, optional host approval, no slots, a disconnected team is only flagged `isConnected = false`.
- The subject vote has several rounds and a host tie-break.

## Approach
Keep the existing handlers as they are and add a **driver** that plays the host's part. A new `HostlessDriver` watches the session and, when a phase's condition or timeout is reached, calls the same handlers the host screen calls. A hostless game is a game with `hostless = true` in the session; with the flag off nothing changes, so host mode keeps working throughout.

The contest and vote rules are the only genuinely new game logic. They sit in their own file next to `Scoring.kt` and `Judgement.kt`.

Timing in tests: the driver takes a clock and a scheduler so tests advance time by hand instead of waiting.

## Stages
Each stage compiles, has tests, and leaves host mode untouched. They can be installed and tried one by one.

### 1. Answer matcher (pure code, no server changes)
- `kb/AnswerMatcher` already exists (owned by the question-bank session): `key()` ignores case, accents, hyphens and leading articles, and `matches()` is an exact comparison of keys. Reuse it; do not write a second normaliser.
- Add on top, in a new file outside `kb/`: `match(question, text)` returning `CLEAR_MATCH`, `NEAR_MISS` or `CLEAR_MISS`.
- Strict to start: equal keys is a clear match. A small edit distance, or one key containing the other, is a near miss. Everything else is a clear miss.
- Multi-answer questions (`answersNeeded`, `requiredAnswers`, one list per required answer) need their own handling; check how the generator emits them before writing the tests.
- Tests with a table of real answers (accents, typos, partial names).
- Used for text answers and for typed "Qui suis-je ?" answers.

### 2. Session model and setup
- `GameSession` gets: `hostless`, `teamSlots`, `pausedByTeamId`, `quitTeamIds`, `awaySince` per team, `contests` (open and settled), `contestQuota` per team, `voteBanners`, `phaseDeadline` (when the current wait ends).
- `HostStartGame` gets `hostless`, `teamSlots`, `selectionMode` (random, vote, manual). Existing fields (category count, rounds) are reused.
- Team name limit: change 60 to 20 in `handleJoinRoom` and in the host screen and player page forms.
- Host screen: new "Sans animateur" option on the game setup, asking for team count, category count and selection mode before the lobby opens. The host can then choose to spectate or join a team.
- Tests: setup is stored; names over 20 characters are refused; manual mode still behaves as today.

### 3. Lobby and slots
- Join fills a slot; the lobby closes when all slots are full. Starts when every slot is filled and every team is ready, or when the 3-minute lobby timeout ends with at least 2 teams.
- Rejoin by slot (team name plus session token, as now).
- Tests: full lobby starts, timeout with 2 teams starts, timeout with 1 team does not, a returning player gets its slot back.

### 4. Driver: automatic phases
- `HostlessDriver` advances: category choice, wager offer, ready gate, question start, end of answer phase, reveal, next question, round summary, game end.
- Ready gate: one `PlayerReady` per team; advances when all present teams are ready or after 20 seconds.
- Category choice: random, or one vote round with a random pick among tied categories (replaces the multi-round vote and host tie-break in hostless games only).
- Tests with a fake clock: each phase advances when its condition is met and when its timeout ends; nothing advances while paused.

### 5. Answering
- New player event `DeclineAnswer`. The answer phase ends when every present team has answered or declined, or at the timer.
- Non-buzzer questions: graded with the matcher at the end of the phase. Near misses are held for a vote (stage 6).
- Buzzer rounds: first to buzz types its answer, graded with the matcher; others may buzz after a refusal, as today. Refusal costs 5 into the pot, as today.
- Tests: all-declined, one answer, mixed answers, buzz order, penalty and pot.

### 6. Contests and votes
- Events: `ContestAnswer(teamId, targetTeamId, questionId)`, `CastContestVote(teamId, contestId, approve)`.
- Contest window of 8 seconds after the reveal; vote of 15 seconds. Voters exclude the contesting team (and, for near misses, the answering team). Missing votes count as "no change"; a tie keeps the result; with two teams the other team decides alone.
- Quota: 3 per team, refunded when the contest succeeds.
- A successful contest calls the existing `reverseLastJudgement` logic (extended to take the question and team as parameters, not just "the last").
- Settlement delay: reward, pot share and wager settlement happen after the window and any votes finish. This changes the order in `evaluateQuestionScoresAndReveal` and `finishWrittenReview`, so it needs the most careful tests.
- Contest log: one JSON line per contest in the app's files folder.
- Tests: accept and refuse paths, ties, two teams, quota and refund, pot and wager consistency after a reversal, several contests on one question, contests refused after the next question starts.

### 7. Quit, disconnect, pause
- `QuitGame` event; the team keeps its score and is ignored by gates and votes. One team left ends the game.
- Disconnect grace of 45 seconds: gates and votes wait; afterwards the team counts as away but can rejoin.
- Pause: any team can pause; all timers stop; the other teams resume with a unanimous vote, otherwise the pausing team resumes.
- Tests with the fake clock for each rule.

### 8. Player page and browser TV
- Player page (`player.js`): ready button, decline button, contest button, vote screen (answer next to accepted answers, approve or refuse), quit, pause and unanimous-resume prompt. Reuses the wager-button styling.
- Browser TV (`receiver.js`): ready count, answers next to accepted answers at the reveal, voter banners above team tiles ("Approuvé" / "Refusé"), cleared at the next question or round; paused overlay. Follows the "nothing moves between question and reveal" rule.
- Copy to `cast-receiver/`, update `receiver.test.js` and `browser-player.test.cjs`, run the TV preview.
- The native TV screen (`CastTvScreen`) is out of scope for the first version.

### 9. End to end
- A scripted test that runs a whole hostless game with a fake clock and three simulated teams: lobby, vote, wager, questions, a contest, a quit, a disconnect and the final ranking.
- Manual test on the phone with several browser player windows.

## Order and size
Stages 1 to 3 are small and safe. Stage 4 is the core of the driver. Stage 6 is the riskiest because it touches how scores are settled. Stage 8 is large but mostly UI. I'd build in this order and install after stages 4, 6 and 8 for a real test.

## Risks
- `GameServer.kt` is already large; the driver and contest logic go in new files, with only thin hooks in the server.
- Settling scores later changes existing flows. Host mode keeps the current immediate settlement; the delay applies only when `hostless` is true.
- Timer tests need an injectable clock, which the server does not have today. Stage 4 adds it.
- Existing tests rely on reflection into private handlers, so new handlers follow the same naming to stay testable.
- Another session edits question content in the same folder; none of the stages touch `kb/` or the question banks.

## Status (2026-12-07, written during the overnight run)
Stages 1 and 2 are committed. Stages 3 to 8 are implemented in the working tree, uncommitted, with tests. Stage 9 (a scripted full game) was not written; see the last point below.

| Stage | State | Main files |
|---|---|---|
| 1 Answer grading | committed | `model/AnswerGrading.kt` |
| 2 Setup, team count, 20-character names | committed | `model/Hostless.kt`, setup screen |
| 3 Lobby and slots | done | `model/HostlessLobby.kt`, `GameServer` lobby watcher |
| 4 Driver (vote, intro, wagers, ready gate) | done | `model/HostlessDriver.kt`, `hostlessTick` |
| 5 Answering (decline, typed buzz answer, written grading) | done | `GameServer` handlers |
| 6 Contests and votes, quota, banners, log | done | `model/Contest.kt` |
| 7 Quit, disconnect grace, pause | done | `model/HostlessPause.kt` |
| 8 Player page and browser TV | done | `player.js`, `receiver.js`, `TvState.kt` |

### Differences from the spec to review
1. **Settlement delay is not implemented.** Scores and the pot update at the reveal as in host mode, and a successful contest corrects them (`applyVerdict`). The TV can therefore show a gain that a vote later takes back. Delaying settlement is the riskiest change to the scoring flow; decide whether the visual is acceptable before doing it.
2. **Wagers are offered every category** in a hostless game. The spec says "when the round has one"; there was no rule for that, so every category gets one.
3. **Waits that the spec did not give a length:** category vote 30 s, category intro 8 s, wager 15 s, result pause after a vote 5 s. All are constants in `HostlessTiming`.
4. **Near misses are voted on at the reveal**, even in a buzzer round (the provisional refusal costs the 5-point penalty until the vote reverses it).
5. **Contest rules chosen:** a team may contest its own refused answer, or another team's accepted answer; not its own accepted answer, nor another team's refused one. Choice questions (grading is exact) cannot be contested. Voters are the teams that are active when the dispute opens; the contesting team (or, for a near miss, the answering team) does not vote.
6. **Quitting in the lobby** frees the slot (the team may rejoin); quitting later keeps the score and blocks rejoining.
7. **Hostless games are always played by teams**, not by individual players (`teamMode` is forced off).
8. **The native TV screen (`CastTvScreen`) shows nothing hostless-specific**, as agreed. The host phone's own screen is the normal host screen and can still act as an override.
9. **Not done:** a scripted end-to-end test of a whole game. The question bank has too many question types to script generically; each stage is covered by its own tests using a fake clock (`GameServer.clock`). A manual run on the phone with several browser windows is the real stage 9.
