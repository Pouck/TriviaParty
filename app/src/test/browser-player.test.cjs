const { test } = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const vm = require('node:vm');
const { webcrypto } = require('node:crypto');
const source = fs.readFileSync('app/src/main/assets/player/player.js', 'utf8');

test('players confirm readiness for chronology reading without showing a buzzer or the private answer', () => {
  const h=harness();h.join();
  h.update({state:'QUESTION_ACTIVE',questionReading:true,readingQuestionId:'clues',currentQuestion:null,currentFlipNumber:0,readyTeamIds:[]});
  const ready=h.all().find(e=>e.tag==='button'&&e.textContent==='PRÊT');assert.ok(ready);ready.click();
  assert.equal(h.socket.sent.at(-1).type,'com.example.triviaparty.network.GameEvent.PlayerReady');assert.equal(h.socket.sent.at(-1).questionId,'clues');assert.equal(h.socket.sent.at(-1).clueIndex,0);
  h.update({readyTeamIds:['a']});assert.equal(h.all().find(e=>e.tag==='button'&&e.textContent==='PRÊT ✓').disabled,true);
  h.update({currentFlipNumber:1,readyTeamIds:[]});assert.equal(h.all().find(e=>e.tag==='button'&&e.textContent==='PRÊT').disabled,false);
  assert.equal(h.all().some(e=>e.className?.startsWith('buzz')),false);
});

test('written answers submit once, survive state updates and show private host-validation waiting', () => {
  const h=harness();h.join();
  h.update({state:'QUESTION_ACTIVE',currentQuestion:{id:'written',type:'guessWho'},currentCategoryAnswerMode:'WRITTEN',questionReading:false,currentFlipNumber:0,submissions:{}});
  assert.equal(h.all().some(e=>e.className?.startsWith('buzz')),false);
  const input=h.all().find(e=>e.tag==='input'&&e['aria-label']==='Votre réponse écrite');input.value='Ma réponse';input.oninput();
  h.all().find(e=>e.tag==='button'&&e.textContent==='ENVOYER').click();
  const payload=h.socket.sent.at(-1);assert.ok(payload.type.endsWith('.LockAnswer'));assert.equal(payload.answer.text,'Ma réponse');assert.equal(payload.questionId,'written');
  assert.equal(h.all().some(e=>e.tag==='button'&&e.textContent==='ENVOYER'),false);
  h.update({state:'ANSWER_REVIEW',submissions:{a:{isLocked:true,answer:{text:'Ma réponse'}}}});
  assert.match(h.$('scene').textContent,/Validation par l’hôte/);assert.equal(h.all().find(e=>e['aria-label']==='Votre réponse écrite').value,'Ma réponse');
  h.update({state:'QUESTION_ACTIVE',currentFlipNumber:1,submissions:{}});
  assert.equal(h.all().find(e=>e['aria-label']==='Votre réponse écrite').value,'');
});

test('subject ballot limits choices, confirms privately and resets for the tie round', () => {
  const h=harness(); h.join();
  h.update({state:'SUBJECT_VOTING',currentQuestion:null,subjectVoting:{settings:{categories:2,setsPerCategory:1},
    candidates:['Arts','Musique','Nature'],selected:[],round:1,hostTieBreak:false,ballots:{}}});
  const option=text=>h.all().find(el=>el.tag==='button' && el.textContent===text);
  option('Arts').click(); option('Musique').click();
  assert.equal(option('Nature').disabled,true);
  option('CONFIRMER LE VOTE').click();
  const vote=h.socket.sent.find(e=>e.type.endsWith('.SubmitSubjectVote'));
  assert.equal(vote.teamId,'a'); assert.equal(vote.round,1);
  assert.deepEqual(Array.from(vote.subjects),['Arts','Musique']);
  assert.equal(h.all().some(el=>el.className?.startsWith('buzz')),false);
  h.update({subjectVoting:{settings:{categories:2},candidates:['Musique','Nature'],selected:['Arts'],round:2,hostTieBreak:false,ballots:{}}});
  assert.equal(option('CONFIRMER LE VOTE').disabled,true);
  option('Nature').click(); assert.equal(option('Musique').disabled,true);
  h.update({subjectVoting:{settings:{categories:2},candidates:['Musique','Nature'],selected:['Arts'],round:3,hostTieBreak:true,ballots:{}}});
  assert.match(h.$('scene').textContent,/L’hôte départage/);
  assert.equal(h.all().some(el=>el.tag==='button'),false);
});

test('Qui suis-je shows only a buzzer and score, locks once and disables a wrong answer', () => {
  const h = harness(); h.join();
  h.update({ state: 'QUESTION_ACTIVE', currentCategoryAnswerMode: 'BUZZER',
    currentQuestion: { id: 'clues', type: 'guessWho' } });
  const button = () => h.all().find(el => el.tag === 'button' && el.className?.startsWith('buzz'));
  assert.ok(button()); assert.equal(button().disabled, false);
  button().click(); button().click();
  const locks = h.socket.sent.filter(e => e.type.endsWith('.LockAnswer'));
  assert.equal(locks.length, 1); assert.equal(locks[0].answer.text, 'BUZZ');
  h.update({ submissions: { a: { isLocked: true, isCorrect: false } }, textBuzzedTeamIds: ['a'] });
  assert.equal(button().disabled, true);
  assert.doesNotMatch(h.$('scene').textContent, /Indice|Qui suis-je/);
});

test('ordering supports touch dragging, keyboard access, private drafts and one final lock without arrow buttons', () => {
  const h = harness(); h.join();
  const items = [{ id: 'z', text: 'Événement Z' }, { id: 'x', text: 'Événement X' }, { id: 'y', text: 'Événement Y' }];
  h.update({ state: 'QUESTION_ACTIVE', currentCategoryAnswerMode: 'SIMULTANEOUS',
    currentQuestion: { id: 'order', type: 'ordering', items, prompt: 'Secret host question' } });
  const list = () => h.all().find(el => el.className === 'ordering-list');
  const submit = () => h.all().find(el => el.className === 'order-submit');
  const locks = () => h.socket.sent.filter(e => e.type.endsWith('.LockAnswer'));
  assert.equal(h.all().some(el => el.className?.startsWith('buzz')), false);
  assert.doesNotMatch(h.$('scene').textContent, /Secret host question/);
  const originalColors=Object.fromEntries(list().children.map(row=>[row.children[1].textContent,row.style.backgroundColor]));
  assert.equal(new Set(Object.values(originalColors)).size,3);
  list().children.forEach((row, i) => { row.getBoundingClientRect = () => ({ top: i * 100, height: 100 }); });
  const card = list().children[0];
  card.events.pointerdown({ clientY: 50, pointerId: 1, preventDefault() {} });
  card.events.pointermove({ clientY: 350 }); card.events.pointerup();
  let draft = h.socket.sent.at(-1);
  assert.equal(draft.type, 'com.example.triviaparty.network.GameEvent.UpdateDraftAnswer');
  assert.deepEqual(draft.answer.orderedItemIds, ['x', 'y', 'z']);
  list().children.forEach(row=>assert.equal(row.style.backgroundColor,originalColors[row.children[1].textContent]));
  assert.equal(locks().length, 0);
  assert.equal(h.all().some(el=>el.className==='order-step'),false);
  list().children[1].events.keydown({key:'ArrowUp',preventDefault(){}});
  draft = h.socket.sent.at(-1);
  assert.deepEqual(draft.answer.orderedItemIds, ['y', 'x', 'z']);
  h.update({ elapsedSecondsInFlip: 5 });
  assert.equal(list().children[0].children[1].textContent, 'Événement Y');
  submit().click();
  assert.equal(locks().length, 1);
  assert.deepEqual(locks()[0].answer.orderedItemIds, ['y', 'x', 'z']);
  assert.equal(locks()[0].answer.type, 'com.example.triviaparty.model.AnswerValue.OrderingSelection');
  submit().click(); assert.equal(locks().length, 1);
  h.update({ submissions: { a: { isLocked: true, answer: { orderedItemIds: ['y','x','z'] } } } });
  assert.equal(submit().textContent, 'ORDRE ENVOYÉ');
  h.update({ currentQuestion: { id: 'next', type: 'ordering', items }, submissions: {} });
  assert.equal(list().children[0].children[1].textContent, 'Événement Z');
  h.update({ state: 'CATEGORY_INTRO' }); assert.equal(list(), undefined);
});

test('team mode: a teammate follows the owner\'s ordering and still sees the team\'s verdict', () => {
  const h = harness(); h.join();
  h.socket.receive('JoinResponse', { success: true, teamId: 'a', playerId: 'me', message: 'ok' });
  const items = [{ id: 'z', text: 'Z' }, { id: 'x', text: 'X' }, { id: 'y', text: 'Y' }];
  const list = () => h.all().find(el => el.className === 'ordering-list');
  const order = () => list().children.map(row => row.children[1].textContent).join('');
  h.update({ teamMode: true, state: 'QUESTION_ACTIVE', currentCategoryAnswerMode: 'SIMULTANEOUS',
    currentQuestion: { id: 'o', type: 'ordering', items }, answeringPlayerIds: {} });
  assert.equal(order(), 'ZXY');
  // A teammate owns the answer and drags: the order follows theirs, draft after draft.
  h.update({ answeringPlayerIds: { a: 'other' }, submissions: { a: { isLocked: false, answer: { orderedItemIds: ['x', 'y', 'z'] } } } });
  assert.equal(order(), 'XYZ');
  h.update({ submissions: { a: { isLocked: false, answer: { orderedItemIds: ['y', 'x', 'z'] } } } });
  assert.equal(order(), 'YXZ');
  h.update({ submissions: { a: { isLocked: true, answer: { orderedItemIds: ['z', 'y', 'x'] } } } });
  assert.equal(order(), 'ZYX');
  // The owner buzzes and is refused: the teammates see the verdict, not "a teammate is answering".
  h.update({ currentCategoryAnswerMode: 'BUZZER', currentQuestion: { id: 'g', type: 'guessWho', clues: ['1'] },
    submissions: { a: { isLocked: true, isCorrect: false } } });
  assert.doesNotMatch(h.$('scene').textContent, /coéquipier répond déjà/);
  assert.ok(h.all().some(el => el.className === 'buzz incorrect'));
  h.update({ submissions: { a: { isLocked: true, isCorrect: true } } });
  assert.ok(h.all().some(el => el.className === 'buzz correct'));
});

test('ordering restores a valid saved private draft on reconnect and disables edits after reveal', () => {
  const h = harness(); h.join();
  h.update({ state: 'QUESTION_ACTIVE', currentQuestion: { id: 'restore', type: 'ordering',
    items: [{ id: 'a', text: 'A' }, { id: 'b', text: 'B' }, { id: 'c', text: 'C' }] },
    submissions: { a: { isLocked: false, answer: { orderedItemIds: ['c', 'a', 'b'] } } } });
  const list = () => h.all().find(el => el.className === 'ordering-list');
  assert.equal(list().children[0].children[1].textContent, 'C');
  h.update({ state: 'REVEAL_ANSWER' });
  const sceneButtons = el => (el.tag === 'button' ? [el] : []).concat(el.children.flatMap(sceneButtons));
  assert.equal(sceneButtons(h.$('scene')).every(el => el.disabled), true);
});

test('category wagers are fixed stake buttons that lock on one tap, even above the score', () => {
  const h = harness(); h.join();
  h.update({ state: 'WAGER_OPEN', currentQuestion: null, categoryWagerQuestionId: 'first',
    categoryWagerLimits: { a: 40 }, categoryWagers: {} });
  const stake = text => h.all().find(el => el.tag === 'button' && el.textContent === text);
  assert.deepEqual(['10 pts', '20 pts', '30 pts', '40 pts', 'Pas de mise'].map(text => Boolean(stake(text))), [true, true, true, true, true]);
  assert.equal(h.all().some(el => el.tag === 'input'), false);
  assert.equal(h.all().some(el => el.className?.startsWith('buzz')), false);
  h.update({ teams: [{ id: 'a', name: 'Team', score: -10 }] });   // borrowing: a negative score still allows every stake
  assert.equal(stake('40 pts').disabled, false);
  stake('30 pts').click();
  const wager = h.socket.sent.at(-1);
  assert.equal(wager.type, 'com.example.triviaparty.network.GameEvent.SubmitCategoryWager');
  assert.equal(wager.amount, 30); assert.equal(wager.questionId, 'first'); assert.equal(wager.teamId, 'a');
  assert.equal(stake('30 pts').disabled, true);
  h.update({ categoryWagers: { a: 30 } });
  assert.equal(stake('30 pts').className, 'selected'); assert.equal(stake('40 pts').disabled, true);
  const before = h.socket.sent.length;
  stake('40 pts').click();
  assert.equal(h.socket.sent.length, before);
  h.update({ state: 'QUESTION_ACTIVE', currentQuestion: { id: 'first', type: 'multipleChoice', options: ['A','B','C','D'] } });
  assert.equal(stake('30 pts'), undefined);
  h.update({ state: 'WAGER_RESULTS', currentQuestion: null });
  assert.equal(stake('30 pts'), undefined); assert.equal(h.$('scene').textContent, 'En attente…');
});

test('the lobby of a hostless game shows the team count and a ready button that toggles', () => {
  const h = harness(); h.join();
  h.update({ state: 'LOBBY', currentQuestion: null, hostless: { teamSlots: 3 }, readyTeamIds: [],
    teams: [{ id: 'a', name: 'Team', score: 0 }, { id: 'b', name: 'Other', score: 0 }] });
  assert.match(h.$('scene').textContent, /Équipes : 2 \/ 3/);
  const ready = () => h.all().find(el => el.tag === 'button' && el.textContent.startsWith('PRÊT'));
  ready().click();
  const sent = h.socket.sent.at(-1);
  assert.equal(sent.type, 'com.example.triviaparty.network.GameEvent.SetLobbyReady');
  assert.equal(sent.teamId, 'a'); assert.equal(sent.ready, true);
  h.update({ readyTeamIds: ['a'] });
  assert.equal(ready().textContent, 'PRÊT ✓');
  ready().click();
  assert.equal(h.socket.sent.at(-1).ready, false);
  h.update({ state: 'CATEGORY_INTRO' });
  assert.equal(ready(), undefined);
});

test('between questions a hostless game asks each team to tap ready for the next one', () => {
  const h = harness(); h.join();
  h.update({ state: 'REVEAL_ANSWER', hostless: { teamSlots: 2 }, readyTeamIds: [], currentQuestion: { id: 'q', type: 'multipleChoice', options: ['A', 'B'] },
    teams: [{ id: 'a', name: 'Team', score: 0 }, { id: 'b', name: 'Other', score: 0 }] });
  const ready = () => h.all().find(el => el.tag === 'button' && el.textContent.startsWith('PRÊT'));
  ready().click();
  assert.equal(h.socket.sent.at(-1).type, 'com.example.triviaparty.network.GameEvent.SetLobbyReady');
  h.update({ readyTeamIds: ['a'] });
  assert.equal(ready().textContent, 'PRÊT ✓');
  h.update({ state: 'QUESTION_ACTIVE', readyTeamIds: [] });
  assert.equal(h.all().some(el => el.tag === 'button' && el.textContent.startsWith('PRÊT')), false);
});

test('after the reveal each phone can rate the question; taps go at once, the comment with the ready button', () => {
  const h = harness(); h.join();
  const feedbackEvents = () => h.socket.sent.filter(m => m.type.endsWith('.SubmitFeedback'));
  const btn = label => h.all().find(el => el.tag === 'button' && el.textContent.includes(label));
  h.update({ state: 'QUESTION_ACTIVE', currentQuestion: { id: 'q1', type: 'multipleChoice', options: ['A', 'B'] }, hostless: { teamSlots: 2 }, readyTeamIds: [],
    teams: [{ id: 'a', name: 'Team', score: 0 }, { id: 'b', name: 'Other', score: 0 }] });
  assert.equal(btn('Bonne'), undefined);
  h.update({ state: 'REVEAL_ANSWER' });
  assert.ok(btn('Problème d’image'));
  btn('Bonne').click();
  assert.deepEqual([feedbackEvents().at(-1).tag, feedbackEvents().at(-1).on, feedbackEvents().at(-1).questionId], ['good', true, 'q1']);
  btn('Mauvaise').click();
  assert.deepEqual(feedbackEvents().slice(-2).map(m => [m.tag, m.on]), [['good', false], ['bad', true]]);
  btn('Mauvaise').click();
  assert.deepEqual([feedbackEvents().at(-1).tag, feedbackEvents().at(-1).on], ['bad', false]);
  btn('2 Moyen').click();
  const area = h.all().find(el => el.tag === 'textarea');
  area.value = 'Sydney aussi'; area.oninput();
  const before = feedbackEvents().length;
  h.update({ readyTeamIds: ['b'] });                       // another state update keeps the draft
  assert.equal(h.all().find(el => el.tag === 'textarea').value, 'Sydney aussi');
  btn('PRÊT').click();
  const sent = feedbackEvents().slice(before);
  assert.deepEqual([sent[0].tag, sent[0].text], ['comment', 'Sydney aussi']);
});

test('a comment typed in a hosted game is sent by its own button, or when the next question starts', () => {
  const h = harness(); h.join();
  const feedbackEvents = () => h.socket.sent.filter(m => m.type.endsWith('.SubmitFeedback'));
  h.update({ state: 'REVEAL_ANSWER', hostless: null, currentQuestion: { id: 'q1', type: 'multipleChoice', options: ['A', 'B'] } });
  const area = () => h.all().find(el => el.tag === 'textarea');
  area().value = 'Trop facile'; area().oninput();
  const send = h.all().find(el => el.tag === 'button' && el.textContent.startsWith('ENVOYER'));
  send.click();
  assert.equal(feedbackEvents().length, 1); assert.equal(send.textContent, 'ENVOYÉ ✓');
  area().value = 'Trop facile, vraiment'; area().oninput();
  h.update({ state: 'QUESTION_ACTIVE', currentQuestion: { id: 'q2', type: 'multipleChoice', options: ['A', 'B'] } });
  assert.deepEqual(feedbackEvents().at(-1).questionId, 'q1');
  assert.equal(feedbackEvents().at(-1).text, 'Trop facile, vraiment');
  assert.equal(h.all().some(el => el.tag === 'textarea'), false);
});

test('a hostless game lets a team pass, and lets the team that buzzed type its answer', () => {
  const h = harness(); h.join();
  const buttonText = text => h.all().find(el => el.tag === 'button' && el.textContent === text);
  h.update({ state: 'QUESTION_ACTIVE', hostless: { teamSlots: 2 }, currentCategoryAnswerMode: 'SIMULTANEOUS',
    currentQuestion: { id: 'mc', type: 'multipleChoice', options: ['A', 'B'] }, teams: [{ id: 'a', name: 'Team', score: 0 }, { id: 'b', name: 'Other', score: 0 }] });
  buttonText('PASSER').click();
  const declined = h.socket.sent.at(-1);
  assert.equal(declined.type, 'com.example.triviaparty.network.GameEvent.DeclineAnswer');
  assert.equal(declined.questionId, 'mc'); assert.equal(declined.teamId, 'a');
  h.update({ submissions: { a: { isLocked: true } } });
  assert.equal(buttonText('PASSER'), undefined);
  // an oral question: no pass button, and a typing box only for the team that buzzed
  h.update({ currentCategoryAnswerMode: 'BUZZER', submissions: {}, currentQuestion: { id: 'g', type: 'guessWho', clues: ['1', '2'] }, answerTimerTeamId: 'b' });
  assert.equal(buttonText('PASSER'), undefined); assert.equal(buttonText('RÉPONDRE'), undefined);
  h.update({ answerTimerTeamId: 'a' });
  assert.ok(buttonText('RÉPONDRE'));
  const input = h.all().find(el => el.tag === 'input'); input.value = ' Paris '; input.oninput();
  buttonText('RÉPONDRE').click();
  const typed = h.socket.sent.at(-1);
  assert.equal(typed.type, 'com.example.triviaparty.network.GameEvent.SubmitBuzzAnswer');
  assert.equal(typed.text, 'Paris'); assert.equal(typed.questionId, 'g');
});

test('the invitation to a special round has a button to take part and one to sit out', () => {
  const h = harness(); h.join();
  const btn = text => h.all().find(el => el.tag === 'button' && el.textContent.startsWith(text));
  const teams = [{ id: 'a', name: 'Team', score: 0 }, { id: 'b', name: 'Bleus', score: 0 }];
  h.update({ state: 'CATEGORY_INTRO', currentCategory: 'Ronde hématophage', currentQuestion: null, teams,
    specialRound: { category: 'Ronde hématophage', kind: 'HEMATOPHAGE', participantIds: [], volunteerIds: [], declinedIds: [], cagnotte: 0 } });
  btn('JE PASSE').click();
  let sent = h.socket.sent.at(-1);
  assert.equal(sent.type, 'com.example.triviaparty.network.GameEvent.SpecialVolunteer');
  assert.equal(sent.volunteering, false); assert.equal(sent.declining, true);
  h.update({ specialRound: { category: 'Ronde hématophage', kind: 'HEMATOPHAGE', participantIds: [], volunteerIds: [], declinedIds: ['a'], cagnotte: 0 } });
  assert.equal(btn('JE PASSE').textContent, 'JE PASSE ✓');
  btn('JE PARTICIPE').click();
  sent = h.socket.sent.at(-1);
  assert.equal(sent.volunteering, true); assert.equal(sent.declining, false);
  // Tapping the one already chosen takes it back.
  btn('JE PASSE ✓').click();
  sent = h.socket.sent.at(-1);
  assert.equal(sent.volunteering, false); assert.equal(sent.declining, false);
});

test('team mode: each player votes and the page shows the count for the team', () => {
  const h = harness(); h.join();
  h.socket.receive('JoinResponse', { success: true, teamId: 'a', playerId: 'me', message: 'ok' });
  const btn = text => h.all().find(el => el.tag === 'button' && el.textContent.startsWith(text));
  const special = extra => ({ category: 'Ronde hématophage', kind: 'HEMATOPHAGE', participantIds: [], volunteerIds: [], declinedIds: [], cagnotte: 0, ...extra });
  const players = [{ id: 'me', teamId: 'a', isConnected: true }, { id: 'p2', teamId: 'a', isConnected: true }, { id: 'p3', teamId: 'a', isConnected: true }];
  h.update({ teamMode: true, state: 'CATEGORY_INTRO', currentCategory: 'Ronde hématophage', currentQuestion: null, players,
    teams: [{ id: 'a', name: 'Team', score: 0 }, { id: 'b', name: 'Bleus', score: 0 }], specialRound: special({ playerStances: { p2: true } }) });
  assert.equal(btn('JE PARTICIPE').textContent, 'JE PARTICIPE');          // p2's answer is not mine
  assert.match(h.$('scene').textContent, /1 pour, 0 contre, 3 joueurs/);
  btn('JE PARTICIPE').click();
  h.update({ specialRound: special({ playerStances: { p2: true, me: true }, volunteerIds: ['a'] }) });
  assert.equal(btn('JE PARTICIPE').textContent, 'JE PARTICIPE ✓');
  assert.match(h.$('scene').textContent, /L’équipe participe \(2 pour/);
});

test('Ronde Délégation: buzz, then the buzzer picks a delegate, then the delegate answers', () => {
  const h = harness(); h.join();
  const btn = text => h.all().find(el => el.tag === 'button' && el.textContent.startsWith(text));
  const teams = [{ id: 'a', name: 'Team', score: 50 }, { id: 'b', name: 'Bleus', score: 30 }, { id: 'c', name: 'Rouges', score: 20 }];
  const special = extra => ({ category: 'Ronde Délégation', kind: 'DELEGATION', participantIds: ['a', 'b', 'c'], volunteerIds: [], cagnotte: 0, ...extra });
  h.update({ state: 'QUESTION_ACTIVE', currentCategory: 'Ronde Délégation', currentCategoryAnswerMode: 'BUZZER', teams,
    currentQuestion: { id: 'q', type: 'multipleChoice', options: ['A', 'B', 'C', 'D'] }, specialRound: special({}) });
  assert.ok(btn('BUZZER') || h.all().some(el => el.textContent === 'BUZZER'));
  assert.equal(btn('A'), undefined);   // no option before someone has the floor
  h.all().find(el => el.tag === 'button' && el.textContent === 'BUZZER').click();
  const buzz = h.socket.sent.at(-1);
  assert.equal(buzz.type, 'com.example.triviaparty.network.GameEvent.LockAnswer');
  assert.equal(buzz.answer.text, 'BUZZ');
  // The buzzer picks among the other teams of the round, or answers itself.
  h.update({ specialRound: special({ delegation: { buzzerId: 'a', phase: 'CHOOSING' } }) });
  assert.ok(btn('Bleus')); assert.ok(btn('Rouges')); assert.equal(btn('Team'), undefined);
  btn('Rouges').click();
  const chosen = h.socket.sent.at(-1);
  assert.equal(chosen.type, 'com.example.triviaparty.network.GameEvent.ChooseDelegate');
  assert.equal(chosen.delegateId, 'c');
  btn('Nous répondons').click();
  assert.equal(h.socket.sent.at(-1).delegateId, undefined);
  // Delegate chosen: the options appear on the delegate's phone only.
  h.update({ specialRound: special({ delegation: { buzzerId: 'a', phase: 'ANSWERING', delegateId: 'c' } }) });
  assert.equal(btn('B'), undefined);
  assert.match(h.$('scene').textContent, /Rouges répond pour Team/);
  h.update({ specialRound: special({ delegation: { buzzerId: 'b', phase: 'ANSWERING', delegateId: 'a' } }) });
  assert.match(h.$('scene').textContent, /Vous répondez pour Bleus/);
  btn('B').click();
  const answer = h.socket.sent.at(-1);
  assert.equal(answer.type, 'com.example.triviaparty.network.GameEvent.LockAnswer');
  assert.equal(answer.answer.optionIndex, 1);
});

test('hostless panel: contest buttons after the reveal, votes for the other teams, pause and quit', () => {
  const h = harness(); h.join();
  const buttons = text => h.all().filter(el => el.tag === 'button' && el.textContent.startsWith(text));
  const teams = [{ id: 'a', name: 'Team', score: 0 }, { id: 'b', name: 'Other', score: 0 }, { id: 'c', name: 'Third', score: 0 }];
  const subs = { a: { isLocked: true, isCorrect: false, answer: { text: 'Yess' } }, b: { isLocked: true, isCorrect: true, answer: { text: 'Yes' } },
    c: { isLocked: true, isCorrect: true, typedText: 'Yes', answer: { text: 'BUZZ' } } };
  h.update({ state: 'REVEAL_ANSWER', hostless: { teamSlots: 3 }, teams, submissions: subs, contests: [], contestQuotaUsed: {},
    currentQuestion: { id: 'q', type: 'textAnswer' } });
  // my refusal and the others' acceptances can be contested
  assert.equal(buttons('CONTESTER').length, 3);
  buttons('CONTESTER')[0].click();
  const asked = h.socket.sent.at(-1);
  assert.equal(asked.type, 'com.example.triviaparty.network.GameEvent.ContestAnswer');
  assert.equal(asked.teamId, 'a'); assert.equal(asked.targetTeamId, 'a'); assert.equal(asked.questionId, 'q');
  // three lost contests: no more buttons
  h.update({ contestQuotaUsed: { a: 3 } });
  assert.equal(buttons('CONTESTER').length, 0);
  // a vote asked of this team
  h.update({ contestQuotaUsed: {}, contests: [{ id: 'k1', kind: 'CONTEST', targetTeamId: 'b', byTeamId: 'c', toCorrect: false, voterIds: ['a', 'b'], votes: {} }] });
  assert.equal(buttons('CONTESTER').length, 2);   // b already has a dispute: only my own refusal and c remain
  buttons('NON')[0].click();
  const vote = h.socket.sent.at(-1);
  assert.equal(vote.type, 'com.example.triviaparty.network.GameEvent.CastContestVote');
  assert.equal(vote.contestId, 'k1'); assert.equal(vote.approve, false);
  h.update({ contests: [{ id: 'k1', kind: 'CONTEST', targetTeamId: 'b', byTeamId: 'c', toCorrect: false, voterIds: ['a', 'b'], votes: { a: false } }] });
  assert.equal(buttons('OUI').length, 0);
  // pause: the other teams must all ask to resume
  h.update({ state: 'QUESTION_ACTIVE', contests: [], pausedByTeamId: 'b', resumeVotes: [] });
  assert.match(h.$('hostless-panel').textContent, /Partie en pause/);
  buttons('DEMANDER LA REPRISE (0/2)')[0].click();
  assert.equal(h.socket.sent.at(-1).type, 'com.example.triviaparty.network.GameEvent.ResumeGame');
  h.update({ pausedByTeamId: null });
  buttons('PAUSE')[0].click();
  assert.equal(h.socket.sent.at(-1).type, 'com.example.triviaparty.network.GameEvent.PauseGame');
  // quitting needs a second tap
  const before = h.socket.sent.length;
  buttons('QUITTER')[0].click();
  assert.equal(h.socket.sent.length, before);
  buttons('CONFIRMER')[0].click();
  assert.equal(h.socket.sent.at(-1).type, 'com.example.triviaparty.network.GameEvent.QuitGame');
  // nothing of this for a hosted game
  h.update({ hostless: null });
  assert.equal(h.$('hostless-panel').textContent, '');
});

class Element {
  constructor(tag) { this.tag = tag; this.children = []; this.events = {}; this.style = {}; this.value = ''; }
  set textContent(value) { this.text = String(value); this.children = []; }
  get textContent() { return (this.text || '') + this.children.map(child => child.textContent).join(''); }
  append(...children) { this.children.push(...children); }
  replaceChildren(...children) { this.children = children; this.text = ''; }
  addEventListener(type, handler) { this.events[type] = handler; }
  setAttribute(name, value) { this[name] = value; }
  click() { if (!this.disabled) this.events.click?.({}); }
}
function harness(saved, search = '?room=1234', audioEnvironment = {}) {
  const elements = {}, sockets = [], timers = [], storage = new Map();
  if (saved) storage.set('trivia-player:192.168.1.2:8080', JSON.stringify(saved));
  const all = () => Object.values(elements).flatMap(function walk(el) { return [el, ...el.children.flatMap(walk)]; });
  const document = {
    visibilityState: 'visible', createElement: tag => new Element(tag), addEventListener() {},
    getElementById: id => all().find(el => el.id === id) || (elements[id] ||= Object.assign(new Element('div'), { id })),
    querySelectorAll: () => all().filter(el => ['button', 'input'].includes(el.tag))
  };
  class Socket {
    constructor(url) { this.url = url; this.readyState = 0; this.sent = []; sockets.push(this); }
    send(text) { this.sent.push(JSON.parse(text)); }
    open() { this.readyState = 1; this.onopen(); }
    receive(name, fields) { this.onmessage({ data: JSON.stringify({ type: 'com.example.triviaparty.network.GameEvent.' + name, ...fields }) }); }
    disconnect() { this.readyState = 3; this.onclose(); }
  }
  const context = { document, WebSocket: Socket, location: { protocol: 'http:', host: '192.168.1.2:8080', search },
    URLSearchParams, Uint8Array, crypto: webcrypto, navigator: {}, ...audioEnvironment,
    sessionStorage: { getItem: key => storage.get(key), setItem: (key, value) => storage.set(key, value), removeItem: key => storage.delete(key) },
    setTimeout: fn => { timers.push(fn); return timers.length; }, clearTimeout() {} };
  context.window = context;
  vm.runInNewContext(source, context);
  const $ = document.getElementById;
  const socket = sockets[0]; socket.open();
  const state = { roomId: '1234', state: 'LOBBY', teams: [{ id: 'a', name: '<b>Team</b>', score: 100 }], submissions: {},
    textBuzzedTeamIds: [], availableCategories: [], playedQuestionIds: [], currentFlipNumber: 0, elapsedSecondsInFlip: 0 };
  socket.receive('RoomStateBroadcast', { session: state });
  function join() {
    $('name').value = '<b>Team</b>';
    $('join-form').events.submit({ preventDefault() {} });
    socket.receive('JoinResponse', { success: true, teamId: 'a', message: 'Joined' });
  }
  return { $, socket, sockets, timers, state, join, all, storage, update: fields => { Object.assign(state, fields); socket.receive('RoomStateBroadcast', { session: state }); } };
}

test('joining a plain browser link needs only a team name', () => {
  const h = harness(null, ''); h.join();
  assert.equal(h.socket.sent[0].roomId, '1234');
  assert.equal(h.$('scene').textContent, 'En attente…');
  assert.equal(fs.readFileSync('app/src/main/assets/player/index.html', 'utf8').includes('id="room"'), false);
});

test('joins with a real protocol payload and preserves identity through refresh', () => {
  const h = harness(); h.join();
  assert.equal(h.socket.url, 'ws://192.168.1.2:8080/play/ws');
  const join = h.socket.sent[0];
  assert.equal(join.type, 'com.example.triviaparty.network.GameEvent.JoinRoom');
  assert.equal(join.roomId, '1234'); assert.equal(join.teamName, '<b>Team</b>');
  assert.match(join.sessionToken, /^[0-9a-f]{48}$/);
  assert.equal(h.$('join').hidden, true); assert.equal(h.$('team').textContent, '<b>Team</b>');
  const restored = harness({ roomId: join.roomId, teamName: join.teamName, sessionToken: join.sessionToken });
  assert.equal(restored.socket.sent[0].sessionToken, join.sessionToken);
});


test('persistent buzzer has waiting, ready, pressed, blocked, incorrect and correct states', () => {
  const h = harness(); h.join();
  const buzz = () => h.all().find(el => el.className?.startsWith('buzz '));
  assert.equal(buzz(), undefined); assert.equal(h.$('scene').textContent, 'En attente…');
  h.update({ state: 'QUESTION_ACTIVE', currentQuestion: { id: 'q1', type: 'textAnswer', prompt: 'Secret question', options: ['Hidden answer'] } });
  assert.equal(buzz().className, 'buzz ready');
  assert.equal(h.$('scene').textContent.includes('Secret question'), false);
  assert.equal(h.$('scene').textContent.includes('Hidden answer'), false);
  buzz().click(); assert.equal(buzz().className, 'buzz pressed');
  const locks = () => h.socket.sent.filter(e => e.type.endsWith('.LockAnswer'));
  assert.equal(locks().length, 1); assert.equal(locks()[0].answer.text, 'BUZZ');
  buzz().click(); assert.equal(locks().length, 1);
  h.update({ submissions: { a: { isLocked: true, isCorrect: false } }, textBuzzedTeamIds: ['a'] });
  assert.equal(buzz().className, 'buzz incorrect'); assert.equal(buzz().disabled, true);
  h.update({ currentQuestion: { id: 'q2', type: 'textAnswer' }, submissions: {}, textBuzzedTeamIds: [], buzzActiveTeamId: 'b' });
  assert.equal(buzz().className, 'buzz ready');
  assert.equal(buzz().disabled, false);
  h.update({buzzQueue:[{teamId:'b',questionId:'q2'},{teamId:'a',questionId:'q2'}]});
  assert.equal(buzz().className,'buzz queued'); assert.equal(buzz().disabled,true);
  h.update({buzzQueue:[]});
  h.update({ buzzActiveTeamId: null }); assert.equal(buzz().className, 'buzz ready');
  h.update({ state: 'REVEAL_ANSWER', submissions: { a: { isLocked: true, isCorrect: true } } });
  assert.equal(buzz().className, 'buzz correct');
  for (const phase of ['LOBBY','CATEGORY_SELECT','CATEGORY_INTRO','ROUND_SUMMARY','GAME_ENDED']) {
    h.update({ state: phase, submissions: {}, currentQuestion: null });
    assert.equal(buzz(), undefined);
    assert.equal(h.$('scene').textContent, phase === 'GAME_ENDED' ? 'Gagnant!' : 'En attente…');
  }
});

test('connection loss keeps the score and disabled buzzer visible while restoring team identity', () => {
  const h = harness(); h.join();
  h.update({ state: 'QUESTION_ACTIVE', currentQuestion: { id: 'q8', type: 'textAnswer' } });
  h.socket.disconnect();
  assert.equal(h.$('game').hidden, false);
  assert.equal(h.all().find(el => el.className === 'buzz disconnected').disabled, true);
  h.timers.at(-1)(); const next = h.sockets[1]; next.open(); next.receive('RoomStateBroadcast', { session: h.state });
  assert.equal(next.sent[0].teamName, '<b>Team</b>');
  next.receive('JoinResponse', {success: true, teamId: 'a', message: 'Restored'});
  assert.equal(h.all().find(el => el.className === 'buzz ready').disabled, false);
});

test('new room clears old identity and presents a new join form', () => {
  const h = harness(); h.join(); h.update({ roomId: '5678', teams: [] });
  assert.equal(h.$('join').hidden, false);
  assert.equal(h.storage.size, 0); assert.match(h.$('join-message').textContent, /nouvelle partie/);
  h.join(); assert.equal(h.socket.sent.at(-1).roomId, '5678');
});

test('choice and speed-race answers lock with one tap without displaying the question', () => {
  const h = harness(); h.join();
  for (const [index, type] of ['multipleChoice', 'speedRace'].entries()) {
    h.update({ state: 'QUESTION_ACTIVE', currentQuestion: { id: 'choice' + index, type,
      prompt: 'TV-only question', imageUrl: 'hidden.png', options: ['First option', 'Second option'] },
      submissions: {}, buzzActiveTeamId: 'another-team', textBuzzedTeamIds: [] });
    const options = () => h.all().filter(el => ['option', 'selected'].includes(el.className));
    assert.equal(options().length, 2);
    assert.equal(options().every(el => !el.disabled), true);
    assert.equal(h.$('scene').textContent.includes('TV-only question'), false);
    assert.equal(h.all().some(el => el.tag === 'img'), false);
    assert.equal(h.$('scene').textContent.includes('VALIDER'), false);
    const second = options()[1]; second.click();
    const submission = h.socket.sent.at(-1);
    assert.equal(submission.type, 'com.example.triviaparty.network.GameEvent.LockAnswer');
    assert.equal(submission.questionId, 'choice' + index);
    assert.equal(submission.answer.optionIndex, 1);
    assert.equal(h.socket.sent.some(event => event.type.endsWith('.UpdateDraftAnswer')), false);
    const sent = h.socket.sent.length;
    second.click(); assert.equal(h.socket.sent.length, sent);
    assert.equal(options().every(el => el.disabled), true);
    h.update({ submissions: { a: { isLocked: true, answer: submission.answer } } });
    assert.equal(options()[1].className, 'selected');
    assert.equal(h.all().some(el => el.className?.startsWith('buzz ')), false);
    h.update({ state: 'REVEAL_ANSWER', submissions: { a: { isLocked: true, isCorrect: true, answer: submission.answer } } });
    assert.equal(options().length, 2);
    assert.equal(options().every(el => el.disabled), true);
    assert.equal(h.all().some(el => el.className?.startsWith('buzz ')), false);
  }
});

test('non-buzzer formats never render a buzzer and buzzer labels stay minimal and French', () => {
  const h = harness(); h.join();
  for (const type of ['ordering', 'mapChoice', 'wager']) {
    h.update({ state: 'QUESTION_ACTIVE', currentCategoryAnswerMode: 'SIMULTANEOUS', currentQuestion: { id: type, type } });
    assert.equal(h.all().some(el => el.className?.startsWith('buzz ')), false);
  }
  h.update({ state: 'QUESTION_ACTIVE', currentCategoryAnswerMode: 'BUZZER', currentQuestion: { id: 'spoken', type: 'textAnswer' } });
  const buzz = () => h.all().find(el => el.className?.startsWith('buzz '));
  assert.equal(buzz().textContent, 'BUZZER');
  buzz().click(); assert.equal(buzz().textContent, 'BUZZER');
  h.socket.disconnect(); assert.equal(buzz().textContent, 'Reconnexion…');
});


test('prepared choices stay hidden until the host starts each question', () => {
  const h = harness(); h.join();
  for (const type of ['multipleChoice', 'speedRace']) {
    for (const phase of ['LOBBY', 'CATEGORY_SELECT', 'CATEGORY_INTRO']) {
      h.update({ state: phase, currentQuestion: { id: 'prepared', type, options: ['Early A', 'Early B'] } });
      assert.equal(h.$('scene').textContent, 'En attente…');
      assert.equal(h.all().some(el => ['option', 'selected'].includes(el.className)), false);
    }
    h.update({ state: 'QUESTION_ACTIVE' });
    assert.equal(h.all().filter(el => el.className === 'option').length, 2);
    h.update({ state: 'REVEAL_ANSWER' });
    assert.equal(h.all().filter(el => el.className === 'option').length, 2);
    h.update({ state: 'CATEGORY_SELECT' });
    assert.equal(h.$('scene').textContent, 'En attente…');
  }
});


test('end of game replaces choices or buzzer with winner or effort message, including ties', () => {
  const h = harness(); h.join();
  for (const type of ['multipleChoice', 'textAnswer']) {
    h.update({ state: 'GAME_ENDED', currentQuestion: { id: 'last', type, options: ['A', 'B'] },
      teams: [{ id: 'a', score: 100 }, { id: 'b', score: 200 }] });
    assert.equal(h.$('scene').textContent, 'Bel effort!');
    assert.equal(h.all().some(el => el.className?.startsWith('buzz ') || el.className === 'option'), false);
    h.update({ teams: [{ id: 'a', score: 200 }, { id: 'b', score: 200 }] });
    assert.equal(h.$('scene').textContent, 'Gagnant!');
    h.update({ teams: [{ id: 'a', score: 300 }, { id: 'b', score: 200 }] });
    assert.equal(h.$('scene').textContent, 'Gagnant!');
  }
});


test('zero scores never receive the winner message', () => {
  const h = harness(); h.join();
  for (const teams of [[{ id: 'a', score: 0 }], [{ id: 'a', score: 0 }, { id: 'b', score: 0 }]]) {
    h.update({ state: 'GAME_ENDED', currentQuestion: null, teams });
    assert.equal(h.$('scene').textContent, 'Bel effort!');
  }
  h.update({ teams: [{ id: 'a', score: 1 }, { id: 'b', score: 0 }] });
  assert.equal(h.$('scene').textContent, 'Gagnant!');
});

test('map marker questions display letter choices and submit the selected coordinates', () => {
 const h=harness(); h.join();
 h.update({state:'QUESTION_ACTIVE',currentCategoryAnswerMode:'SIMULTANEOUS',currentQuestion:{id:'map',type:'mapChoice',options:['A','B'],mapOptions:[{xRatio:.2,yRatio:.3},{xRatio:.5,yRatio:.6}]}});
 const choices=h.all().filter(el=>el.tag==='button' && el.className==='option');
 assert.equal(choices.length,2); choices[1].click();
 const lock=h.socket.sent.find(e=>e.type.endsWith('.LockAnswer'));
 assert.ok(lock.answer.type.endsWith('.MapPinSelection'));
 assert.equal(lock.answer.xRatio,.5);assert.equal(lock.answer.yRatio,.6);
});


test('unfinished written draft and its input survive every hourglass flip', () => {
  const h=harness();h.join();
  h.update({state:'QUESTION_ACTIVE',currentCategoryAnswerMode:'WRITTEN',currentQuestion:{id:'draft-flips',type:'textAnswer'},currentFlipNumber:0,submissions:{}});
  const original=h.all().find(e=>e['aria-label']==='Votre réponse écrite');original.value='Une réponse en cours';original.oninput();
  for(const currentFlipNumber of [1,2,3]) {
    h.update({currentFlipNumber});
    const input=h.all().find(e=>e['aria-label']==='Votre réponse écrite');
    assert.equal(input,original);assert.equal(input.value,'Une réponse en cours');
  }
  h.all().find(e=>e.tag==='button'&&e.textContent==='ENVOYER').click();
  assert.equal(h.socket.sent.at(-1).answer.text,'Une réponse en cours');
});


test('buzzer sends at pointer contact, ignores secondary presses and never duplicates on release click', () => {
  const h=harness();h.join();
  h.update({state:'QUESTION_ACTIVE',currentCategoryAnswerMode:'BUZZER',currentQuestion:{id:'fast-buzz',type:'textAnswer'}});
  const buzz=()=>h.all().find(e=>e.className?.startsWith('buzz'));
  buzz().events.pointerdown({button:2,preventDefault(){throw Error('Secondary button must be ignored');}});
  assert.equal(h.socket.sent.filter(e=>e.type.endsWith('.LockAnswer')).length,0);
  let prevented=false;buzz().events.pointerdown({button:0,isPrimary:true,preventDefault(){prevented=true;}});
  assert.equal(prevented,true);assert.equal(h.socket.sent.filter(e=>e.type.endsWith('.LockAnswer')).length,1);
  buzz().click();assert.equal(h.socket.sent.filter(e=>e.type.endsWith('.LockAnswer')).length,1);
});

test('predecoded phone audio starts locally on every press and fetches once per category', async () => {
  const {makePhoneSoundPlayer}=require('../main/assets/player/player.js');
  let fetched=0,started=0;
  class Context {
    constructor(){this.state='running';this.destination={};}
    decodeAudioData(){return Promise.resolve({decoded:true});}
    createBufferSource(){return {connect(){},start(){started++;},stop(){}};}
  }
  const audio=makePhoneSoundPlayer({AudioContext:Context,fetch:async url=>{fetched++;assert.match(url,/\/play\/sounds\/(owl|dog)\.mp3/);return {ok:true,arrayBuffer:async()=>new ArrayBuffer(4)};}});
  await audio.prepare('owl');audio.play();audio.play();
  assert.equal(started,2);assert.equal(fetched,1);
  await audio.prepare('owl');assert.equal(fetched,1);
  await audio.prepare('dog');audio.play();assert.equal(started,3);assert.equal(fetched,2);
});

test('a later phone still sounds and queues its own buzz but promotion does not replay it',()=> {
 let played=0;
 class Audio {constructor(url){this.src=url;}load(){}play(){played++;return Promise.resolve();}}
 const h=harness(null,'?room=1234',{Audio});h.join();
 h.update({state:'QUESTION_ACTIVE',categoryBuzzerSound:'owl',currentQuestion:{id:'oral',type:'textAnswer'},submissions:{},buzzQueue:[],buzzActiveTeamId:'b'});
 const buzz=()=>h.all().find(el=>el.className?.startsWith('buzz '));
 assert.equal(buzz().disabled,false);buzz().click();
 assert.equal(played,1);assert.ok(h.socket.sent.at(-1).type.endsWith('.LockAnswer'));
 h.update({buzzQueue:[{teamId:'b',questionId:'oral'},{teamId:'a',questionId:'oral'}]});
 assert.equal(buzz().className,'buzz queued');assert.equal(buzz().disabled,true);
 h.update({buzzActiveTeamId:'a',submissions:{a:{isLocked:true}}});
 assert.equal(buzz().className,'buzz pressed');assert.equal(played,1);
});

test('a suspended mobile context retries a queued buzz on activation exactly once', async () => {
 const {makePhoneSoundPlayer}=require('../main/assets/player/player.js');
 let context,started=0;const resumptions=[],statuses=[];
 class Context {
  constructor(){context=this;this.state='suspended';this.destination={};}
  resume(){return new Promise(resolve=>resumptions.push(resolve));}
  decodeAudioData(){return Promise.resolve({decoded:true});}
  createBufferSource(){return {connect(){},start(){started++;},stop(){}};}
 }
 const audio=makePhoneSoundPlayer({AudioContext:Context,fetch:async()=>({ok:true,arrayBuffer:async()=>new ArrayBuffer(4)})},status=>statuses.push(status));
 await audio.prepare('owl');audio.play();assert.equal(started,0);assert.ok(statuses.includes('blocked'));
 context.state='running';audio.unlock();for(const resolve of resumptions)resolve();await Promise.resolve();
 assert.equal(started,1);audio.unlock();assert.equal(started,1);
});

test('failed sound downloads report an error and the sound test retries the file', async () => {
 const {makePhoneSoundPlayer}=require('../main/assets/player/player.js');let requests=0;const statuses=[];
 class Context {constructor(){this.state='running';}decodeAudioData(){throw Error('Must not decode HTTP errors');}}
 const audio=makePhoneSoundPlayer({AudioContext:Context,fetch:async()=>{requests++;return {ok:false,status:404};}},(status,message)=>statuses.push([status,message]));
 await audio.prepare('dog');assert.ok(statuses.some(([s,m])=>s==='error'&&m.includes('404')));
 audio.play();await Promise.resolve();await Promise.resolve();assert.equal(requests,2);
});
