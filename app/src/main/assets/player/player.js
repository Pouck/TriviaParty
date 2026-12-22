(function (global) {
  'use strict';
  const eventPrefix = 'com.example.triviaparty.network.GameEvent.';
  const answerPrefix = 'com.example.triviaparty.model.AnswerValue.';
  const event = (name, fields = {}) => ({ type: eventPrefix + name, ...fields });
  const answer = (name, fields) => ({ type: answerPrefix + name, ...fields });
  const awaitingQuestion = state => ['LOBBY', 'SUBJECT_VOTING', 'CATEGORY_SELECT', 'CATEGORY_INTRO', 'WAGER_OPEN', 'WAGER_RESULTS'].includes(state.state);
  const hasChoices = state => ['multipleChoice', 'speedRace', 'mapChoice'].includes(state.currentQuestion?.type);
  const isImageRevealQuestion = state => state.currentQuestion?.type === 'guessWho' && Boolean(state.currentQuestion.imageRevealMode) && state.currentQuestion.imageRevealMode !== 'NONE';
  const usesBuzzer = state => isImageRevealQuestion(state) || state.currentCategoryAnswerMode!=='WRITTEN' && Boolean(state.currentQuestion) && state.currentQuestion.type !== 'ordering' && !hasChoices(state) &&
    (['textAnswer', 'guessWho'].includes(state.currentQuestion.type) || state.currentCategoryAnswerMode === 'BUZZER');
  function buzzerState(state, teamId, connected = true, pending = false) {
    if (!connected) return 'disconnected';
    if (state.state === 'GAME_ENDED') return 'ended';
    const own = state.submissions?.[teamId];
    if (own?.isCorrect === false || (state.textBuzzedTeamIds || []).includes(teamId)) return 'incorrect';
    if (own?.isCorrect === true) return 'correct';
    if (state.state !== 'QUESTION_ACTIVE' || state.questionReading || !state.currentQuestion) return 'waiting';
    if (own?.isLocked || pending) return 'pressed';
    if (usesBuzzer(state) && (state.buzzQueue || []).some(press => press.teamId === teamId && press.questionId === state.currentQuestion?.id)) return 'queued';
    return 'ready';
  }
  function makePhoneSoundPlayer(env, onStatus = () => {}) {
    const ids = ['wolf','owl','rooster','dog','bells','coyote','boat','train'];
    let context, selected, buffer, fallback, active, loading, pendingPlay = false, failed = false;
    function report(error) {
      failed = error?.name !== 'NotAllowedError';
      onStatus(failed ? 'error' : 'blocked', error?.message || '');
    }
    function bufferedPlay() {
      try {
        active?.stop(); active = context.createBufferSource(); active.buffer = buffer;
        active.connect(context.destination); active.start(); pendingPlay = false; failed = false;
        onStatus('playing');
      } catch (error) { report(error); }
    }
    function flush() {
      if (!pendingPlay) return;
      if (buffer && context?.state === 'running') bufferedPlay();
      else if (fallback && !buffer) { pendingPlay = false; htmlPlay(); }
    }
    function unlock() {
      const Context = env.AudioContext || env.webkitAudioContext;
      try {
        if (!context && Context) context = new Context({latencyHint:'interactive'});
        if (context && context.state !== 'running') {
          // Touch contact sends the buzz immediately; touch release can grant audio activation.
          Promise.resolve(context.resume()).then(flush).catch(report);
        } else if (context?.state === 'running') flush();
      } catch (error) { report(error); }
    }
    function htmlPlay() {
      try {
        if (!fallback) { onStatus('error', 'Aucun fichier audio chargé'); return; }
        fallback.volume = 1; fallback.muted = false; fallback.currentTime = 0;
        const result = fallback.play();
        if (result?.then) result.then(() => { failed = false; onStatus('playing'); }).catch(error => {
          pendingPlay = error?.name === 'NotAllowedError'; report(error);
        });
        else { failed = false; onStatus('playing'); }
      } catch (error) { report(error); }
    }
    function prepare(id, retry = false) {
      id = ids.includes(id) ? id : 'wolf';
      if (selected === id && !retry && (loading || fallback || buffer)) return loading;
      selected = id; buffer = null; failed = false; pendingPlay = false;
      const url = '/play/sounds/' + id + '.mp3?v=2';
      onStatus('loading');
      if (env.Audio) {
        fallback = new env.Audio(url); fallback.preload = 'auto';
        fallback.onerror = () => { if (selected === id) report(Error('Fichier audio inaccessible : ' + id)); };
        fallback.load?.();
      }
      unlock();
      loading = context && env.fetch ? env.fetch(url, {cache:'no-store'}).then(r => {
        if (!r.ok) throw Error('Chargement audio : HTTP ' + r.status); return r.arrayBuffer();
      }).then(bytes => context.decodeAudioData(bytes)).then(decoded => {
        if (selected === id) { buffer = decoded; flush(); }
      }).catch(error => { if (selected === id) { loading = null; report(error); } }) : null;
      return loading;
    }
    function play() {
      if (failed) prepare(selected, true);
      unlock();
      if (buffer && context) {
        if (context.state === 'running') bufferedPlay();
        else { pendingPlay = true; onStatus('blocked'); unlock(); }
      } else htmlPlay();
    }
    return {prepare, unlock, play};
  }
  const api = { event, answer, buzzerState, makePhoneSoundPlayer };
  if (typeof module !== 'undefined' && module.exports) module.exports = api;
  if (!global.document) return;

  const $ = id => document.getElementById(id);
  const soundButton = $('sound-button');
  const soundStatus = $('sound-status');
  const phoneSound = makePhoneSoundPlayer(global, (status, detail) => {
    soundButton.textContent = status === 'playing' ? 'Son ✓' : status === 'error' ? 'Son ✗' : 'Son';
    soundStatus.textContent = status === 'error' ? 'Son indisponible — touchez Réessayer le son.' : status === 'blocked' ? 'Touchez le bouton pour autoriser le son.' : '';
    soundStatus.title = detail || '';
  });
  let activationChime;
  soundButton.addEventListener('click', () => {
    phoneSound.prepare(state?.categoryBuzzerSound);
    phoneSound.unlock();
    try {
      if (!activationChime) { activationChime = new global.Audio('/tv/sounds/aria-correct.wav'); activationChime.preload = 'auto'; }
      activationChime.volume = .42;
      activationChime.currentTime = 0;
      const playback = activationChime.play();
      if (playback?.then) playback.then(() => { soundButton.textContent = 'Son ✓'; soundStatus.textContent = ''; })
        .catch(() => { soundStatus.textContent = 'Touchez de nouveau pour activer le son.'; });
      else { soundButton.textContent = 'Son ✓'; soundStatus.textContent = ''; }
    } catch (_) { soundStatus.textContent = 'Touchez de nouveau pour activer le son.'; }
  });
  document.addEventListener('pointerup', () => phoneSound.unlock(), true);
  document.addEventListener('touchend', () => phoneSound.unlock(), true);
  let socket, reconnectTimer, state, teamId = null, questionId = null, joined = false;
  let joinRequested = false, waitingApproval = false, pendingLock = false, lastView = '', playerId=null;
  let delegationAnsweredId = null;
  let wakeLock;
  let orderQuestionId = null, orderedIds = [];
  let wagerQuestionId = null, wagerDraft = 0;
  let voteRoundKey = null, voteDraft = [];
  let writtenKey='',writtenDraft='',writtenSubmitted=false,buzzDraft='';
  const declineAnswer=()=>send(event('DeclineAnswer',{teamId,questionId}));
  const roomFromLink = new URLSearchParams(location.search).get('room') || '';
  const storageKey = 'trivia-player:' + location.host;
  let identity = null;
  try { identity = JSON.parse(sessionStorage.getItem(storageKey)); } catch (_) {}
  if (identity && roomFromLink && identity.roomId !== roomFromLink) identity = null;
  $('name').value = identity?.teamName || '';
  $('player-name').value = identity?.playerName || '';
  playerId=identity?.playerId||null;
  function persist() {
    try {
      if (identity) sessionStorage.setItem(storageKey, JSON.stringify(identity));
      else sessionStorage.removeItem(storageKey);
    } catch (_) {}
  }
  function token() {
    const bytes = new Uint8Array(24);
    global.crypto.getRandomValues(bytes);
    return Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('');
  }
  function online() { return socket?.readyState === 1; }
  function updateJoinButton() {
    $('join-button').disabled=!online()||!state||waitingApproval||!$('name').value.trim()||Boolean(state.teamMode&&!$('player-name').value.trim());
  }
  $('name').addEventListener('input',updateJoinButton);$('player-name').addEventListener('input',updateJoinButton);
  function send(message) {
    if (!online()) return false;
    socket.send(JSON.stringify(message));
    return true;
  }
  function join() {
    if (!identity || joinRequested || !online()) return;
    joinRequested = true;
    send(event('JoinRoom', identity));
  }
  async function keepAwake() {
    try {
      if (navigator.wakeLock && document.visibilityState === 'visible' && teamId)
        wakeLock = await navigator.wakeLock.request('screen');
    } catch (_) {}
  }
  function connect() {
    clearTimeout(reconnectTimer);
    const current = new WebSocket((location.protocol === 'https:' ? 'wss://' : 'ws://') + location.host + '/play/ws');
    socket = current;
    joinRequested = false;
    current.onopen = () => {
      if (socket !== current) return;
      $('connection').textContent = 'Connecté à l’hôte';
      $('join-button').disabled = true;
      lastView = '';
      if (state) render();
      // Wait for the initial room snapshot before restoring a saved identity.
    };
    current.onmessage = message => {
      if (socket !== current) return;
      let data;
      try { data = JSON.parse(message.data); } catch (_) { return; }
      if (data.type === eventPrefix + 'RoomStateBroadcast') {
        state = data.session;
        phoneSound.prepare(state.categoryBuzzerSound);
        if (identity && identity.roomId !== state.roomId) {
          identity = null; teamId = null; joined = false; waitingApproval = false; persist();
          playerId=null;$('name').value='';$('player-name').value='';
          $('join-message').textContent = 'Une nouvelle partie a commencé. Rejoignez-la avec votre équipe.';
        }
        if (identity && !joined && !waitingApproval && (!state.teamMode || identity.playerName)) join();
        if (state.currentQuestion?.id !== questionId || state.submissions?.[teamId]?.isLocked ||
            (state.buzzQueue || []).some(press => press.teamId === teamId) || state.state !== 'QUESTION_ACTIVE') pendingLock = false;
        render();
      } else if (data.type === eventPrefix + 'JoinResponse') {
        $('join-message').textContent = data.message;
        if (data.success) {
          teamId = data.teamId;playerId=data.playerId||null;if(identity)identity.playerId=playerId;joined = true; waitingApproval = false; persist(); keepAwake();
        } else {
          teamId = null;
          waitingApproval = Boolean(data.requiresHostApproval);
          if (!waitingApproval) { identity = null; persist(); }
        }
        lastView = ''; render();
      } else if (data.type === eventPrefix + 'HourglassTick' && state) {
        state.currentFlipNumber = data.flipNumber;
        state.elapsedSecondsInFlip = data.elapsedSecondsInFlip;

      } else if (data.type === eventPrefix + 'ErrorEvent') {
        $('feedback').textContent = data.message;
      }
    };
    current.onclose = () => {
      if (socket !== current) return;
      $('connection').textContent = 'Connexion perdue — reconnexion en cours… Vérifiez le Wi-Fi.';
      $('join-button').disabled = true;
      pendingLock = false; waitingApproval = false; joined = false; lastView = '';
      render();
      document.querySelectorAll('#game button, #game input').forEach(control => { control.disabled = true; });
      reconnectTimer = setTimeout(connect, 1500);
    };
    current.onerror = () => { $('connection').textContent = 'Hôte inaccessible. Vérifiez que vous utilisez le même Wi-Fi.'; };
  }
  $('join-form').addEventListener('submit', e => {
    e.preventDefault();
    phoneSound.unlock();
    const teamName = $('name').value.trim(), playerName=$('player-name').value.trim(), roomId = state?.roomId;
    if (!teamName || state?.teamMode && !playerName || !roomId || !online()) return;
    identity = { teamName, playerName:state.teamMode?playerName:'', roomId, sessionToken: identity?.sessionToken || token() };
    persist(); waitingApproval = false; joinRequested = false;
    $('join-message').textContent = 'Connexion de votre équipe…';
    join();
  });
  function node(tag, text, className) {
    const result = document.createElement(tag);
    if (text != null) result.textContent = text;
    if (className) result.className = className;
    return result;
  }
  function button(text, handler, className = '', disabled = false) {
    const result = node('button', text, className);
    result.type = 'button'; result.disabled = disabled || !online();
    result.addEventListener('click', handler);
    return result;
  }
  function lock() {
    if (!joined || !usesBuzzer(state) || pendingLock || buzzerState(state, teamId, online()) !== 'ready') return;
    if (send(event('LockAnswer', { teamId, questionId, answer: answer('TextSelection', { text: 'BUZZ' }) }))) {
      if (state.buzzerSoundsEnabled !== false) phoneSound.play();
      pendingLock = true; lastView = ''; render();
      setTimeout(() => { pendingLock = false; lastView = ''; render(); }, 1200);
    }
  }
  function choose(index) {
    if (!joined || !hasChoices(state) || pendingLock || buzzerState(state, teamId, online()) !== 'ready') return;
    if (send(event('LockAnswer', { teamId, questionId, answer: state.currentQuestion.type === 'mapChoice' ? answer('MapPinSelection', state.currentQuestion.mapOptions[index]) : answer('MultipleChoiceSelection', { optionIndex: index }) }))) {
      pendingLock = true; lastView = ''; render();
    }
  }
  // Ronde Délégation: buzz, then the buzzer names a delegate (or answers itself), then that team picks an option.
  function delegationBuzz() {
    if (!joined || pendingLock || !online() || state?.state !== 'QUESTION_ACTIVE' || state.specialRound?.delegation) return;
    if (send(event('LockAnswer', { teamId, questionId, answer: answer('TextSelection', { text: 'BUZZ' }) }))) {
      if (state.buzzerSoundsEnabled !== false) phoneSound.play();
      pendingLock = true; lastView = ''; render();
      setTimeout(() => { pendingLock = false; lastView = ''; render(); }, 1200);
    }
  }
  function delegationScene(scene, special, sittingOut, status) {
    const delegation = special.delegation;
    const nameOf = id => state.teams.find(team => team.id === id)?.name || '';
    if (sittingOut) { scene.append(node('p', 'Vous ne participez pas à la ronde Délégation : regardez le téléviseur.', 'waiting-message')); return; }
    if (!delegation) {
      const buzz = button('', delegationBuzz, 'buzz ' + (pendingLock ? 'pressed' : 'ready'), pendingLock);
      buzz.addEventListener('pointerdown', ev => {
        if (buzz.disabled || ev.isPrimary === false || (ev.button != null && ev.button !== 0)) return;
        ev.preventDefault(); delegationBuzz();
      });
      buzz.append(node('strong', 'BUZZER'));
      scene.append(buzz);
      return;
    }
    const mineToChoose = delegation.phase === 'CHOOSING' && delegation.buzzerId === teamId;
    const answering = delegation.phase === 'ANSWERING' && (delegation.delegateId || delegation.buzzerId) === teamId;
    if (status === 'teammate') { scene.append(node('p', 'Un coéquipier répond déjà pour votre équipe.', 'waiting-message')); return; }
    if (mineToChoose) {
      scene.append(node('h2', 'Qui répond ?'));
      scene.append(node('p', 'Confiez la réponse à une autre équipe, ou répondez vous-mêmes pour jouer toute la mise.'));
      const list = node('div', null, 'choices');
      (special.participantIds || []).filter(id => id !== teamId).forEach(id => {
        const other = state.teams.find(team => team.id === id);
        if (other) list.append(button(other.name + ' · ' + other.score + ' pts', () => send(event('ChooseDelegate', { teamId, delegateId: id })), 'option'));
      });
      list.append(button('Nous répondons', () => send(event('ChooseDelegate', { teamId })), 'selected'));
      scene.append(list);
      return;
    }
    if (answering) {
      scene.append(node('h2', delegation.delegateId ? 'Vous répondez pour ' + nameOf(delegation.buzzerId) : 'À vous de répondre !'));
      const list = node('div', null, 'choices');
      (state.currentQuestion.options || []).forEach((text, index) => list.append(button(text, () => {
        if (send(event('LockAnswer', { teamId, questionId, answer: answer('MultipleChoiceSelection', { optionIndex: index }) }))) { delegationAnsweredId = questionId; lastView = ''; render(); }
      }, 'option', delegationAnsweredId === questionId)));
      scene.append(list);
      return;
    }
    scene.append(node('p', delegation.phase === 'CHOOSING' ? nameOf(delegation.buzzerId) + ' choisit qui répondra…'
      : nameOf(delegation.delegateId || delegation.buzzerId) + ' répond' + (delegation.delegateId ? ' pour ' + nameOf(delegation.buzzerId) : '') + '…', 'waiting-message'));
  }
  function arrange(from, to) {
    if (!joined || state?.state !== 'QUESTION_ACTIVE' || state.currentQuestion?.type !== 'ordering' ||
        pendingLock || buzzerState(state, teamId, online()) !== 'ready') return;
    to = Math.max(0, Math.min(orderedIds.length - 1, to));
    if (from < 0 || from >= orderedIds.length || from === to) return;
    const next = orderedIds.slice(); next.splice(to, 0, next.splice(from, 1)[0]); orderedIds = next;
    send(event('UpdateDraftAnswer', { teamId, questionId,
      answer: answer('OrderingSelection', { orderedItemIds: orderedIds.slice() }) }));
    lastView = ''; render();
  }
  function submitOrder() {
    if (!joined || state?.state !== 'QUESTION_ACTIVE' || state.currentQuestion?.type !== 'ordering' ||
        pendingLock || buzzerState(state, teamId, online()) !== 'ready') return;
    if (send(event('LockAnswer', { teamId, questionId,
      answer: answer('OrderingSelection', { orderedItemIds: orderedIds.slice() }) }))) {
      pendingLock = true; lastView = ''; render();
    }
  }
  function orderingCards(scene, status) {
    const editable = state.state === 'QUESTION_ACTIVE' && status === 'ready';
    const question = state.currentQuestion;
    const list = node('div', null, 'ordering-list');
    scene.append(node('p', 'Glissez les événements : du plus ancien au plus récent.', 'ordering-help'));
    orderedIds.forEach((id, index) => {
      const item = question.items.find(item => item.id === id);
      const row = node('div', null, 'ordering-card');
      // Color belongs to the event, so it stays recognizable after moving it.
      const colors = ['#254f78', '#285d49', '#65416f', '#72522b', '#5d4850', '#345e68'];
      row.style.backgroundColor = colors[question.items.findIndex(item => item.id === id) % colors.length];
      row.append(node('span', String(index + 1), 'order-position'), node('span', item.text, 'order-text'));
      row.tabIndex = editable ? 0 : -1;
      row.setAttribute('aria-label', 'Position '+(index+1)+' : '+item.text);
      row.addEventListener('keydown', e => {
        if(!editable || !['ArrowUp','ArrowDown'].includes(e.key)) return;
        e.preventDefault(); arrange(index,index+(e.key==='ArrowUp'?-1:1));
      });
      let drag = null;
      row.addEventListener('pointerdown', e => {
        if (!editable) return;
        e.preventDefault();
        const rect = row.getBoundingClientRect();
        drag = { y: e.clientY, center: rect.top + rect.height / 2, delta: 0, questionId };
        row.setPointerCapture?.(e.pointerId);
        row.style.zIndex = '2'; row.className = 'ordering-card dragging';
      });
      row.addEventListener('pointermove', e => {
        if (!drag) return;
        drag.delta = e.clientY - drag.y;
        row.style.transform = 'translateY(' + drag.delta + 'px)';
      });
      row.addEventListener('pointerup', () => {
        if (!drag) return;
        const center = drag.center + drag.delta;
        const target = Array.from(list.children).filter(card => card !== row).filter(card => {
          const rect = card.getBoundingClientRect(); return center > rect.top + rect.height / 2;
        }).length;
        const current = drag.questionId === questionId;
        drag = null; row.style.transform = ''; row.style.zIndex = ''; row.className = 'ordering-card';
        if (current) arrange(index, target);
      });
      row.addEventListener('pointercancel', () => {
        drag = null; row.style.transform = ''; row.style.zIndex = ''; row.className = 'ordering-card';
      });
      list.append(row);
    });
    scene.append(list);
    if (state.state === 'QUESTION_ACTIVE') scene.append(button(pendingLock || state.submissions?.[teamId]?.isLocked ?
      'ORDRE ENVOYÉ' : 'ENVOYER L’ORDRE', submitOrder, 'order-submit', !editable));
  }
  let quitArmed = false, lastPanel = '';
  const typedAnswerOf = sub => {
    if (!sub || sub.declined) return null;
    const text = sub.typedText || sub.answer?.text;
    return text && text !== 'BUZZ' && text.trim() ? text : null;
  };
  // Pause, quit, contests and votes of a hostless game, kept apart from the question view.
  // ---- feedback on the question just played: every tap is sent at once, the comment goes with "Prêt" ----
  const FB_GROUPS = [['good', 'bad'], ['diff1', 'diff2', 'diff3']];
  const FB_FLAGS = [['wrong_answer', 'Mauvaise réponse'], ['unclear', 'Pas clair'], ['image_problem', 'Problème d’image'],
    ['seen', 'Déjà vue'], ['boring', 'Ennuyeuse'], ['inappropriate', 'Inapproprié']];
  let fbQuestion = null, fbPicked = [], fbText = '', fbSentText = '', lastFeedback = '', fbDrawn = false;
  const sendFeedback = (question, tag, on, text) => send(event('SubmitFeedback', { teamId, questionId: question, tag, on, text: text || '' }));
  function flushFeedback() {
    const text = fbText.trim();
    if (fbQuestion && text && text !== fbSentText && sendFeedback(fbQuestion, 'comment', true, text)) fbSentText = text;
  }
  function renderFeedbackPanel() {
    const panel = $('feedback-panel');
    const shown = Boolean(teamId && state?.currentQuestion && ['REVEAL_ANSWER', 'WAGER_RESULTS', 'ROUND_SUMMARY'].includes(state.state));
    const current = shown ? state.currentQuestion.id : null;
    if (fbQuestion && fbQuestion !== current) {
      flushFeedback(); fbQuestion = null; fbPicked = []; fbText = ''; fbSentText = ''; lastFeedback = '';
    }
    if (!shown) { if (fbDrawn) { panel.replaceChildren(); fbDrawn = false; } return; }
    fbQuestion = current;
    const signature = JSON.stringify([current, fbPicked, online() && joined, Boolean(state.hostless)]);
    if (signature === lastFeedback) return;
    lastFeedback = signature; fbDrawn = true;
    const can = online() && joined;
    const toggle = tag => {
      const group = FB_GROUPS.find(g => g.includes(tag));
      const on = !fbPicked.includes(tag);
      if (on && group) group.filter(other => other !== tag && fbPicked.includes(other)).forEach(other => {
        fbPicked = fbPicked.filter(x => x !== other); sendFeedback(current, other, false);
      });
      fbPicked = on ? fbPicked.concat(tag) : fbPicked.filter(x => x !== tag);
      sendFeedback(current, tag, on);
      lastFeedback = ''; renderFeedbackPanel();
    };
    const choice = (tag, label, negative) => {
      const b = button(label, () => toggle(tag), (fbPicked.includes(tag) ? 'on' : '') + (negative ? ' negative' : ''), !can);
      b.setAttribute('aria-pressed', String(fbPicked.includes(tag)));
      return b;
    };
    const row = (className, ...buttons) => { const r = node('div', null, 'fb-row ' + className); r.append(...buttons); return r; };
    panel.replaceChildren();
    panel.append(node('p', 'Votre avis sur cette question', 'fb-title'));
    panel.append(row('fb-two', choice('good', '👍 Bonne'), choice('bad', '👎 Mauvaise', true)));
    panel.append(row('fb-three', choice('diff1', '1 Facile'), choice('diff2', '2 Moyen'), choice('diff3', '3 Difficile')));
    panel.append(row('fb-flags', ...FB_FLAGS.map(([tag, label]) => choice(tag, label))));
    const area = node('textarea'); area.maxLength = 300; area.value = fbText; area.placeholder = 'Un mot pour expliquer (facultatif)';
    area.setAttribute('aria-label', 'Commentaire sur la question');
    panel.append(area);
    if (!state.hostless) {
      const submit = button(fbText.trim() && fbText.trim() === fbSentText ? 'ENVOYÉ ✓' : 'ENVOYER', () => {
        flushFeedback(); submit.textContent = 'ENVOYÉ ✓'; submit.disabled = true;
      }, 'fb-send', !can || !fbText.trim() || fbText.trim() === fbSentText);
      area.oninput = () => { fbText = area.value; submit.textContent = 'ENVOYER'; submit.disabled = !can || !fbText.trim(); };
      panel.append(submit);
    } else area.oninput = () => { fbText = area.value; };
  }
  function renderHostlessPanel() {
    const panel = $('hostless-panel');
    if (!state?.hostless || !teamId) { if (lastPanel) { panel.replaceChildren(); lastPanel = ''; } return; }
    const quitSet = state.quitTeamIds || [];
    const signature = JSON.stringify([state.state, state.pausedByTeamId, state.resumeVotes, state.contests, state.contestQuotaUsed, quitArmed,
      state.state === 'REVEAL_ANSWER' ? state.teams.map(team => [team.id, state.submissions?.[team.id]?.isCorrect]) : null, quitSet]);
    if (signature === lastPanel) return;
    lastPanel = signature;
    panel.replaceChildren();
    const can = online() && joined;
    if (state.pausedByTeamId) {
      const pauser = state.teams.find(team => team.id === state.pausedByTeamId);
      const others = state.teams.filter(team => team.id !== state.pausedByTeamId && !quitSet.includes(team.id)).length;
      const votes = state.resumeVotes || [];
      panel.append(node('h2', 'Partie en pause'));
      panel.append(node('p', (pauser?.name || 'Une équipe') + ' a mis la partie en pause.'));
      if (state.pausedByTeamId === teamId) panel.append(button('REPRENDRE', () => send(event('ResumeGame', { teamId })), '', !can));
      else {
        panel.append(button('DEMANDER LA REPRISE (' + votes.length + '/' + others + ')', () => send(event('ResumeGame', { teamId })), votes.includes(teamId) ? 'selected' : '', !can || votes.includes(teamId)));
        panel.append(node('p', 'La partie reprend quand toutes les autres équipes le demandent.', 'muted'));
      }
      return;
    }
    // Votes this team is asked for.
    (state.contests || []).filter(c => !c.outcome && (c.voterIds || []).includes(teamId) && c.votes?.[teamId] === undefined).forEach(c => {
      const target = state.teams.find(team => team.id === c.targetTeamId);
      const typed = typedAnswerOf(state.submissions?.[c.targetTeamId]);
      const card = node('div', null, 'contest-card');
      card.append(node('h2', c.kind === 'NEAR_MISS' ? 'Réponse proche' : 'Contestation'));
      card.append(node('p', (target?.name || 'Une équipe') + ' a répondu « ' + (typed || '…') + ' ».'));
      const accepted = state.currentQuestion?.acceptableAnswers;
      if (accepted?.length) card.append(node('p', 'Réponses acceptées : ' + accepted.join(' / '), 'muted'));
      card.append(node('p', c.toCorrect ? 'Faut-il accepter cette réponse ?' : 'Faut-il refuser cette réponse ?'));
      const row = node('div', null, 'wager-stakes');
      row.append(button('OUI', () => send(event('CastContestVote', { teamId, contestId: c.id, approve: true })), '', !can));
      row.append(button('NON', () => send(event('CastContestVote', { teamId, contestId: c.id, approve: false })), '', !can));
      card.append(row);
      panel.append(card);
    });
    const waiting = (state.contests || []).filter(c => !c.outcome && !(c.voterIds || []).includes(teamId));
    if (waiting.length) panel.append(node('p', 'Les autres équipes votent…', 'waiting-message'));
    // Contest buttons under the typed answers, once the answer is revealed.
    if (state.state === 'REVEAL_ANSWER' && ['textAnswer', 'guessWho'].includes(state.currentQuestion?.type)) {
      const used = (state.contestQuotaUsed?.[teamId] || 0) + (state.contests || []).filter(c => !c.outcome && c.byTeamId === teamId).length;
      const rows = state.teams.map(team => {
        const sub = state.submissions?.[team.id], typed = typedAnswerOf(sub);
        if (!typed || typeof sub.isCorrect !== 'boolean') return null;
        const asked = (state.contests || []).some(c => c.targetTeamId === team.id);
        const allowed = team.id === teamId ? !sub.isCorrect : sub.isCorrect;
        const row = node('div', null, 'answer-row');
        row.append(node('span', team.name + ' : « ' + typed + ' » ' + (sub.isCorrect ? '✓' : '✗')));
        if (allowed && !asked && used < 3) row.append(button('CONTESTER', () => send(event('ContestAnswer', { teamId, targetTeamId: team.id, questionId })), '', !can));
        return row;
      }).filter(Boolean);
      if (rows.length) { panel.append(node('h2', 'Réponses')); rows.forEach(row => panel.append(row)); }
    }
    if (state.state !== 'GAME_ENDED') {
      const bar = node('div', null, 'game-controls');
      if (state.state !== 'LOBBY') bar.append(button('PAUSE', () => send(event('PauseGame', { teamId })), 'secondary', !can));
      bar.append(button(quitArmed ? 'CONFIRMER : QUITTER LA PARTIE' : 'QUITTER', () => {
        if (!quitArmed) { quitArmed = true; lastPanel = ''; renderHostlessPanel(); return; }
        send(event('QuitGame', { teamId })); quitArmed = false;
      }, 'secondary', !can));
      panel.append(bar);
    }
  }

  function render() {
    $('join').hidden = Boolean(teamId);
    $('game').hidden = !teamId;
    $('player-name-field').hidden = !state?.teamMode;
    $('player-name').required=Boolean(state?.teamMode);
    updateJoinButton();
    if (!teamId || !state) return;
    renderHostlessPanel();
    renderFeedbackPanel();
    const me = state.teams.find(team => team.id === teamId);
    $('team').textContent = state.teamMode && identity?.playerName ? identity.playerName+' · '+(me?.name||identity.teamName) : me?.name || identity?.teamName || '';
    $('score').textContent = (me?.score || 0) + ' pts';
    // The Ronde hématophage: a red page, its own cagnotte, and only the teams taking part answer.
    const special = state.specialRound && state.currentCategory === state.specialRound.category ? state.specialRound : null;
    const sittingOut = Boolean(special && special.participantIds.length && !special.participantIds.includes(teamId));
    const delegating = Boolean(special && special.kind === 'DELEGATION');
    if (typeof document !== 'undefined' && document.documentElement?.classList) {
      document.documentElement.classList.toggle('special-round', Boolean(special));
      document.documentElement.classList.toggle('special-delegation', delegating);
    }
    // The pot gathers wrong-answer penalties and lost stakes; the next right answer takes all of it.
    const potLine = $('pot');
    const inGame = !['LOBBY', 'GAME_ENDED'].includes(state.state);
    potLine.style.visibility = inGame ? 'visible' : 'hidden';
    if (inGame) {
      // Points lost on this question wait for the next one; only the rest can be won now.
      const mark = state.potBeforeQuestion;
      const lastSpecial = special?.lastResult && special.lastResult.questionId === state.currentQuestion?.id ? Object.values(special.lastResult.penalties || {}).reduce((a, b) => a + b, 0) : 0;
      const pot = special ? special.cagnotte || 0 : state.pot || 0;
      const claimable = special ? pot - lastSpecial : mark && mark.questionId === state.currentQuestion?.id ? Math.min(pot, mark.amount) : pot;
      const pending = pot - claimable;
      potLine.textContent = 'Cagnotte : ' + claimable + ' pts' + (pending > 0 ? ' \u00b7 +' + pending + ' \u00e0 venir' : '');
    }
    questionId = state.currentQuestion?.id;
    const claimOwner=state.answeringPlayerIds?.[teamId];
    const teammateOwns = Boolean(state.teamMode && claimOwner && claimOwner!==playerId);
    if (state.currentQuestion?.type === 'ordering') {
      const items = state.currentQuestion.items || [];
      const saved = state.submissions?.[teamId]?.answer?.orderedItemIds;
      const valid = Array.isArray(saved) && saved.length === items.length && new Set(saved).size === items.length &&
        saved.every(id => items.some(item => item.id === id));
      if (orderQuestionId !== questionId) {
        orderQuestionId = questionId;
        orderedIds = valid ? saved.slice() : items.map(item => item.id);
      } else if (valid && (teammateOwns || state.submissions?.[teamId]?.isLocked)) {
        // A teammate owns the answer, or it is locked: show the team's order, not a stale local one.
        orderedIds = saved.slice();
      }
    }
    const baseStatus = buzzerState(state, teamId, online() && joined, pendingLock);
    // The team's own verdict still shows to the teammates who did not answer.
    const status = teammateOwns && !['correct', 'incorrect', 'ended', 'disconnected'].includes(baseStatus) ? 'teammate' : baseStatus;
    const choiceMode = !awaitingQuestion(state) && hasChoices(state);
    const selectedIndex = state.submissions?.[teamId]?.answer?.optionIndex;
    const signature = JSON.stringify([status, questionId, state.state, state.currentQuestion?.type,
      state.currentCategoryAnswerMode, state.buzzActiveTeamId, state.buzzQueue, state.currentQuestion?.options, state.currentQuestion?.items, orderedIds, selectedIndex,
      state.categoryWagerQuestionId, state.categoryWagerLimits?.[teamId], state.categoryWagers?.[teamId],state.categoryWagerProposals?.[teamId],
      state.state === 'GAME_ENDED' ? state.teams.map(team => [team.id, team.score]) : null,
      state.subjectVoting, voteDraft,state.hostless?state.answerTimerTeamId:null,(state.hostless?[state.teams.length,state.hostless.teamSlots]:null),state.questionReading,state.readingQuestionId,state.currentCategoryAnswerMode==='WRITTEN'?0:state.currentFlipNumber,state.readyTeamIds,
      state.submissions?.[teamId]?.isLocked,state.submissions?.[teamId]?.isCorrect,state.submissions?.[teamId]?.answer?.text,
      state.teamMode&&claimOwner!==playerId?claimOwner:null,
      special ? [special.volunteerIds, special.declinedIds, special.playerStances, special.participantIds, special.cagnotte, special.kind, special.delegation, special.delegationResult] : null]);
    if (signature === lastView) return;
    lastView = signature;
    const labels = {
      teammate:'Un co\u00e9quipier r\u00e9pond d\u00e9j\u00e0',
      waiting: 'En attente', ready: 'À vous de jouer', pressed: 'Vous avez la parole',
      queued: 'Buzz enregistré · attendez votre tour', blocked: 'Une autre équipe répond', incorrect: 'Mauvaise réponse · désactivé',
      correct: 'Bonne réponse', ended: 'Partie terminée', disconnected: 'Reconnexion…'
    };
    const scene = $('scene');
    // Rebuilding the scene drops the focused text field and with it the keyboard: put the focus back afterwards.
    const typing = typeof document !== 'undefined' && document.activeElement && scene.contains && scene.contains(document.activeElement) &&
      document.activeElement.tagName === 'INPUT' ? { start: document.activeElement.selectionStart, end: document.activeElement.selectionEnd } : null;
    if (typing && typeof queueMicrotask === 'function') queueMicrotask(() => {
      const field = scene.querySelector && scene.querySelector('input[type="text"]');
      if (!field || field.disabled) return;
      field.focus({ preventScroll: true });
      try { field.setSelectionRange(typing.start ?? field.value.length, typing.end ?? field.value.length); } catch (_) {}
    });
    scene.replaceChildren(); $('feedback').textContent = '';
    if(status==='teammate'&&state.state==='QUESTION_ACTIVE'&&!state.questionReading)
      scene.append(node('p','Un co\u00e9quipier r\u00e9pond d\u00e9j\u00e0 pour votre \u00e9quipe.','waiting-message'));
    if(state.questionReading && state.readingQuestionId) {
      const ready=(state.readyTeamIds||[]).includes(teamId);
      scene.append(node('h2','Lisez la question sur le téléviseur'));
      scene.append(button(ready?'PRÊT ✓':'PRÊT',()=>send(event('PlayerReady',{teamId,questionId:state.readingQuestionId,clueIndex:state.currentFlipNumber})),ready?'selected':'',ready||!online()||!joined));
      scene.append(node('p',ready?'En attente des autres équipes…':'La suite commence quand toutes les équipes sont prêtes.'));
      return;
    }
    if(state.currentCategoryAnswerMode==='WRITTEN' && ['QUESTION_ACTIVE','ANSWER_REVIEW'].includes(state.state) && !state.questionReading) {
      const key=state.roomId+':'+questionId;
      if(key!==writtenKey) {writtenKey=key;writtenDraft='';writtenSubmitted=false;}
      const own=state.submissions?.[teamId];
      if(writtenSubmitted && !own?.isLocked && state.state==='QUESTION_ACTIVE') writtenDraft='';
      writtenSubmitted=Boolean(own?.isLocked);const submitted=own?.isLocked||pendingLock;const locked=submitted||state.state==='ANSWER_REVIEW'||status==='teammate';
      scene.append(node('h2',own?.isCorrect===true?'Réponse acceptée':own?.isCorrect===false?'Réponse refusée':submitted?'Réponse envoyée':state.state==='ANSWER_REVIEW'?'Temps écoulé':'Votre réponse'));
      const input=node('input');input.type='text';input.maxLength=240;input.autocomplete='off';input.value=own?.answer?.text||writtenDraft;input.disabled=locked;input.setAttribute('aria-label','Votre réponse écrite');
      input.oninput=()=>{writtenDraft=input.value;submit.disabled=!writtenDraft.trim()||!online()||!joined;};
      scene.append(input);
      const submit=button('ENVOYER',()=>{if(send(event('LockAnswer',{teamId,questionId,answer:answer('TextSelection',{text:writtenDraft.trim()})}))) {pendingLock=true;lastView='';render();}},'',locked||!writtenDraft.trim()||!online()||!joined);
      input.onkeydown=e=>{if(e.key==='Enter'&&!submit.disabled){e.preventDefault();submit.click();}};
      // Same controls before and after sending, so nothing moves when the answer is validated.
      if(locked) submit.textContent=submitted?'ENVOYÉ ✓':'TEMPS ÉCOULÉ';
      scene.append(submit);
      scene.append(node('p',locked?(own?.isCorrect!=null?'En attente des autres validations…':submitted?(state.hostless?'Correction en cours…':'Validation par l’hôte…'):'Aucune réponse envoyée.'):'','status-slot'));
      if(state.hostless&&!state.questionReading){const pass=button('PASSER',declineAnswer,'secondary',locked);if(locked)pass.style.visibility='hidden';scene.append(pass);}
      return;
    }
    if (state.state === 'SUBJECT_VOTING' && state.subjectVoting) {
      const vote = state.subjectVoting;
      const roundKey = state.roomId + ':' + vote.round;
      if (voteRoundKey !== roundKey) { voteRoundKey = roundKey; voteDraft = (vote.ballots?.[teamId] || []).slice(); }
      scene.append(node('h2', vote.hostTieBreak ? 'L’hôte départage les sujets' : vote.round === 1 ? 'Choisissez les catégories' : 'Départagez les égalités'));
      if (vote.selected.length) scene.append(node('p', 'Déjà retenus : ' + vote.selected.join(' · ')));
      if (vote.hostTieBreak) return;
      const slots = vote.settings.categories - vote.selected.length;
      scene.append(node('p', 'Choisissez jusqu’à ' + slots + (slots === 1 ? ' sujet' : ' sujets') + ', puis confirmez.'));
      const choices = node('div', null, 'choices');
      vote.candidates.forEach(subject => {
        const chosen = voteDraft.includes(subject);
        choices.append(button(subject, () => {
          voteDraft = chosen ? voteDraft.filter(value => value !== subject) : voteDraft.concat(subject);
          lastView = ''; render();
        }, chosen ? 'selected' : 'option', !online() || !joined || !chosen && voteDraft.length >= slots));
      });
      scene.append(choices);
      scene.append(button('CONFIRMER LE VOTE', () => send(event('SubmitSubjectVote', { teamId, round: vote.round, subjects: voteDraft.slice() })),
        '', !online() || !joined || !voteDraft.length));
      if (vote.ballots?.[teamId]) scene.append(node('p', 'Vote enregistré. Vous pouvez le modifier avant la fermeture.', 'muted'));
      return;
    }
    if (state.state === 'WAGER_OPEN') {
      const limit = state.categoryWagerLimits?.[teamId];
      if (!Number.isInteger(limit)) {
        scene.append(node('p', 'En attente de la première question…', 'waiting-message'));
        return;
      }
      const locked = state.categoryWagers?.[teamId] != null;
      const proposal=state.categoryWagerProposals?.[teamId];
      if(state.teamMode&&locked) {
        scene.append(node('h2','Mise approuv\u00e9e'));
        scene.append(node('p',state.categoryWagers[teamId]+' pts · la majorit\u00e9 de votre \u00e9quipe a accept\u00e9 cette mise.','waiting-message'));
        return;
      }
      if(state.teamMode&&proposal?.status==='PENDING') {
        const eligible=proposal.eligiblePlayerIds||[],approved=proposal.approvedPlayerIds||[],rejected=proposal.rejectedPlayerIds||[];
        const threshold=Math.floor(eligible.length/2)+1,voted=approved.includes(playerId)||rejected.includes(playerId);
        scene.append(node('h2','Approbation de mise'));
        scene.append(node('p','Proposition : '+proposal.amount+' pts. '+approved.length+'/'+threshold+' approbations requises.','wager-amount'));
        if(proposal.proposerPlayerId===playerId)scene.append(node('p','En attente des votes de vos co\u00e9quipiers. Refus : '+rejected.length+'/'+eligible.length+'.','muted'));
        else if(eligible.includes(playerId)) {
          if(voted)scene.append(node('p','Votre vote est enregistr\u00e9. En attente des autres co\u00e9quipiers.','muted'));
          else {
            scene.append(button('APPROUVER',()=>send(event('VoteCategoryWager',{teamId,questionId:state.categoryWagerQuestionId,proposalId:proposal.id,approve:true})),'selected'));
            scene.append(button('REFUSER',()=>send(event('VoteCategoryWager',{teamId,questionId:state.categoryWagerQuestionId,proposalId:proposal.id,approve:false})),'option'));
          }
        } else scene.append(node('p','Seuls les co\u00e9quipiers connect\u00e9s lors de la proposition peuvent voter.','muted'));
        return;
      }
      if(state.teamMode&&proposal?.status==='REJECTED')scene.append(node('p','La proposition a \u00e9t\u00e9 refus\u00e9e. Vous pouvez en proposer une autre.','muted'));
      const stakes = [10, 20, 30, 40], chosen = locked ? state.categoryWagers[teamId] : null;
      scene.append(node('h2', 'Votre mise'));
      scene.append(node('p', 'Pour la première question uniquement. Bonne réponse : mise gagnée ; erreur ou absence de réponse : mise perdue, versée à la cagnotte. Vous pouvez miser plus que votre score.'));
      const choose = amount => {
        if (!joined || state.state !== 'WAGER_OPEN' || locked) return;
        if (send(event('SubmitCategoryWager', { teamId, questionId: state.categoryWagerQuestionId, amount }))) {
          stakeButtons.forEach(each => { each.disabled = true; });
        }
      };
      const stakeButtons = [], row = node('div', null, 'wager-stakes');
      stakes.forEach(amount => { const each = button(amount + ' pts', () => choose(amount), chosen === amount ? 'selected' : 'option', locked || !joined); stakeButtons.push(each); row.append(each); });
      scene.append(row);
      const none = button('Pas de mise', () => choose(0), chosen === 0 ? 'selected centered' : 'option centered', locked || !joined); stakeButtons.push(none);
      scene.append(none);
      scene.append(node('p', locked ? 'Mise confirmée : ' + chosen + ' pts' : (state.teamMode ? 'Touchez un montant : un coéquipier doit l’approuver.' : 'Touchez un montant pour verrouiller votre mise.'), 'muted'));
      return;
    }
    if (state.state === 'GAME_ENDED') {
      const highestScore = Math.max(...state.teams.map(team => team.score));
      const winner = Boolean(me) && me.score > 0 && me.score === highestScore;
      const result = node('p', winner ? 'Gagnant!' : 'Bel effort!', 'game-result');
      result.setAttribute('role', 'status');
      scene.append(result);
      return;
    }
    if (delegating && state.state === 'QUESTION_ACTIVE' && !state.questionReading && state.currentQuestion) {
      delegationScene(scene, special, sittingOut, status);
      return;
    }
    if (choiceMode) {
      const choices = node('div', null, 'choices');
      if (sittingOut) scene.append(node('p', 'Vous ne participez pas à la ronde hématophage : regardez le téléviseur.', 'waiting-message'));
      (state.currentQuestion.options || []).forEach((text, index) => {
        const option = button(text, () => choose(index), index === selectedIndex ? 'selected' : 'option', status !== 'ready' || sittingOut);
        option.setAttribute('aria-pressed', String(index === selectedIndex));
        choices.append(option);
      });
      scene.append(choices);
    }
    if (!awaitingQuestion(state) && state.currentQuestion?.type === 'ordering') orderingCards(scene, status);
    if (state.hostless && state.state === 'LOBBY') {
      const ready = (state.readyTeamIds || []).includes(teamId);
      scene.append(node('h2', 'Équipes : ' + state.teams.length + ' / ' + state.hostless.teamSlots));
      scene.append(button(ready ? 'PRÊT ✓' : 'PRÊT', () => send(event('SetLobbyReady', { teamId, ready: !ready })), ready ? 'selected' : '', !online() || !joined));
      scene.append(node('p', ready ? 'Touchez de nouveau pour annuler. La partie commence quand toutes les équipes sont prêtes.' : 'La partie commence quand toutes les équipes sont prêtes.'));
      return;
    }
    if (state.hostless && ['REVEAL_ANSWER', 'WAGER_RESULTS', 'ROUND_SUMMARY'].includes(state.state)) {
      const ready = (state.readyTeamIds || []).includes(teamId);
      scene.append(button(ready ? 'PRÊT ✓' : 'PRÊT POUR LA SUITE', () => { flushFeedback(); send(event('SetLobbyReady', { teamId, ready: !ready })); }, ready ? 'selected' : '', !online() || !joined));
      scene.append(node('p', ready ? 'En attente des autres équipes…' : 'La suite commence quand toutes les équipes sont prêtes, ou dans quelques secondes.'));
    }
    if (special && state.state === 'CATEGORY_INTRO' && !special.participantIds.length) {
      // Team mode: this player's own answer, and what the team's majority says; otherwise the team's answer.
      const stances = special.playerStances || {};
      const mine = state.teamMode && playerId ? stances[playerId] : undefined;
      const volunteering = state.teamMode && playerId ? mine === true : (special.volunteerIds || []).includes(teamId);
      const declining = state.teamMode && playerId ? mine === false : (special.declinedIds || []).includes(teamId);
      scene.append(node('h2', delegating ? 'Ronde Délégation' : 'Ronde hématophage'));
      scene.append(node('p', delegating
        ? 'La première équipe qui buzze peut confier la réponse à une autre équipe de la ronde : bonne réponse, elle gagne le plein tarif et sa déléguée la moitié ; mauvaise réponse, c’est l’inverse. Les points perdus alimentent la cagnotte et gonflent les enjeux. Au moins trois équipes jouent : sans volontaires, elles sont tirées au sort.'
        : 'La première bonne réponse prend 20 points aux autres équipes de la ronde, plus la cagnotte. Une mauvaise réponse coûte 10 points. Au moins deux équipes jouent : sans volontaires, elles sont tirées au sort.'));
      const row = node('div', null, 'wager-stakes');
      row.append(button(volunteering ? 'JE PARTICIPE ✓' : 'JE PARTICIPE', () => send(event('SpecialVolunteer', { teamId, volunteering: !volunteering, declining: false })), volunteering ? 'selected' : '', !online() || !joined));
      row.append(button(declining ? 'JE PASSE ✓' : 'JE PASSE', () => send(event('SpecialVolunteer', { teamId, volunteering: false, declining: !declining })), declining ? 'selected' : '', !online() || !joined));
      scene.append(row);
      scene.append(node('p', volunteering || declining ? 'Touchez de nouveau pour annuler.' : 'Touchez pour vous porter volontaire, ou pour passer.', 'muted'));
      if (state.teamMode) {
        const mates = (state.players || []).filter(p => p.teamId === teamId && p.isConnected);
        const yes = mates.filter(p => stances[p.id] === true).length, no = mates.filter(p => stances[p.id] === false).length;
        const verdict = (special.volunteerIds || []).includes(teamId) ? 'L’équipe participe' : (special.declinedIds || []).includes(teamId) ? 'L’équipe passe' : 'La majorité de l’équipe décide';
        scene.append(node('p', verdict + ' (' + yes + ' pour, ' + no + ' contre, ' + mates.length + ' joueurs).', 'muted'));
      } else if (!volunteering && !declining) {
        scene.append(node('p', 'Une équipe qui passe n’est tirée au sort que s’il manque des équipes.', 'muted'));
      }
      return;
    }
    if (awaitingQuestion(state) || !state.currentQuestion) {
      const waiting = node('p', state.state === 'GAME_ENDED' ? 'Partie terminée' :
        (!online() || !joined ? 'Reconnexion…' : 'En attente…'), 'waiting-message');
      waiting.setAttribute('role', 'status');
      scene.append(waiting);
    }
    if (state.hostless && state.state === 'QUESTION_ACTIVE' && !state.questionReading) {
      if (usesBuzzer(state)) {
        if (state.answerTimerTeamId === teamId) {
          scene.append(node('h2', 'À vous de répondre !'));
          const input = node('input'); input.type = 'text'; input.maxLength = 240; input.autocomplete = 'off';
          input.value = buzzDraft; input.setAttribute('aria-label', 'Votre réponse');
          const sendAnswer = () => { const text = buzzDraft.trim(); if (text && send(event('SubmitBuzzAnswer', { teamId, questionId, text }))) buzzDraft = ''; };
          input.oninput = () => { buzzDraft = input.value; };
          input.onkeydown = e => { if (e.key === 'Enter') { e.preventDefault(); sendAnswer(); } };
          scene.append(input, button('RÉPONDRE', sendAnswer));
        }
      } else if (!state.submissions?.[teamId]?.isLocked && !awaitingQuestion(state)) {
        scene.append(button('PASSER', declineAnswer, 'secondary'));
      }
    }
    if (!awaitingQuestion(state) && usesBuzzer(state)) {
      const buzz = button('', lock, 'buzz ' + status, status !== 'ready');
      if (status === 'queued') scene.append(node('p', 'Buzz enregistré · vous répondrez si les joueurs précédents se trompent.', 'waiting-message'));
      else if (status === 'pressed') scene.append(node('p', state.buzzActiveTeamId === teamId ? 'À vous de répondre !' : 'Buzz envoyé…', 'waiting-message'));
      // Send at first contact, not after the finger is released. Click remains for keyboard/accessibility.
      buzz.addEventListener('pointerdown', event => {
        if (buzz.disabled || event.isPrimary === false || (event.button != null && event.button !== 0)) return;
        event.preventDefault();lock();
      });
      buzz.setAttribute('aria-label', 'Buzzer — ' + labels[status]);
      buzz.append(node('strong', status === 'disconnected' ? 'Reconnexion…' : 'BUZZER'));
      scene.append(buzz);
    }
  }
  document.addEventListener('visibilitychange', () => {
    if (document.visibilityState === 'visible') {
      if (!socket || socket.readyState > 1) connect();
      keepAwake();
    } else if (wakeLock) { wakeLock.release().catch(() => {}); wakeLock = null; }
  });
  connect();
})(typeof window !== 'undefined' ? window : globalThis);
