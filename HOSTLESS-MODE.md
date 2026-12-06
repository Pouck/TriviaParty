# Hostless mode (spec)

Status: draft for review, nothing implemented. Written 2026-12-06, revised the same day.

## Goal
A game that runs without a host (MC). The person holding the phone that runs the server can be a spectator or join a team. After setup every stage advances by itself; players ready up, answer, and settle disputes among themselves.

The existing host mode stays. Hostless is a game option, and the host screen stays available as an optional override.

## 1. Setup (before any team joins)
The host chooses, in this order:
1. Number of teams (2 to the existing maximum). The lobby closes when all slots are filled.
2. Number of categories (rounds).
3. Category selection: **random**, **vote**, or **manual** (testing only).

Timeouts are not a setup option; they are fixed values (section 7).

Then the lobby opens. Teams join their slot. The game starts when every slot is filled and every team is ready, or when the lobby timeout ends with at least 2 teams (empty slots are dropped).

The host chooses: spectate, or join/create a team like any player.

Team names are limited in length (see section 9).

## 2. Round flow (automatic)
1. Category chosen (random or vote, section 8). TV shows it.
2. Category wager (existing fixed stakes 10/20/30/40, buttons) when the round has one.
3. Question starts after the **ready gate**: each team taps "Prêt". Advance when all present teams are ready, or when the ready timeout ends.
4. Answer phase (32 s, or 16 s per clue for text "Qui suis-je ?").
5. Reveal, contest window, settlement (sections 4 and 5).
6. Back to the ready gate for the next question or category.

## 3. Answering
- **Buzzer rounds** keep first-to-buzz: the first team to buzz answers, typing its answer. If it is refused, the others may buzz, as today. A refused answer costs 5 points, which go into the pot. A contest that reverses the refusal refunds it.
- **All other rounds** are simultaneous: each team answers or declines. Declining costs nothing. The phase ends when every present team has answered or declined, or when the timer ends.

## 4. Grading
Typed answers are compared to the accepted answers (accents, case, articles and typos tolerated):
- **Clear match**: correct.
- **Clear miss**: wrong.
- **Near miss**: goes straight to a vote (section 5), no contest needed.

Multiple choice is graded exactly, as today.

## 5. Contests and votes
After the reveal, the TV and players show each team's answer next to the accepted answers. A **contest window** (8 s) follows.

- **Who can contest:** any team, either its own refused answer (to get it accepted) or another team's accepted answer (to get it refused).
- **Quota:** 3 contests per team per game. A contest that succeeds is refunded. Only failed contests use up the quota.
- **Vote:** every team except the contesting team votes accept or refuse. A team that does not vote counts as "no change". Simple majority; a tie keeps the original result. With 2 teams the other team decides alone. Vote timeout 15 s.
- **Near-miss votes:** the answering team does not vote on its own answer.
- **Banner:** each voting team's decision shows as a small banner above its tile on the TV ("Approuvé" or "Refusé"). Banners clear when the next question or round begins.
- **Effects:** a successful contest reuses the existing "reverse last judgement": reward, buzzer penalty, pot share and category wager are all redone consistently.
- **One question at a time:** contests close when the next question starts. Several contests on one question are handled one after another.
- **Settlement:** points and pot are added to scores only after the window and votes end, so the TV never shows a gain and then retracts it.

Every contest is logged (question id, accepted answers, typed answer, outcome) so weak questions and answer lists can be fixed in the question bank.

## 6. Leaving, disconnecting, pausing
- **Quit:** a team can quit at any time. It keeps its score in the final ranking and is ignored by every gate and vote. If one team remains, the game ends.
- **Disconnect:** a disconnected team gets a **grace period** (45 s) to reconnect. Gates and votes wait for it until the grace period ends. After that it counts as away: ignored by gates and votes, but its slot is kept and it can rejoin at any time.
- **Pause:** any team can pause the game. All timers stop. The other teams can override and resume only if they all agree (unanimous). Otherwise the pausing team resumes it.
- **Timeouts:** every wait has a timeout, so no state can block the game.
- **Host override:** the existing host screen can pause, remove a team, skip a question or end the game.

## 7. Fixed timing values
| Wait | Value |
|---|---|
| Lobby | 3 min |
| Ready gate | 20 s |
| Contest window | 8 s |
| Vote | 15 s |
| Disconnect grace | 45 s |
| Contests per team per game | 3 |

## 8. Category vote
One round of voting only. The category with the most votes wins. If several are tied, pick at random among the tied ones.

## 9. Related changes
- Team name length limit (proposed 20 characters), enforced on join and in the host screen.

## 10. Reuse and new work
Reused: category vote, wager buttons, pot, scoring, `reverseLastJudgement`, "Prêts n/m" reading phase, fixed timings.

New:
- Game option and setup order; lobby slots and auto start.
- Ready gate with timeout; phase timeouts as a state machine on the server.
- Simultaneous answer or decline for non-buzzer rounds; decline action.
- Answer matcher with the near-miss band.
- Contest and vote events, per-team quota, settlement delay, contest log, vote banners.
- Quit action, rejoin by slot, disconnect grace period.
- Pause with unanimous override.
- TV and player screens: ready button, contest button, vote screen, answers beside accepted answers, banners, setup screens.
- Tests for each rule above, using the existing reflection-based server tests.

## 11. Decisions
1. **Matcher:** start strict, so a typo counts as a near miss and goes to a vote. Loosen it later using the contest log.
2. **TV screens:** the first version supports hostless mode on the browser TV only. The native TV screen (`CastTvScreen`) comes later.
3. **Special rounds** (le champion, le vampire, le pari, buy-in; see IDEAS.md) are out of scope until they are defined. Each will need its own rule for how contests apply.
