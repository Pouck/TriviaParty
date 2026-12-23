(function (root) {
  "use strict";
  var namespace = "urn:x-cast:com.example.triviaparty";
  var phases = ["LOBBY", "SUBJECT_VOTING", "CATEGORY_SELECT", "CATEGORY_INTRO", "WAGER_OPEN", "WAGER_RESULTS", "QUESTION_ACTIVE", "ANSWER_REVIEW", "REVEAL_ANSWER", "ROUND_SUMMARY", "GAME_ENDED"];

  function parseState(data) {
    try {
      var state = typeof data === "string" ? JSON.parse(data) : data;
      if (!state || state.type !== "state" || state.version !== 1 || phases.indexOf(state.phase) < 0 ||
          typeof state.roomId !== "string" || !Array.isArray(state.teams) || !Array.isArray(state.categories)) return null;
      if (!state.teams.every(function (t) { return t && typeof t.name === "string" && Number.isFinite(t.score); })) return null;
      if (state.question && (typeof state.question.prompt !== "string" || !Array.isArray(state.question.options))) return null;
      return state;
    } catch (_) { return null; }
  }

  function safeImageUrl(value, pageLocation, allowedOrigin) {
    if (typeof value !== "string") return null;
    if (value.indexOf("data:image/") === 0) return value;
    try {
      var url = new URL(value);
      var currentLocation = pageLocation || root.location;
      // The published receiver page is HTTPS, but Cast permits its media
      // resources to come from HTTP. Keep the phone's LAN URL so the TV can
      // fetch game media directly without a computer-side HTTPS relay.
      var sameOriginHttp = url.protocol === "http:" && (currentLocation && url.host === currentLocation.host || allowedOrigin && url.origin === allowedOrigin);
      return url.protocol === "https:" || sameOriginHttp ? url.href : null;
    }
    catch (_) { return null; }
  }

  // Display format metadata once, separate from the subject and subtitle.
  function categoryPresentation(state) {
    function key(value) { return value.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().replace(/[?!.]/g, '').replace(/\s+/g, ' ').trim(); }
    var formats = [], titleParts = [];
    // Imported names also append compound formats, e.g. "Qui suis-je écrit".
    var formatSuffix = /(?:^|\s+(?:[-–—]\s*)?)(qui\s+suis[-–—\s]+je\s*\??(?:\s*(?:[-–—]\s*)?(?:[ée]crit(?:e|es|s)?|oral(?:e|es|s)?|au buzzer))?|qcm|choix multiples|buzzer|chronologie|r[ée]ponses? [ée]crites?|r[ée]ponses? simultan[ée]es)\s*$/i;
    (state.category || '').split(/\s+[-–—]\s+/).filter(Boolean).forEach(function (part) {
      var match;
      while ((match = formatSuffix.exec(part))) {
        var label = match[1];
        formats.push(/^qui\s+suis/i.test(label) ? 'Qui suis-je ?' : key(label) === 'qcm' ? 'Choix multiples' : label.trim());
        part = part.slice(0, match.index).trim();
      }
      if (part) {
        // A numbered edition belongs to its preceding title, even across a dash.
        if (/^\d+$/.test(part) && titleParts.length) titleParts[titleParts.length - 1] += '\u00a0' + part;
        else titleParts.push(part.replace(/(\S)\s+(\d+)$/, '$1\u00a0$2'));
      }
    });
    var mode = state.categoryAnswerMode === 'WRITTEN' ? 'Réponses écrites' : state.categoryAnswerMode === 'BUZZER' ? 'Buzzer' : 'Réponses simultanées';
    var modeKeys = state.categoryAnswerMode === 'WRITTEN' ? ['reponse ecrite','reponses ecrites'] : [key(mode)];
    var seen = [], types = [];
    (state.categoryQuestionTypes || []).concat(formats).forEach(function (type) {
      if (typeof type !== 'string' || !type.trim()) return;
      type = type.replace(/\s+[–—-]\s+réponse écrite$/i, '').trim();
      if (/^qui\s+suis[-–—\s]+je/i.test(type)) type = 'Qui suis-je ?';
      var normalized = key(type);
      if (modeKeys.indexOf(normalized) >= 0 || seen.indexOf(normalized) >= 0) return;
      seen.push(normalized); types.push(type);
    });
    return { titleParts: titleParts.length ? titleParts : ['Nouvelle catégorie'], types: types, mode: mode };
  }

  function stopImageReveal(canvas) {
    if (!canvas) return;
    canvas._stopped = true;
    if (canvas._animationFrame) root.cancelAnimationFrame(canvas._animationFrame);
    canvas._animationFrame = 0;
  }

  function applyImageReveal(wrapper, image, question, answerRevealed, latestState) {
    // An image request can finish after the next question has replaced its
    // scene. Never start an animation for a detached, obsolete question.
    if (!wrapper || !image || !document.documentElement.contains(wrapper)) return;
    var mode = question.imageRevealMode;
    // The host may publish the question and its image mode in adjacent state
    // updates. The music mode is already authoritative for image QSJ, so mask
    // the source image on the first render instead of flashing it unpixelated.
    if ((!mode || mode === "NONE") && latestState && latestState.inRoundMusicMode === "IMAGE_GUESS_WHO") mode = "PIXELATE";
    if ((mode !== "PIXELATE" && mode !== "BLUR" && mode !== "SHUFFLE" && mode !== "UNCOVER") || answerRevealed) return;
    // A later state tick may arrive before a slow image request finishes.
    // Never create/hide behind a zero-sized canvas; let image.onload start it.
    if (!image || !image.complete || !image.naturalWidth || !image.naturalHeight) return;
    var steps = Math.max(2, Number(question.imageRevealSteps) || 5);
    var state = latestState || { question: question, flip: Number(question.imageRevealStep) || 0, secondsRemaining: 32, secondsPerFlip: 32 };
    var canvas = wrapper.querySelector("canvas.progressive-image");
    if (canvas) {
      if (canvas._revealMode !== mode) {
        stopImageReveal(canvas);
        canvas.remove(); canvas = null;
      }
    }
    if (canvas) {
      canvas._latestState = state;
      canvas._stateUpdatedAt = root.performance ? root.performance.now() : Date.now();
      // Reuse the renderer closure created with this canvas. A fresh call to
      // applyImageReveal has no access to that closure's canvas/context state.
      if (!canvas._animationFrame && canvas._draw) canvas._animationFrame = root.requestAnimationFrame(canvas._draw);
      return;
    }
    canvas = document.createElement("canvas");
    var context = canvas.getContext("2d");
    if (!context) return;
    canvas.className = "progressive-image";
    canvas.setAttribute("aria-label", "Image partiellement r\u00e9v\u00e9l\u00e9e");
    canvas._latestState = state;
    canvas._revealMode = mode;
    canvas._stateUpdatedAt = root.performance ? root.performance.now() : Date.now();
    // Match the sampler's output backing size. CSS expands this to the TV panel.
    canvas.width = Math.min(1000, image.naturalWidth || 1000);
    canvas.height = Math.max(1, Math.round(canvas.width * image.naturalHeight / image.naturalWidth));
    image.hidden = true;
    wrapper.insertBefore(canvas, image);

    function seeded(seed) {
      var value = seed >>> 0;
      return function () { value = (value * 1664525 + 1013904223) >>> 0; return value / 4294967296; };
    }
    function permutation(count, seed) {
      var random = seeded(seed), values = Array.from({ length: count }, function (_, index) { return index; });
      for (var i = values.length - 1; i > 0; i--) {
        var j = Math.floor(random() * (i + 1)), temp = values[i]; values[i] = values[j]; values[j] = temp;
      }
      return values;
    }
    var imageSeed = String(question.id || "image").split("").reduce(function (value, character) {
      return (value * 31 + character.charCodeAt(0)) >>> 0;
    }, 7);
    var tileCols = mode === "SHUFFLE" ? 20 : 32, tileRows = mode === "SHUFFLE" ? 15 : 24;
    var totalTiles = tileCols * tileRows;
    var initialShuffle = mode === "SHUFFLE" ? permutation(totalTiles, imageSeed) : null;
    var fixOrder = mode === "SHUFFLE" ? permutation(totalTiles, imageSeed ^ 0x9e3779b9) : null;
    var fixSwaps = [];
    if (mode === "SHUFFLE") {
      var probe = initialShuffle.slice();
      for (var fixedIndex = 0; fixedIndex < totalTiles; fixedIndex++) {
        var place = fixOrder[fixedIndex], found = probe.indexOf(place);
        fixSwaps.push([place, found]);
        if (found !== place) { var swap = probe[place]; probe[place] = probe[found]; probe[found] = swap; }
      }
    }
    var revealOrder = mode === "UNCOVER" ? permutation(totalTiles, imageSeed ^ 0x517cc1b7) : null;
    function draw() {
      canvas._animationFrame = 0;
      if (canvas._stopped) return;
      var current = canvas._latestState || state;
      var currentFlip = Math.max(0, Number(current.question && current.question.imageRevealStep) || 0);
      var hasCurrentRemaining = current.secondsRemaining !== null && current.secondsRemaining !== undefined && Number.isFinite(Number(current.secondsRemaining));
      var duration = Math.max(1, Number(current.secondsPerFlip) || 32);
      var currentRemaining = hasCurrentRemaining ? Math.max(0, Math.min(duration, Number(current.secondsRemaining))) : duration;
      var now = root.performance ? root.performance.now() : Date.now();
      var elapsedInFlip = Math.min(duration, Math.max(0, duration - currentRemaining) + (current.timerPaused ? 0 : Math.max(0, now - canvas._stateUpdatedAt) / 1000));
      var currentRevealDuration = Math.max(0, Number(current.imageRevealDurationSeconds) || 0);
      var progress = currentRevealDuration > 0 ? Math.min(1, elapsedInFlip / currentRevealDuration) : Math.min(1, (currentFlip + elapsedInFlip / duration) / steps);
      if (current.phase === "QUESTION_ACTIVE" || current.phase === "ANSWER_REVIEW") progress = Math.min(.999, progress);
      if (progress >= 1) progress = 0.999;
      if (mode !== "PIXELATE") context.clearRect(0, 0, canvas.width, canvas.height);
      if (mode === "PIXELATE") {
        var pixelLimit = Math.min(60, canvas.width), limitProgress = 0.65;
        // Fewer source samples make the opening mosaic blocks visibly larger.
        var pixelStart = Math.min(4, pixelLimit);
        var pixelSpan = Math.max(1, canvas.width - pixelStart);
        var revealTail = Math.max(0, (progress - limitProgress) / (1 - limitProgress));
        var resolution = progress <= limitProgress
          ? ((pixelLimit - pixelStart) * progress / limitProgress) / pixelSpan
          : (pixelLimit - pixelStart + (canvas.width - pixelLimit) * (0.1 * revealTail + 0.9 * Math.pow(revealTail, 2.5))) / pixelSpan;
        var pixelWidth = Math.max(pixelStart, Math.min(canvas.width, Math.round(pixelStart + pixelSpan * resolution)));
        // Keep a fixed-size buffer and draw into a variable-width region. This
        // matches the sampler's one-pixel progression without resizing a canvas
        // every frame (which can flash black on TV compositors). Never render
        // the full-resolution source until the answer is explicitly revealed.
        pixelWidth = progress >= 1 ? canvas.width : Math.min(canvas.width - 1, Math.max(pixelStart, pixelWidth));
        var small = canvas._pixelBuffer || (canvas._pixelBuffer = document.createElement("canvas"));
        if (small.width !== canvas.width) small.width = canvas.width;
        var smallHeight = Math.max(1, Math.round(pixelWidth * canvas.height / canvas.width));
        if (small.height !== canvas.height) small.height = canvas.height;
        var smallContext = small.getContext("2d");
        if (!smallContext) return;
        smallContext.imageSmoothingEnabled = true;
        smallContext.drawImage(image, 0, 0, pixelWidth, smallHeight);
        context.imageSmoothingEnabled = false;
        context.drawImage(small, 0, 0, pixelWidth, smallHeight, 0, 0, canvas.width, canvas.height);
        context.imageSmoothingEnabled = true;
      } else if (mode === "BLUR") {
        context.filter = "blur(" + (Math.pow(1 - progress, 2.2) * 88 * canvas.width / 720) + "px)";
        context.drawImage(image, 0, 0, canvas.width, canvas.height); context.filter = "none";
      } else if (mode === "SHUFFLE") {
        var mapping = initialShuffle.slice(), fixedCount = Math.floor(totalTiles * progress);
        for (var j = 0; j < fixedCount; j++) {
          var pair = fixSwaps[j], left = pair[0], right = pair[1];
          if (left !== right) { var temp = mapping[left]; mapping[left] = mapping[right]; mapping[right] = temp; }
        }
        var sourceWidth = image.naturalWidth / tileCols, sourceHeight = image.naturalHeight / tileRows;
        for (var cell = 0; cell < totalTiles; cell++) {
          var source = mapping[cell];
          context.drawImage(image, (source % tileCols) * sourceWidth, Math.floor(source / tileCols) * sourceHeight, sourceWidth + 1, sourceHeight + 1,
            (cell % tileCols) * canvas.width / tileCols, Math.floor(cell / tileCols) * canvas.height / tileRows, canvas.width / tileCols + 0.5, canvas.height / tileRows + 0.5);
        }
      } else {
        context.fillStyle = "#11111d"; context.fillRect(0, 0, canvas.width, canvas.height);
        var count = Math.floor(totalTiles * progress);
        for (var k = 0; k < count; k++) {
          var tile = revealOrder[k], col = tile % tileCols, row = Math.floor(tile / tileCols);
          var sx = Math.floor(col * image.naturalWidth / tileCols), sy = Math.floor(row * image.naturalHeight / tileRows);
          context.drawImage(image, sx, sy, Math.ceil(image.naturalWidth / tileCols), Math.ceil(image.naturalHeight / tileRows),
            Math.floor(col * canvas.width / tileCols), Math.floor(row * canvas.height / tileRows), Math.ceil(canvas.width / tileCols), Math.ceil(canvas.height / tileRows));
        }
      }
      if (!canvas._stopped && !current.timerPaused && current.phase === "QUESTION_ACTIVE") canvas._animationFrame = root.requestAnimationFrame(draw);
    }
    canvas._draw = draw;
    // Paint the initial obscured frame synchronously so the source image never
    // flashes and the display never briefly shows a blank/black canvas.
    draw();
  }

  // Some Cast devices cannot start HTMLMediaElement playback (PIPELINE_ERROR_INITIALIZATION_FAILED)
  // although Web Audio works. This wrapper offers the small subset of the Audio element API
  // used below (play/pause/currentTime/volume/playbackRate/onended/onerror) on top of Web Audio.
  function WebAudioElement(context, url) {
    var self = this, buffer = null, loading = null, loadedUrl = null, source = null, gain = null;
    var src = url || '', volume = 1, rate = 1, offset = 0, startedAt = 0;
    self.paused = true; self.ended = false; self.muted = false; self.preload = 'auto';
    self.error = null; self.onended = null; self.onerror = null;
    function position() {
      if (self.paused) return offset;
      var length = buffer ? buffer.duration : 0;
      var played = offset + (context.currentTime - startedAt) * rate;
      return length ? Math.min(played, length) : played;
    }
    function stopSource() {
      if (!source) return;
      source.onended = null;
      try { source.stop(0); } catch (_) {}
      try { source.disconnect(); } catch (_) {}
      source = null;
    }
    function applyGain() { if (gain) gain.gain.value = self.muted ? 0 : volume; }
    function fail(code) {
      self.error = { code: code, message: 'WebAudio load failed' };
      if (typeof self.onerror === 'function') { try { self.onerror({ target: self }); } catch (_) {} }
    }
    function load() {
      if (loading && loadedUrl === src) return loading;
      var requested = loadedUrl = src;
      buffer = null; self.error = null;
      loading = root.fetch(requested).then(function (response) {
        if (!response.ok) throw new Error('HTTP ' + response.status);
        return response.arrayBuffer();
      }).then(function (bytes) {
        return new Promise(function (resolve, reject) {
          var pending = context.decodeAudioData(bytes, resolve, reject);
          if (pending && pending.then) pending.then(resolve, reject);
        });
      }).then(function (decoded) {
        if (requested === src) buffer = decoded;
        return decoded;
      }, function (error) {
        if (requested === src) fail(2);
        throw error;
      });
      return loading;
    }
    function start() {
      stopSource();
      if (!buffer || self.paused) return;
      var length = buffer.duration;
      if (offset >= length) offset = 0;
      source = context.createBufferSource(); source.buffer = buffer;
      source.playbackRate.value = rate;
      gain = gain || context.createGain(); applyGain();
      source.connect(gain); gain.connect(context.destination);
      var current = source;
      current.onended = function () {
        if (source !== current) return;
        source = null; self.paused = true; self.ended = true; offset = 0;
        if (typeof self.onended === 'function') { try { self.onended({ target: self }); } catch (_) {} }
      };
      startedAt = context.currentTime;
      current.start(0, offset);
    }
    Object.defineProperty(self, 'src', {
      get: function () { return src; },
      set: function (value) { stopSource(); src = String(value || ''); buffer = null; loading = null; loadedUrl = null; offset = 0; self.paused = true; self.ended = false; }
    });
    Object.defineProperty(self, 'volume', { get: function () { return volume; }, set: function (value) { volume = Math.max(0, Math.min(1, Number(value) || 0)); applyGain(); } });
    Object.defineProperty(self, 'playbackRate', {
      get: function () { return rate; },
      set: function (value) {
        var next = Number(value) || 1;
        if (!self.paused && source) { offset = position(); startedAt = context.currentTime; source.playbackRate.value = next; }
        rate = next;
      }
    });
    Object.defineProperty(self, 'currentTime', {
      get: function () { return position(); },
      set: function (value) { offset = Math.max(0, Number(value) || 0); if (!self.paused) start(); }
    });
    self.load = function () { load().catch(function () {}); };
    self.play = function () {
      self.paused = false; self.ended = false;
      var resume = context.state === 'suspended' && context.resume ? Promise.resolve(context.resume()).catch(function () {}) : Promise.resolve();
      return resume.then(load).then(function () { if (!self.paused) start(); });
    };
    self.pause = function () {
      if (self.paused) return;
      offset = position(); self.paused = true; stopSource();
    };
  }

  function makeSoundPlayer(doc, options) {
    options = options || {};
    var audioVersion=null;
    var buzzerContext=null,buzzerBuffer=null,buzzerSource=null,buzzerKey=null;
    function resumeBuzzer() {
      if(buzzerContext && buzzerContext.resume) {
        try { var resumed=buzzerContext.resume();if(resumed && resumed.catch) resumed.catch(function(){}); } catch(_) {}
      }
    }
    // Decode the short cue while players are joining, rather than fetching it on a press.
    function warmBuzzer() {
      var Context=root.AudioContext || root.webkitAudioContext;
      if(!origin || !Context || !root.fetch) return;
      var key=origin+'/tv/sounds/buzzer.wav'+(audioVersion?'?v='+encodeURIComponent(audioVersion):'');
      if(key===buzzerKey) return;
      buzzerKey=key;buzzerBuffer=null;
      try {
        if(!buzzerContext) buzzerContext=new Context({latencyHint:'interactive'});
        root.fetch(key).then(function(response){if(!response.ok)throw new Error('Buzzer unavailable');return response.arrayBuffer();})
          .then(function(bytes){return buzzerContext.decodeAudioData(bytes);})
          .then(function(buffer){if(buzzerKey===key)buzzerBuffer=buffer;})
          .catch(function(){if(buzzerKey===key)buzzerKey=null;});
        resumeBuzzer();
      } catch(_) {buzzerKey=null;}
    }
    // Only the most recently activated debug display may play audio. Cast is independent.
    var debugOwner=true, channel=null, ownerId=String(Date.now())+'-'+Math.random();
    if(options.localAudio && root.BroadcastChannel) {
      channel=new root.BroadcastChannel('triviaparty-debug-audio');
      if(channel.unref) channel.unref();
      channel.onmessage=function(event) {
        if(event.data && event.data.type==='claim' && event.data.owner!==ownerId) {
          debugOwner=false; enabled=false; stop();
          if(control) { control.style.display='block'; control.textContent='Activer le son ici'; }
        }
      };
    }
    // The Cast receiver itself is served by the phone's local web server, so
    // its origin is already valid before the first game-state message arrives.
    // This lets the sound check at Cast startup fetch its MP3 without waiting
    // for the host's first state broadcast.
    // Hosted (HTTPS) Cast receivers play through Web Audio; see WebAudioElement.
    var sharedAudioContext = null;
    function newAudio(url) {
      var Context = root.AudioContext || root.webkitAudioContext;
      if (root.location && root.location.protocol === 'https:' && Context && root.fetch) {
        sharedAudioContext = sharedAudioContext || new Context();
        return new WebAudioElement(sharedAudioContext, url);
      }
      return new root.Audio(url);
    }
    var queued=[],audio, origin = root.location && root.location.protocol !== 'https:' ? root.location.origin : null, control = doc.getElementById('tv-audio-control'), enabled = !options.localAudio, attempt = 0, controlTimeout=null;
    var anitraMusicUrl='/tv/music/anitra-dance.mp3';
    var catMusicUrl='/tv/music/cat-theme.mp3';
    var desiredMusic=null, activeMusicKey=null, musicCue=null, musicBed=null, musicToken=0, musicTimer=null, musicPaused=false;
    var warmedAnitra=null, musicAssetOrigin=null;
    function fadeMusic(player,target,milliseconds,token,done) {
      if(!player)return; var start=player.volume,begin=Date.now(),duration=Math.max(100,milliseconds);
      function step(){if(token!==musicToken)return;var t=Math.min(1,(Date.now()-begin)/duration);player.volume=Math.max(0,Math.min(1,start+(target-start)*t));
        if(t<1)root.requestAnimationFrame(step);else if(done)done();}
      root.requestAnimationFrame(step);
    }
    function playMusicMedia(player,token){
      try {
        var playback=player.play();
        if(playback&&playback.then)playback.then(function(){if(token!==musicToken)return;if(options.onAudioStatus)options.onAudioStatus('playing');if(controlTimeout){root.clearTimeout(controlTimeout);controlTimeout=null;}if(control)control.style.display='none';})
          .catch(function(error){if(token===musicToken)report(error,true);});
      } catch(error) { if(token===musicToken)report(error,true); }
    }
    function pauseMusic(){if(musicTimer){root.clearTimeout(musicTimer);musicTimer=null;}musicPaused=true;[musicCue,musicBed].forEach(function(player){if(player)player.pause();});}
    function stopMusic(fadeMs){
      var token=++musicToken;if(musicTimer){root.clearTimeout(musicTimer);musicTimer=null;}activeMusicKey=null;musicPaused=false;
      [musicCue,musicBed].forEach(function(player){if(!player)return;if(fadeMs)fadeMusic(player,0,fadeMs,token,function(){player.pause();player.currentTime=0;player.playbackRate=1;});else{player.pause();player.currentTime=0;player.volume=0;player.playbackRate=1;}});
    }
    function startMusicBed(token){
      if(token!==musicToken||!desiredMusic||desiredMusic.mode!=='GUESS_WHO')return;
      var oldBed=musicBed,base=origin||(root.location&&root.location.origin)||'';musicBed=musicBed||newAudio(base+catMusicUrl);musicBed.preload='auto';musicBed.pause();musicBed.currentTime=0;musicBed.volume=0;
      musicBed.onerror=function(){if(token===musicToken)report({name:'MediaError',code:musicBed.error&&musicBed.error.code},true);};
      playMusicMedia(musicBed,token);
      fadeMusic(musicBed,.32,800,token);fadeMusic(musicCue,0,800,token,function(){if(musicCue){musicCue.pause();musicCue.currentTime=0;}});
      if(oldBed&&oldBed!==musicBed)fadeMusic(oldBed,0,400,token,function(){oldBed.pause();oldBed.currentTime=0;});
    }
    function startMusic(request){
      var token=++musicToken,oldCue=musicCue,oldBed=musicBed;if(musicTimer){root.clearTimeout(musicTimer);musicTimer=null;}
      activeMusicKey=request.key;musicPaused=false;
      var base=origin||(root.location&&root.location.origin)||'';
      if(request.mode==='IMAGE_GUESS_WHO'){
        musicCue=musicCue||warmedAnitra||newAudio(base+anitraMusicUrl);warmedAnitra=null;musicCue.preload='auto';musicCue.pause();musicCue.currentTime=0;musicCue.playbackRate=1;musicCue.volume=0;
        musicCue.onerror=function(){if(token===musicToken)report({name:'MediaError',code:musicCue.error&&musicCue.error.code},true);};
        playMusicMedia(musicCue,token);fadeMusic(musicCue,.45,650,token);
        [oldCue,oldBed].forEach(function(player){if(player&&player!==musicCue)fadeMusic(player,0,650,token,function(){player.pause();player.currentTime=0;player.playbackRate=1;});});
        musicTimer=root.setTimeout(function(){if(token===musicToken)fadeMusic(musicCue,0,850,token,function(){musicCue.pause();musicCue.currentTime=0;});},Math.max(0,(Math.max(.85,Number(request.duration)||32)-.85)*1000));
        return;
      }
      musicCue=musicCue||warmedAnitra||newAudio(base+anitraMusicUrl);warmedAnitra=null;musicCue.preload='auto';musicCue.pause();musicCue.currentTime=0;musicCue.playbackRate=1;musicCue.volume=0;
      musicCue.onerror=function(){if(token===musicToken)report({name:'MediaError',code:musicCue.error&&musicCue.error.code},true);};
      playMusicMedia(musicCue,token);fadeMusic(musicCue,.45,650,token);
      [oldCue,oldBed].forEach(function(player){if(player&&player!==musicCue){if(request.speedUp)player.playbackRate=1.8;fadeMusic(player,0,request.speedUp?1000:650,token,function(){player.pause();player.currentTime=0;player.playbackRate=1;});}});
      if(request.mode==='GUESS_WHO')musicTimer=root.setTimeout(function(){startMusicBed(token);},4125);
      else musicTimer=root.setTimeout(function(){if(token===musicToken)fadeMusic(musicCue,0,850,token,function(){musicCue.pause();musicCue.currentTime=0;});},Math.max(500,(request.duration-.5)*1000));
    }
    function syncMusic(request){
      desiredMusic=request;
      if(!enabled)return;
      if(!request||!request.mode){if(activeMusicKey)stopMusic(200);return;}
      if(request.paused){if(!musicPaused)pauseMusic();return;}
      if(activeMusicKey!==request.key){startMusic(request);return;}
      if(musicPaused){musicPaused=false;[musicCue,musicBed].forEach(function(player){if(player&&!player.ended)playMusicMedia(player,musicToken);});
        if(request.mode==='GUESS_WHO'&&!musicBed&&musicCue)musicTimer=root.setTimeout(function(){startMusicBed(musicToken);},Math.max(0,(4.125-musicCue.currentTime)*1000));
        else if(request.mode==='IMAGE_GUESS_WHO'&&musicCue)musicTimer=root.setTimeout(function(){fadeMusic(musicCue,0,850,musicToken,function(){musicCue.pause();musicCue.currentTime=0;});},Math.max(0,(request.duration-musicCue.currentTime-.85)*1000));
        else if(request.mode!=='GUESS_WHO'&&musicCue)musicTimer=root.setTimeout(function(){fadeMusic(musicCue,0,850,musicToken,function(){musicCue.pause();musicCue.currentTime=0;});},Math.max(500,(request.duration-musicCue.currentTime-.5)*1000));}
    }
    function stopAnswer() { queued=[];++attempt; if(buzzerSource){try{buzzerSource.stop();}catch(_){}buzzerSource=null;} if (audio) { audio.onended = null; if (audio.pause) audio.pause(); } }
    function stop() { stopAnswer(); stopMusic(350); }
    function primeMusicPlayers() {
      if(!root.Audio || desiredMusic) return;
      var base=origin||(root.location&&root.location.origin)||'';
      if(!musicCue) { musicCue=warmedAnitra||newAudio(base+anitraMusicUrl); warmedAnitra=null; }
      if(!musicBed) musicBed=newAudio(base+catMusicUrl);
      musicAssetOrigin=origin;
      [musicCue,musicBed].forEach(function(player){
        if(!player || !player.paused) return;
        player.preload='auto';player.volume=0;player.muted=true;player.currentTime=0;
        try {
          var priming=player.play();
          if(priming&&priming.then) priming.then(function(){player.pause();player.currentTime=0;player.muted=false;player.volume=0;})
            .catch(function(){player.muted=false;player.volume=0;});
          else {player.pause();player.currentTime=0;player.muted=false;}
        } catch(_) {player.muted=false;player.volume=0;}
      });
    }
    function report(error, musicPlayback) {
      var blocked = error && error.name === "NotAllowedError";
      // A missing/temporarily unreachable file should not permanently disable
      // all later music and answer cues. Only an autoplay block needs an
      // explicit activation before playback can be retried.
      if (blocked && !musicPlayback) enabled = false;
      var mediaCode = error && Number(error.code);
      var status = blocked ? "blocked" :
        error && error.name === "NotSupportedError" || mediaCode === 4 ? "unsupported" :
        mediaCode === 2 ? "network-error" : mediaCode === 3 ? "decode-error" : "error";
      if (options.onAudioStatus) options.onAudioStatus(status);
      if(!musicPlayback) queued=[];
      if (!control) return;
      control.style.display = 'block';
      control.textContent = error && error.name !== 'NotAllowedError' ? 'Son indisponible · Réessayer' : 'Activer le son';
      if(controlTimeout)root.clearTimeout(controlTimeout);
      controlTimeout=blocked?null:root.setTimeout(function(){control.style.display='none';controlTimeout=null;},7000);
    }
    function play(file, remaining, continuing) {
      if (!root.Audio || !origin) { report({name:"AudioUnavailable"}); return; }
      if (!debugOwner) return;
      // Validation sounds have their own audio element. Do not tear down the
      // thinking soundtrack whenever an answer is checked.
      if(!continuing) stopAnswer();
      if(file==='buzzer.wav' && buzzerBuffer && buzzerContext && buzzerContext.state==='running') {
        try {
          buzzerSource=buzzerContext.createBufferSource();buzzerSource.buffer=buzzerBuffer;
          buzzerSource.connect(buzzerContext.destination);buzzerSource.start(0);
          enabled=true;if(control)control.style.display='none';return;
        } catch(_) {buzzerSource=null;}
      }
      var url = origin + '/tv/sounds/' + file + (audioVersion?'?v='+encodeURIComponent(audioVersion):'');
      if (!audio) audio = newAudio(url); else audio.src = url;
      audio.volume = /^game-end/.test(file) ? 0.38 : 0.70;
      audio.preload = 'auto';
      var thisAttempt = ++attempt;
      audio.onerror = function () { if (thisAttempt === attempt) report({name:"MediaError",code:audio.error&&audio.error.code}); };
      audio.onended = function () {
        if (thisAttempt !== attempt) return;
        var next=(remaining||[]).concat(queued);queued=[];
        if(next.length) play(next[0],next.slice(1),true);
      };
      try {
        var playback = audio.play();
        if (playback && playback.then) playback.then(function () {
          if (thisAttempt !== attempt) return;
          enabled = true;
          if (options.onAudioStatus) options.onAudioStatus("playing");
          if(controlTimeout){root.clearTimeout(controlTimeout);controlTimeout=null;}
          if (control) control.style.display = 'none';
          syncMusic(desiredMusic);
        }).catch(function (error) { if (thisAttempt === attempt) report(error); });
        else { enabled = true; if (options.onAudioStatus) options.onAudioStatus('playing'); if(controlTimeout){root.clearTimeout(controlTimeout);controlTimeout=null;} if (control) control.style.display = 'none'; syncMusic(desiredMusic); }
      } catch (error) { report(error); }
    }
    if (control) {
      control.onclick = function () {
        resumeBuzzer();debugOwner=true;
        if(channel) channel.postMessage({type:'claim',owner:ownerId});
        // Start both the confirmation cue and the current soundtrack directly
        // in the click gesture; deferring music until the cue's promise resolves
        // loses the browser's autoplay allowance on some Cast receivers.
        play(options.localAudio ? 'enabled.wav' : 'enabled.mp3');
        enabled=true;
        activeMusicKey=null;
        syncMusic(desiredMusic);
      };
      if (options.localAudio) { control.textContent = 'Activer le son'; control.style.display = 'block'; }
    }
    return {
      test: function () { debugOwner=true; resumeBuzzer(); primeMusicPlayers(); play("enabled.mp3"); },
      setVersion: function(version) { audioVersion=typeof version==='string'?version:null;warmBuzzer(); },
      setOrigin: function (joinUrl) {
        try {
          // Hosted on HTTPS (GitHub Pages), the page's own origin has no game audio:
          // the sound files live on the host phone, whose address arrives in joinUrl.
          var hosted = root.location && root.location.protocol === 'https:';
          var nextOrigin = hosted ? (joinUrl ? new URL(joinUrl).origin : origin)
            : root.location ? root.location.origin : (joinUrl ? new URL(joinUrl).origin : null);
          origin = nextOrigin;
          if (!options.localAudio && musicAssetOrigin !== origin) {
            musicAssetOrigin = origin;
            warmedAnitra = root.Audio ? newAudio(origin + anitraMusicUrl) : null;
            if (warmedAnitra) {
              warmedAnitra.preload = 'auto';
              warmedAnitra.load();
            }
          }
        } catch (_) {}
      },
      play: play, setMusic: syncMusic, playSequence: function (files) {
        if(!files.length || !debugOwner) return;
        if(audio && audio.paused===false && enabled) queued=queued.concat(files);
        else play(files[0],files.slice(1));
      }, stop: stop,
      // Debug controls let the browser grant playback permission to this same element.
      enabled: function () { return enabled; }
    };
  }

  function makeRenderer(doc, options) {
    var lastSoundRoom = null, lastSoundId = null;
    var lastBuzzerId = null, soundPlayer = makeSoundPlayer(doc,options);
    var lastPhase = null;
    var allowedMediaOrigin = null;
    var verdictKey = null, verdicts = {}, lastFloor = null, baseScores = {};
    var lastScene = "";
    var hourglass, topSand, bottomSand, sandStream, timerLabel;
    var lastTimerFlip = -1;
    var floorQuestion, floorName, floorHollow, floorFill, floorReply, floorKey = null, floorCounted = false;
    var displayedQuestionId = null, displayedImageRevealStep = -1, displayedProgressiveImage = false, questionOptions = [], answerSlot, answerText, promptNode, questionLayout, questionDetails;
    var fitKey = '', layoutObserver;
    var scoreKey = '';
    var chronologyLines = [], chronologyPrompt = '', chronologyRevealed = false;
    var progressiveClueList=null, pendingMusicKey=null, pendingMusicState=null, pendingMusicTimer=null, revealedMusicKey=null;
    function node(tag, text, className) {
      var element = doc.createElement(tag);
      if (text != null) element.textContent = String(text);
      if (className) element.className = className;
      return element;
    }
    function clear(element) { while (element.firstChild) element.removeChild(element.firstChild); }
    function text(id, value) { doc.getElementById(id).textContent = value; }
    function choices(parent, items) {
      // Letter the cards unless the content already carries its own letters.
      var lettered = items.length <= 6 && !items.some(function (item) { return /^\s*[A-F]\s*(?:[).:\u2014\u2013-]|$)/i.test(String(item)); });
      var list = node("ul", null, "options" + (lettered ? " lettered" : "") + (items.length > 8 ? " many" : ""));
      items.forEach(function (item) {
        var option = node('li'); option.appendChild(node('span', item, 'choice-text')); list.appendChild(option);
      });
      parent.appendChild(list);
      return list;
    }
    function questionText(value) { return String(value || '').replace(/[ \t\r\n]+([?!;:])/g, '\u00a0$1'); }
    function setAnswer(value) {
      if (!answerText) return;
      answerText.textContent = questionText(value);
      answerSlot.style.backgroundColor = answerText.textContent ? '' : 'transparent';
      answerSlot.style.padding = answerText.textContent ? '' : '0';
    }
    function setPrompt(element, prompt) {
      element.sourcePrompt = prompt;
      var parts = (prompt || '').split(/\n+(?=\d+\.\s)/);
      if (parts.length < 2) { element.textContent = questionText(prompt); return; }
      clear(element); element.textContent = '';
      element.appendChild(node('span', questionText(parts[0]), 'clue-title'));
      parts.slice(1).forEach(function (clue) {
        element.appendChild(node('span', questionText(clue.replace(/^\d+\.\s*/, '')), 'clue-text'));
      });
    }
    function updateProgressiveClues(details,prompt,count) {
      var parts=(prompt||'').split(/\n+(?=\d+\.\s)/);
      if(!promptNode)return;
      promptNode.sourcePrompt=prompt;
      promptNode.textContent=questionText(parts.shift()||'');
      if(!progressiveClueList){
        details.appendChild(node('p',count+" indices au total",'clue-count'));
        progressiveClueList=node('div',null,'clue-list');details.appendChild(progressiveClueList);
      } else {
        var countNode=details.querySelector('.clue-count');
        if(countNode)countNode.textContent=count+" indices au total";
      }
      clear(progressiveClueList);
      // Every clue owns a row from the start, so a new clue never shifts earlier ones.
      var rows=Math.max(count,parts.length),height=Math.min(100,Math.floor(380/Math.max(1,rows)));
      for(var i=0;i<rows;i++){
        var row=i<parts.length?node('span',questionText(parts[i].replace(/^\d+\.\s*/,'')),'clue-text'):node('span',null,'clue-slot');
        row.style.height=height+'px';progressiveClueList.appendChild(row);
      }
    }
    // Space kept free under the question for an answer that appears later.
    function answerReserve() {
      if (questionOptions.length || chronologyLines.length) return 0;
      return String(questionDetails.className).indexOf('progressive-clues') >= 0 ? 156 : 240;
    }
    function shrinkToFit(element, fits) {
      element.style.fontSize = '';
      if (fits()) return;
      var low = 4, high = parseFloat(root.getComputedStyle(element).fontSize);
      for (var i = 0; i < 10; i++) {
        var size = (low + high) / 2; element.style.fontSize = size + 'px';
        if (fits()) low = size; else high = size;
      }
      element.style.fontSize = Math.floor(low * 10) / 10 + 'px';
    }
    // Layout measurements (client/offset/scroll sizes) ignore the stage scale.
    function fitLayout() {
      if (!questionLayout || !questionDetails || !root.getComputedStyle || !questionLayout.clientWidth) return;
      var key = JSON.stringify([promptNode.sourcePrompt, questionLayout.clientWidth, questionLayout.clientHeight]);
      if (key !== fitKey) {
        fitKey = key;
        var reserve = answerReserve(), available = questionLayout.clientHeight;
        var elements = Array.prototype.slice.call(questionDetails.querySelectorAll('h1, .options li, .chronology-line'));
        elements.forEach(function (element) { element.style.fontSize = ''; });
        questionDetails.style.marginBottom = '';
        var sizes = elements.map(function (element) { return parseFloat(root.getComputedStyle(element).fontSize); });
        var apply = function (scale) { elements.forEach(function (element, i) { element.style.fontSize = sizes[i] * scale + 'px'; }); };
        var fits = function () {
          return questionDetails.offsetHeight <= available - reserve && questionDetails.scrollWidth <= questionDetails.clientWidth + 1 &&
            elements.every(function (element) { return element.className.indexOf('chronology-line') < 0 || element.scrollHeight <= element.clientHeight + 1; });
        };
        if (!fits()) {
          var low = 0, high = 1;
          for (var i = 0; i < 10; i++) { var scale = (low + high) / 2; apply(scale); if (fits()) low = scale; else high = scale; }
          apply(low);
        }
        // Short questions are centred. Long ones start higher, so the answer still fits below.
        var excess = 2 * reserve + questionDetails.offsetHeight - available;
        if (excess > 0) questionDetails.style.marginBottom = excess + 'px';
      }
      Array.prototype.forEach.call(questionDetails.querySelectorAll('.clue-list .clue-text'), function (row) {
        shrinkToFit(row, function () { return row.scrollHeight <= row.clientHeight + 1; });
      });
      if (answerText.textContent) shrinkToFit(answerText, function () {
        return answerText.offsetHeight <= answerSlot.clientHeight + 1 && answerText.scrollWidth <= answerText.clientWidth + 1;
      });
    }
    function fitStage() {
      var stage = doc.getElementById('stage');
      // TV browsers can widen innerWidth to fit the unscaled 1920 px stage; the root element
      // keeps the size of the screen.
      var page = doc.documentElement;
      var width = page && page.clientWidth || root.innerWidth, height = page && page.clientHeight || root.innerHeight;
      if (!stage || !stage.style || !width || !height) return;
      var scale = Math.min(width / 1920, height / 1080);
      stage.style.transform = 'translate(' + (width - 1920 * scale) / 2 + 'px,' + (height - 1080 * scale) / 2 + 'px) scale(' + scale + ')';
    }
    fitStage();
    if (root.addEventListener) root.addEventListener('resize', fitStage);
    if (root.addEventListener) root.addEventListener('resize', function () { fitKey = ''; fitLayout(); });
    function revealChronology(answer) {
      if (chronologyRevealed) return true;
      if (!chronologyLines.length) return false;
      var labels = (answer || '').replace(/^[A-D]\s*[)—.:-]\s*/, '').split('→').map(function (v) { return v.trim(); });
      if (labels.length !== chronologyLines.length) return false;
      function words(v) { return v.normalize('NFD').replace(/[\u0300-\u036f]/g, '').toLowerCase().match(/[a-z0-9]+/g) || []; }
      // Package options can abbreviate the events. Compare every one-to-one assignment.
      var best = null, bestScore = -1, tied = false;
      function assign(order, remaining, score) {
        if (!remaining.length) {
          if (score > bestScore) { best = order; bestScore = score; tied = false; }
          else if (score === bestScore) tied = true;
          return;
        }
        var tokens = words(labels[order.length]);
        remaining.forEach(function (index) {
          var eventTokens = words(chronologyLines[index].textContent);
          var overlap = tokens.filter(function (token) { return eventTokens.indexOf(token) >= 0; }).length;
          if (!overlap) return;
          assign(order.concat(index), remaining.filter(function (v) { return v !== index; }), score + overlap / Math.max(tokens.length, 1));
        });
      }
      assign([], chronologyLines.map(function (_, i) { return i; }), 0);
      if (!best || tied) return false; // Never invent an ambiguous event ordering.
      chronologyRevealed = true;
      best.forEach(function (original, rank) {
        var line = chronologyLines[original];
        line.style.transform = 'translateY(' + ((rank - original) * 100) + '%)';
        line.className = 'chronology-line ranked';
        line.textContent = (rank + 1) + '. ' + line.textContent;
      });
      return true;
    }
    function shapeVisual(wrapper, image) {
      if (!image.naturalWidth || !image.naturalHeight) return;
      var ratio = image.naturalWidth / image.naturalHeight, width = Math.min(1100, 866 * ratio);
      wrapper.style.width = width + 'px'; wrapper.style.height = width / ratio + 'px';
    }
    function addTarget(wrapper, t) {
      if (!t) return;
      var circle = t.type && t.type.indexOf("CenterRadius") >= 0;
      var left = circle ? t.xRatio - t.maxDistanceRatio : t.minXRatio;
      var top = circle ? t.yRatio - t.maxDistanceRatio : t.minYRatio;
      var width = circle ? t.maxDistanceRatio * 2 : t.maxXRatio - t.minXRatio;
      var height = circle ? t.maxDistanceRatio * 2 : t.maxYRatio - t.minYRatio;
      if (![left, top, width, height].every(Number.isFinite)) return;
      var target = node("div", null, "target" + (circle ? " circle" : ""));
      target.style.left = left * 100 + "%";
      target.style.top = top * 100 + "%";
      target.style.width = width * 100 + "%";
      target.style.height = height * 100 + "%";
      wrapper.appendChild(target);
    }
    // The question's picture is kept at the reveal, so the solution is marked on it in place.
    function revealOnPicture(question) {
      var wrapper = questionLayout && questionLayout.querySelector && questionLayout.querySelector(".visual");
      if (!wrapper) return;
      if (!wrapper.querySelector(".target")) addTarget(wrapper, question.mapTarget);
      Array.prototype.forEach.call(wrapper.querySelectorAll(".map-choice"), function (marker) {
        if (marker.textContent === question.answer) marker.className = "map-choice correct";
      });
    }
    function visual(parent, question, reveal, state) {
      var url = safeImageUrl(question.imageUrl,root.location,allowedMediaOrigin);
      if (!url) {
        if (!Array.isArray(question.mapOptions) || !question.mapOptions.length) return;
        var offlineMap = node("div", null, "visual map-fallback");
        offlineMap.appendChild(node("div", null, "map-land"));
        question.mapOptions.forEach(function (option) {
          if (!Number.isFinite(option.xRatio) || !Number.isFinite(option.yRatio)) return;
          var marker = node("span", option.label, "map-choice" + (reveal && question.answer === option.label ? " correct" : ""));
          marker.style.left = option.xRatio * 100 + "%";
          marker.style.top = option.yRatio * 100 + "%";
          offlineMap.appendChild(marker);
        });
        parent.appendChild(offlineMap);
        return;
      }
      var wrapper = node("div", null, "visual");
      var image = node("img");
      var progressiveImage = ["PIXELATE", "BLUR", "SHUFFLE", "UNCOVER"].indexOf(question.imageRevealMode) >= 0 || state.inRoundMusicMode === "IMAGE_GUESS_WHO";
      if (!reveal && progressiveImage) image.hidden = true;
      image.src = url;
      image.alt = "Question illustration";
      image.onerror = function () { wrapper.textContent = "Image indisponible"; };
      image.onload = function () { shapeVisual(wrapper, image); applyImageReveal(wrapper, image, question, reveal, state); };
      wrapper.appendChild(image);
      if (reveal) addTarget(wrapper, question.mapTarget);
      parent.appendChild(wrapper);
      if (image.complete && image.naturalWidth) { shapeVisual(wrapper, image); applyImageReveal(wrapper, image, question, reveal, state); }
    }
    // A team has the floor: its name on top, and one slot below that holds
    // "À vous !" and then, in the same place, the team's answer and verdict.
    function renderFloor(state, onFloor, reviewing, counting) {
      var overlay = doc.getElementById("answer-overlay");
      if (!floorName) {
        floorQuestion = node("div", null, "floor-question"); overlay.appendChild(floorQuestion);
        var holder = node("div", null, "floor-name"); floorName = node("div", null, "drain");
        floorHollow = node("span", null, "drain-hollow"); floorFill = node("span", null, "drain-fill");
        floorName.appendChild(floorHollow); floorName.appendChild(floorFill); holder.appendChild(floorName); overlay.appendChild(holder);
        floorReply = node("div", null, "floor-reply"); overlay.appendChild(floorReply);
      }
      overlay.style.display = onFloor ? "flex" : "none";
      overlay.className = reviewing && state.submittedAnswerResult != null ? (state.submittedAnswerResult ? "review-correct" : "review-incorrect") : "";
      if (!onFloor) {
        floorKey = null; floorCounted = false;
        floorQuestion.textContent = ""; floorHollow.textContent = ""; floorFill.textContent = ""; clear(floorReply);
        return;
      }
      var name = state.answeringTeam || "";
      var key = state.roomId + '/' + (state.question && state.question.id || state.round) + '/' + name + (state.specialKind === 'DELEGATION' ? '/' + state.answerTimeSeconds : '');
      var fresh = key !== floorKey;
      // A buzzer round hides its question while a team answers, so nobody keeps pounding the buzzer.
      var hideQuestion = !reviewing && state.question && state.question.answerMode === "BUZZER";
      floorQuestion.textContent = state.question && !hideQuestion ? questionText(String(state.question.prompt || '').split('\n')[0]) : "";
      if (fresh) {
        floorKey = key; floorCounted = false;
        floorHollow.textContent = name; floorFill.textContent = name;
        floorFill.style.transition = "none"; setDrain(0);
        floorName.style.fontSize = "";
        if (floorName.offsetWidth && root.getComputedStyle) {
          var size = parseFloat(root.getComputedStyle(floorName).fontSize);
          while (floorName.scrollWidth > 1700 && size > 60) { size -= 6; floorName.style.fontSize = size + "px"; }
        }
        void floorFill.offsetWidth;
        floorFill.style.transition = "";
      }
      // The name drains over the answer time and keeps its level once the answer shows.
      if (!reviewing) {
        var total = Math.max(1, state.answerTimeSeconds || 10);
        if (counting) {
          floorCounted = true;
          var left = state.answerSecondsRemaining;
          // Aim one second ahead: the one-second CSS transition then tracks the clock.
          if (!state.timerPaused && left < total) left = Math.max(0, left - 1);
          setDrain(Math.max(0, Math.min(1, 1 - left / total)));
        } else if (floorCounted) setDrain(1);
      }
      var replyKind = reviewing ? "said" : "yours", reply = floorReply.firstChild;
      var replyText = reviewing ? state.submittedAnswer : state.floorNote || "À vous !";
      if (fresh || !reply || reply.className !== replyKind + (!reviewing && state.floorNote ? " note" : "") || reply.textContent !== replyText) {
        clear(floorReply); reply = node("div", replyText, replyKind + (!reviewing && state.floorNote ? " note" : "")); floorReply.appendChild(reply);
        if (!reviewing && state.floorNote && reply.clientWidth && root.getComputedStyle) {
          shrinkToFit(reply, function () { return reply.scrollWidth <= floorReply.clientWidth + 1; });
        }
        if (reviewing && reply.clientHeight && root.getComputedStyle) {
          shrinkToFit(reply, function () { return reply.scrollHeight <= reply.clientHeight + 1 && reply.scrollWidth <= reply.clientWidth + 1; });
        }
      }
    }
    function setDrain(level) {
      // The glyphs occupy roughly 16%-96% of the line box.
      floorFill.style.clipPath = "inset(" + (level <= 0 ? 0 : level >= 1 ? 100 : 16 + level * 80) + "% 0 0 0)";
    }
    // Teams keep their place along the bottom; only values and colours change.
    // Category intro: subject, title, then one line of facts in a single style.
    function introduceCategory(state, info, scene) {
      var parts = info.titleParts;
      if (parts.length > 1) scene.appendChild(node("p", parts[0], "intro-subject"));
      var title = node("h1", parts.slice(parts.length > 1 ? 1 : 0).join(" \u00b7 "), "intro-title");
      scene.appendChild(title);
      var count = state.categoryQuestionCount || 0;
      var format = state.pictureReveal ? "L\u2019image se d\u00e9voile peu \u00e0 peu"
        : info.types.length === 1 && info.types[0] === "Qui suis-je ?" ? "Des indices un \u00e0 un" : info.types.join(" \u00b7 ");
      var answering = state.pictureReveal || state.categoryAnswerMode === "BUZZER" ? "Au buzzer"
        : state.categoryAnswerMode === "WRITTEN" ? "R\u00e9ponses \u00e9crites" : "Sur votre t\u00e9l\u00e9phone";
      var facts = node("div", null, "intro-facts");
      [count + (count === 1 ? " question" : " questions"), format, answering].forEach(function (fact) {
        if (fact) facts.appendChild(node("span", fact));
      });
      scene.appendChild(facts);
      if (state.special) {
        scene.appendChild(node("p", state.specialKind === "DELEGATION"
          ? "La première équipe qui buzze peut confier la réponse à une autre équipe. Bonne réponse : plein tarif pour elle, moitié pour sa déléguée ; mauvaise réponse : l\u2019inverse. Les points perdus gonflent la cagnotte et les enjeux."
          : "La première bonne réponse prend 20 points aux autres équipes de la ronde, plus la cagnotte. Une mauvaise réponse coûte 10 points, versés à la cagnotte.", "intro-rules"));
        var taking = state.specialParticipants || [], asking = state.specialVolunteers || [];
        scene.appendChild(node("p", taking.length ? "Participent\u00a0: " + taking.join(", ")
          : asking.length ? "Volontaires\u00a0: " + asking.join(", ") : state.specialNoOptIn ? "Toutes les équipes jouent" : "Touchez « Je participe » sur votre téléphone", "intro-volunteers"));
      }
      if (root.getComputedStyle && title.clientWidth) {
        shrinkToFit(title, function () { return title.offsetHeight <= 440 && title.scrollWidth <= title.clientWidth + 1; });
        shrinkToFit(facts, function () { return facts.scrollWidth <= facts.clientWidth + 1; });
      }
    }
    // Final standings: heading, result and rows keep their places whatever the outcome.
    function showStandings(state, ranked, scene) {
      scene.appendChild(node("p", "Classement final", "final-title"));
      var best = Math.max.apply(null, state.teams.map(function (team) { return team.score; }));
      var winners = best > 0 ? state.teams.filter(function (team) { return team.score === best; }) : [];
      var headline = node("p", null, "winner-line" + (winners.length ? "" : " no-winner"));
      var words = node("span", !winners.length ? "Aucun point cette fois" : winners.length === 1 ? "Victoire\u00a0: " + winners[0].name
        : winners.length === 2 ? "\u00c9galit\u00e9 en t\u00eate\u00a0!" : "\u00c9galit\u00e9 \u00e0 " + winners.length + "\u00a0!");
      headline.appendChild(words); scene.appendChild(headline);
      var two = ranked.length > 5, rows = two ? Math.ceil(ranked.length / 2) : ranked.length;
      var board = node("div", null, "final-podium" + (two ? " two" : ""));
      board.style.gridAutoRows = Math.min(two ? 90 : 96, Math.floor((710 - 14 * (rows - 1)) / Math.max(1, rows))) + "px";
      if (two) { board.style.gridTemplateRows = "repeat(" + rows + "," + board.style.gridAutoRows + ")"; board.style.gridAutoFlow = "column"; }
      ranked.forEach(function (team) {
        var rank = 1 + ranked.filter(function (other) { return other.score > team.score; }).length;
        var line = node("p", null, "podium-line" + (winners.length && rank === 1 ? " win" : ""));
        var colorIndex = Number.isFinite(team.colorIndex) ? team.colorIndex : state.teams.indexOf(team);
        line.style.backgroundColor = teamColour(colorIndex);
        line.appendChild(node("span", winners.length ? rank : "\u2013", "podium-rank"));
        line.appendChild(node("span", team.name, "podium-name"));
        line.appendChild(node("span", team.score, "podium-score"));
        board.appendChild(line);
      });
      scene.appendChild(board);
      if (root.getComputedStyle && headline.clientWidth) shrinkToFit(headline, function () { return words.offsetWidth <= 1760; });
    }
    function teamColour(colorIndex) { return "hsl(" + (colorIndex * 137.508 + 205) % 360 + ",38%,24%)"; }
    var potNode = null, potValue = null, potPending = null;
    var SVG = "http://www.w3.org/2000/svg";
    function svg(tag, attributes, parent) {
      var element = doc.createElementNS(SVG, tag);
      Object.keys(attributes).forEach(function (name) { element.setAttribute(name, attributes[name]); });
      if (parent) parent.appendChild(element);
      return element;
    }
    // A cauldron by the timer: full of coins when this question can pay the pot, empty otherwise, with the amount stamped on it.
    function renderPot(state, onFloor) {
      var stage = doc.getElementById("stage");
      if (!potNode && stage) {
        potNode = node("div", null, "");
        potNode.id = "pot";
        var art = svg("svg", { viewBox: "0 0 150 120", "class": "cauldron" }, potNode);
        svg("path", { d: "M8 42 C-4 42 -4 70 14 72", fill: "none", stroke: "#6b6b78", "stroke-width": 6, "stroke-linecap": "round" }, art);
        svg("path", { d: "M142 42 C154 42 154 70 136 72", fill: "none", stroke: "#6b6b78", "stroke-width": 6, "stroke-linecap": "round" }, art);
        svg("path", { d: "M22 106 L16 118 M128 106 L134 118", stroke: "#4a4a55", "stroke-width": 7, "stroke-linecap": "round" }, art);
        svg("path", { d: "M14 40 Q6 108 75 110 Q144 108 136 40 Z", fill: "#2b2b36", stroke: "#6b6b78", "stroke-width": 3 }, art);
        svg("ellipse", { cx: 75, cy: 40, rx: 61, ry: 13, fill: "#101016", stroke: "#8a8a99", "stroke-width": 4 }, art);
        var coins = svg("g", { "class": "coins" }, art);
        svg("ellipse", { cx: 75, cy: 38, rx: 52, ry: 10, fill: "#e8b923" }, coins);
        [[40, 33], [58, 28], [78, 26], [97, 29], [112, 34], [66, 35], [88, 36]].forEach(function (c) {
          svg("ellipse", { cx: c[0], cy: c[1], rx: 11, ry: 8, fill: "#ffd23f", stroke: "#b8860b", "stroke-width": 2 }, coins);
        });
        potValue = svg("text", { x: 75, y: 92, "text-anchor": "middle", "class": "stamp" }, art);
        potPending = node("span", "", "pot-pending");
        potNode.appendChild(potPending);
        stage.appendChild(potNode);
      }
      if (!potNode) return;
      var shown = ['LOBBY', 'GAME_ENDED', 'SUBJECT_VOTING', 'CATEGORY_INTRO'].indexOf(state.phase) < 0 && !onFloor;
      var amount = state.pot || 0, pending = state.potPending || 0;
      potNode.style.visibility = shown ? "visible" : "hidden";
      potNode.className = amount > 0 ? "full" : "empty";
      potValue.textContent = String(amount);
      // Points lost on this question cannot be won on it: they wait outside the cauldron until the next question.
      potPending.textContent = pending > 0 ? "+" + pending + " à venir" : "";
    }
    function renderScores(state, onFloor) {
      var scores = doc.getElementById("scores");
      var count = state.teams.length;
      scores.className = (count > 8 ? "n8 many" : count > 6 ? "n8" : count > 4 ? "n6" : "") + (onFloor ? " focus" : "");
      var nextScoreKey = JSON.stringify([state.teams, state.answeringTeam, state.phase, verdictKey, verdicts, state.pot || 0, state.hostless || false]);
      if (nextScoreKey === scoreKey) return;
      scoreKey = nextScoreKey;
      clear(scores); scores.style.display = "";
      var resultPhase = ['QUESTION_ACTIVE','ANSWER_REVIEW','REVEAL_ANSWER','ROUND_SUMMARY'].indexOf(state.phase) >= 0;
      state.teams.forEach(function (team, index) {
        if (resultPhase && baseScores[team.name] == null) baseScores[team.name] = team.score;
        var total = resultPhase ? team.score - baseScores[team.name] : 0;
        // The stake's outcome and the pot share are shown on their own; what is left is the question's reward.
        var gain = resultPhase ? total - (team.wagerApplied || 0) - (team.potShare || 0) : 0;
        var result = team.answerResult;
        if (result == null && state.phase !== 'QUESTION_ACTIVE' && team.correct === true) result = true;
        if (result == null && verdicts[team.name] != null) result = verdicts[team.name];
        if (result == null && total !== 0) result = total > 0;
        if (!resultPhase) result = null;
        var floor = state.answeringTeam === team.name;
        var card = node("div", null, "team" + (floor ? " answering-team" : "") + (result === true ? " correct-team" : result === false ? " incorrect-team" : ""));
        var colorIndex = Number.isFinite(team.colorIndex) ? team.colorIndex : index;
        if (result == null && !floor) card.style.backgroundColor = teamColour(colorIndex);
        var rank = 1 + state.teams.filter(function (other) { return other.score > team.score; }).length;
        card.appendChild(node("span", team.name, "team-name"));
        var box = node("span", null, "scorebox"); box.appendChild(node("b", team.score, "score"));
        if (gain !== 0) box.appendChild(node("i", gain > 0 ? "+" + gain : "−" + -gain, "gain" + (gain < 0 ? " negative" : "")));
        if (resultPhase && team.potShare > 0) box.appendChild(node("i", "+" + team.potShare + " cagnotte", "gain pot-gain"));
        card.appendChild(box);
        card.appendChild(node("span", rank, "rank" + (rank === 1 && team.score > 0 ? " lead" : "")));
        if (team.quit) card.appendChild(node("small", "A quitté"));
        else if (team.connected === false) card.appendChild(node("small", "Hors ligne"));
        // Above the tile, nearest first: the stake and its outcome, the vote cast, then the typed answers.
        var above = node("div", null, "above"), aboveCount = 0;
        if (resultPhase && team.wager > 0) {
          var won = team.wagerDelta;
          aboveCount++;
          above.appendChild(node("span", won == null ? "Mise " + team.wager : (won > 0 ? "+" : "−") + Math.abs(won) + " mise",
            "wager-badge" + (won == null ? "" : won > 0 ? " win" : " loss")));
        }
        // At most two rows, so the revealed answer keeps its room: the stake, then the vote or the latest answer.
        if (team.vote != null) {
          aboveCount++;
          above.appendChild(node("span", team.vote ? "Approuvé" : "Refusé", "vote-banner " + (team.vote ? "yes" : "no")));
        } else {
          (team.attempts || []).slice(-1).forEach(function (attempt) {
            aboveCount++;
            above.appendChild(node("span", (attempt.correct ? "✓ " : "✗ ") + attempt.text, "attempt " + (attempt.correct ? "yes" : "no")));
          });
          if (!(team.attempts || []).length && team.typed) { aboveCount++; above.appendChild(node("span", "« " + team.typed + " »", "attempt")); }
        }
        if (aboveCount) card.appendChild(above);
        if (state.hostless && team.ready && !team.quit) card.className += " ready";
        if (team.quit) card.style.opacity = ".45";
        scores.appendChild(card);
      });
    }
    function render(state) {
      // A new room ends the previous room's audio session. Stop it before
      // synchronizing the incoming state, or that cleanup would immediately
      // stop the new room's soundtrack on the same render pass.
      if (lastSoundRoom !== state.roomId) soundPlayer.stop();
      soundPlayer.setOrigin(state.joinUrl);
      var imageQuestion = state.question && (['PIXELATE','BLUR','SHUFFLE','UNCOVER'].indexOf(state.question.imageRevealMode) >= 0 || state.inRoundMusicMode === 'IMAGE_GUESS_WHO');
      var mainPanel = doc.querySelector ? doc.querySelector('main') : null;
      if (mainPanel) mainPanel.classList.toggle('image-question', !!imageQuestion);
      try { allowedMediaOrigin = state.joinUrl ? new URL(state.joinUrl).origin : null; } catch (_) { allowedMediaOrigin = null; }
      soundPlayer.setVersion(state.audioBankVersion);
      var musicMode=state.inRoundMusicMode||null;
      if(state.answerSecondsRemaining!=null)musicMode=null;
      var musicKey=musicMode==='GUESS_WHO' || musicMode==='IMAGE_GUESS_WHO' || musicMode
        ? state.roomId+'/'+(state.question&&state.question.id||state.round)+'/thinking' : null;
      // Text-clue "Qui suis-je ?" restarts its soundtrack at every clue: the intro and bed last about
      // 14 s, so a key per question left clues 2+ silent. The deferral key above stays per question.
      var soundtrackKey=musicKey&&musicMode==='GUESS_WHO'?musicKey+'/clue-'+(Number(state.flip)||0):musicKey;
      soundPlayer.setMusic(musicMode?{mode:musicMode,key:soundtrackKey,paused:!!state.timerPaused,duration:state.secondsPerFlip||32,speedUp:!!state.speedUpMusicForClueTransition}:null);
      if(musicKey && pendingMusicKey===musicKey && pendingMusicTimer){pendingMusicState=state;return;}
      if(musicKey && musicKey!==revealedMusicKey){
        pendingMusicKey=musicKey;pendingMusicState=state;
        if(pendingMusicTimer)root.clearTimeout(pendingMusicTimer);
        pendingMusicTimer=root.setTimeout(function(){var latest=pendingMusicState,key=pendingMusicKey;pendingMusicTimer=null;pendingMusicState=null;pendingMusicKey=null;revealedMusicKey=key;if(latest)render(latest);},420);
        return;
      }
      if(!musicKey){if(pendingMusicTimer)root.clearTimeout(pendingMusicTimer);pendingMusicTimer=null;pendingMusicKey=null;pendingMusicState=null;revealedMusicKey=null;}
      var questionKey = state.roomId + '/' + (state.question && state.question.id || state.round);
      var inQuestion = ['QUESTION_ACTIVE','ANSWER_REVIEW','REVEAL_ANSWER','ROUND_SUMMARY'].indexOf(state.phase) >= 0;
      if (verdictKey !== questionKey || !inQuestion) {
        verdictKey = inQuestion ? questionKey : null; verdicts = {}; lastFloor = null; baseScores = {};
        if (inQuestion) state.teams.forEach(function (team) { baseScores[team.name] = team.score; });
      }
      var sameSoundRoom = lastSoundRoom === state.roomId;
      if (!sameSoundRoom) { lastSoundRoom = state.roomId; lastSoundId = state.answerSoundId || 0; lastBuzzerId = state.buzzerSoundId || 0; }
      if (sameSoundRoom && lastPhase && lastPhase !== 'GAME_ENDED' && state.phase === 'GAME_ENDED') {
        var ending = /^game-end-(zarathustra|te-deum|fireworks|aida|pomp|kiev|william-tell)\.mp3$/.test(state.gameEndSoundClip || '') ? state.gameEndSoundClip : 'game-end.wav';
        soundPlayer.play(ending);
      }
      lastPhase = state.phase;
      // Buzzer audio is local to the player who presses; televisions stay silent.
      lastBuzzerId = Math.max(lastBuzzerId || 0,state.buzzerSoundId || 0);
      if ((state.answerSoundId || 0) > lastSoundId && ["good","bad"].indexOf(state.answerSound) >= 0) {
        var judged = state.answeringTeam || lastFloor;
        if (judged && inQuestion) verdicts[judged] = state.answerSound === 'good';
        try {
          var classicalClip=state.answerSound==='good'?'aria-correct.mp3':'variation15-incorrect.mp3';
          if(state.answerSoundClip===classicalClip || state.answerSoundClip===classicalClip.replace(/\.mp3$/,'.wav')) soundPlayer.playSequence([classicalClip]);
          else if(state.answerSoundPlaybackEnabled!==false) {
            var file = /^(good|bad)-\d{2,4}\.(wav|mp3)$/.test(state.answerSoundClip || '') && state.answerSoundClip.indexOf(state.answerSound + '-') === 0 ? state.answerSoundClip : state.answerSound + '.wav';
            soundPlayer.playSequence(state.answerSoundClip === null ? [state.answerSound + '-ping.wav'] : [state.answerSound + '-ping.wav',file]);
          }
        } catch (_) {}
      }
      lastSoundId = state.answerSoundId || 0;
      if (state.answeringTeam) lastFloor = state.answeringTeam;
      var categoryInfo = categoryPresentation(state);
      text("category", state.phase === "SUBJECT_VOTING" ? "Choix des catégories" : state.category ? categoryInfo.titleParts.join(" · ") : "Salon");
      text("round", state.phase === "LOBBY" ? "" : state.phase === "SUBJECT_VOTING" ?
        state.subjectVote && state.subjectVote.hostTieBreak ? "Décision de l’hôte" : "Vote " + (state.subjectVote && state.subjectVote.round || 1) :
        "Question " + state.round + " sur " + state.totalRounds);
      var timer = doc.getElementById("timer");
      if (!hourglass) {
        clear(timer);
        hourglass = node("div", null, "hourglass");
        var glass = node("div", null, "hourglass-vessel");
        topSand = node("div", null, "sand-upper");
        bottomSand = node("div", null, "sand-lower");
        sandStream = node("div", null, "sand-stream");
        glass.appendChild(topSand); glass.appendChild(bottomSand); glass.appendChild(sandStream);
        hourglass.appendChild(glass); timer.appendChild(hourglass);
        timerLabel = node("span", null, "timer-label"); timer.appendChild(timerLabel);
      }
      var active = state.phase === "QUESTION_ACTIVE";
      var answering = active && Number.isFinite(state.answerSecondsRemaining);
      var duration = state.secondsPerFlip || 5;
      var seconds = state.secondsRemaining;
      // The glass stays on screen, empty, outside a running question, so nothing beside it moves.
      var running = active && !state.questionReading;
      var fraction = running ? Math.max(0, Math.min(1, (Number(seconds) || 0) / Math.max(1, duration))) : 0;
      hourglass.style.display = "";
      topSand.style.height = (fraction * 42) + "%";
      bottomSand.style.height = ((running ? 1 - fraction : 0) * 42) + "%";
      sandStream.style.display = fraction > 0 && !state.timerPaused && !answering ? "" : "none";
      var timerFlip = state.flip;
      if (timerFlip !== lastTimerFlip) { hourglass.className = "hourglass " + (Number(state.flip) % 2 ? "turn-odd" : "turn-even"); lastTimerFlip = timerFlip; }
      var waitingForReady = state.hostless && ['REVEAL_ANSWER','WAGER_RESULTS','ROUND_SUMMARY'].indexOf(state.phase) >= 0;
      timerLabel.textContent = waitingForReady ? 'Prêts : ' + state.readyCount + '/' + state.connectedCount : !active ? "" : state.questionReading ? state.playersReadyReading ?
        'Prêts : '+state.readyCount+'/'+state.connectedCount : "Lecture · réponses fermées" : String(state.points);
      timerLabel.className = "timer-label" + (waitingForReady || active && state.questionReading ? " note" : "");
      var reviewing = state.phase === 'ANSWER_REVIEW' && typeof state.submittedAnswer === 'string';
      var onFloor = reviewing || active && !!state.answeringTeam;
      renderFloor(state, onFloor, reviewing, answering);
      var gateWait = ['REVEAL_ANSWER','WAGER_RESULTS','ROUND_SUMMARY'].indexOf(state.phase) >= 0;
      var hostlessNote = !state.hostless ? null : state.pausedBy ? '⏸ Partie en pause · ' + state.pausedBy : state.contestText ? state.contestText :
        state.phase === 'ANSWER_REVIEW' ? 'Correction des réponses…' : null;
      text("answering", hostlessNote ? hostlessNote : state.specialNote ? state.specialNote : state.phase === 'ANSWER_REVIEW' && !reviewing ?
        (state.answeringTeam ? state.answeringTeam + ' · Validation' : 'L’hôte valide les réponses écrites…') : "");
      doc.getElementById("answering").className = hostlessNote ? "hostless-note" : "";
      doc.getElementById("scene").style.visibility = onFloor ? "hidden" : "";
      timer.style.visibility = onFloor ? "hidden" : "";
      renderScores(state, onFloor);
      renderPot(state, onFloor);
      var stage = doc.getElementById("stage");
      var showsPicture = inQuestion && !onFloor && state.question &&
        (safeImageUrl(state.question.imageUrl, root.location, allowedMediaOrigin) || state.question.mapOptions && state.question.mapOptions.length);
      stage.className = state.phase === "LOBBY" ? "lobby" : state.phase === "GAME_ENDED" ? "final" :
        state.phase === "CATEGORY_INTRO" ? "intro bare" : state.phase === "WAGER_OPEN" ? "intro" : showsPicture ? "picture" : "";
      var ranked = state.teams.slice().sort(function (a, b) { return b.score - a.score; });
      // Timer ticks must not reload images or reset the scene's scroll position.
      var isQuestion = ["QUESTION_ACTIVE", "ANSWER_REVIEW", "REVEAL_ANSWER", "ROUND_SUMMARY"].indexOf(state.phase) >= 0;
      var qid = state.question && (state.question.id || state.question.imageUrl || "legacy-question");
      var reveal = ["REVEAL_ANSWER","ROUND_SUMMARY"].indexOf(state.phase)>=0;
      if (reveal && displayedQuestionId === qid && answerSlot) {
        if (displayedProgressiveImage || state.question.imageRevealMode) {
          var originalImage = questionLayout && questionLayout.querySelector(".visual img");
          var imageMask = questionLayout && questionLayout.querySelector("canvas.progressive-image");
          stopImageReveal(imageMask);
          if (imageMask) imageMask.remove();
          if (originalImage) originalImage.hidden = false;
          displayedImageRevealStep = Math.max(0, Number(state.question.imageRevealSteps) - 1);
        }
        revealOnPicture(state.question);
        var correct = state.question.answer;
        if (revealChronology(correct)) { fitLayout(); return; }
        if (questionOptions.length && (Number.isInteger(state.question.correctOptionIndex) || questionOptions.some(function (option) { return option.textContent === correct; }))) {
          questionOptions.forEach(function (option, index) {
            var good = Number.isInteger(state.question.correctOptionIndex) ? index === state.question.correctOptionIndex : option.textContent === correct;
            option.className = good ? "correct-choice" : "wrong-choice";
          });
        } else setAnswer(correct);
        fitLayout();
        return;
      }
      if (displayedQuestionId === qid && questionLayout && (state.question.imageRevealMode || displayedProgressiveImage)) {
        var revealImage = questionLayout.querySelector(".visual img");
        if (revealImage) {
          var revealState = state.phase === "QUESTION_ACTIVE" ? state : Object.assign({}, state, { timerPaused: true });
          applyImageReveal(revealImage.parentNode, revealImage, state.question, false, revealState);
          displayedImageRevealStep = state.question.imageRevealStep;
        }
      }
      if (active && displayedQuestionId === qid && promptNode) {
        if (!chronologyLines.length && promptNode.sourcePrompt !== state.question.prompt) {
          if(progressiveClueList)updateProgressiveClues(questionDetails,state.question.prompt,state.clueCount||0);
          else setPrompt(promptNode, state.question.prompt);
        }
        fitLayout();
        return;
      }
      var sceneKey = isQuestion ? JSON.stringify([state.roomId, qid, state.question.prompt, state.question.imageUrl]) :
        JSON.stringify([state.roomId, state.phase, state.category, state.categoryQuestionTypes, state.categoryAnswerMode, state.categoryQuestionCount, state.categories, state.subjectVote, state.picker, state.wagerResults, state.joinUrl, state.joinQrUrl, state.pictureReveal, state.special, state.specialKind, state.specialVolunteers, state.specialParticipants, state.phase === "LOBBY" ? state.teams.length : state.phase === "GAME_ENDED" ? state.teams.map(function (team) { return [team.name, team.score]; }) : null]);
      if (sceneKey === lastScene) return;
      lastScene = sceneKey;
      var scene = doc.getElementById("scene");
      if (scene.querySelectorAll) Array.prototype.forEach.call(scene.querySelectorAll("canvas.progressive-image"), stopImageReveal);
      clear(scene);
      scene.className = state.phase === "WAGER_RESULTS" ? "wager-results-scene" : state.phase === "CATEGORY_INTRO" ? "category-intro-scene" : state.phase === "WAGER_OPEN" ? "wager-open-scene" : state.phase === "GAME_ENDED" ? "final-scene" : isQuestion ? "question-scene" : "";
      var categoryHash = Array.from(state.category || '').reduce(function (hash, character) { return (hash * 31 + character.charCodeAt(0)) | 0; }, 0);
      var categoryHue = ((categoryHash % 360) + 360) % 360;
      // The round keeps the colour of its first page until the next category.
      scene.style.background = (isQuestion || ['CATEGORY_INTRO','WAGER_OPEN','ROUND_SUMMARY'].indexOf(state.phase) >= 0) && state.category ? state.special ? state.specialKind === 'DELEGATION' ? 'linear-gradient(135deg,#8a6410,#2e2205)' : 'linear-gradient(135deg,#7a0c14,#2a0307)' : 'linear-gradient(135deg,hsl(' + categoryHue + ',52%,25%),hsl(' + ((categoryHue + 35) % 360) + ',45%,13%))' : '';
      if (layoutObserver) layoutObserver.disconnect();
      displayedQuestionId = null; displayedImageRevealStep = -1; displayedProgressiveImage = false; questionOptions = []; answerSlot = null; answerText = null;
      questionLayout = null; questionDetails = null; fitKey = '';
      progressiveClueList=null;
      chronologyLines = []; chronologyRevealed = false;
      function categoryHeading() {
        var heading = node('h1', null, 'category-heading');
        categoryInfo.titleParts.forEach(function (part) { heading.appendChild(node('span', part, 'category-title-line')); });
        scene.appendChild(heading);
      }
      switch (state.phase) {
        case "SUBJECT_VOTING":
          var vote = state.subjectVote;
          if (vote) {
            scene.appendChild(node("h1", vote.hostTieBreak ? "L’hôte départage les sujets" : vote.round === 1 ? "Vote des catégories" : "Second vote · égalités"));
            if (vote.selected.length) scene.appendChild(node("p", "Déjà retenus : " + vote.selected.join(" · ")));
            scene.appendChild(node("p", vote.slots + (vote.slots === 1 ? " place" : " places") + " · " + vote.ballots +
              (vote.ballots === 1 ? " équipe a voté" : " équipes ont voté")));
            var voteGrid = node("div", null, "subject-vote-grid");
            vote.candidates.slice().sort(function (a,b) { return vote.totals[b] - vote.totals[a]; }).forEach(function (subject) {
              voteGrid.appendChild(node("div", subject + " · " + vote.totals[subject] + (vote.totals[subject] === 1 ? " vote" : " votes"), "subject-vote-card"));
            });
            scene.appendChild(voteGrid);
            scene.appendChild(node("p", vote.hostTieBreak ? "Égalité persistante : choix de l’hôte" : "Votez sur votre téléphone"));
          }
          break;
        case "WAGER_OPEN":
          categoryHeading();
          scene.appendChild(node("p", "Choisissez votre mise sur votre téléphone\nPremière question uniquement", "wager-instructions"));
          break;
        case "WAGER_RESULTS":
          scene.appendChild(node("h1", "Résultats des mises"));
          var wagerGrid = node("div", null, "wager-grid" + ((state.wagerResults || []).length > 5 ? " two" : ""));
          (state.wagerResults || []).slice().sort(function (a, b) { return b.delta - a.delta; }).forEach(function (result) {
            wagerGrid.appendChild(node("p", result.teamName + " · Mise : " + result.amount + " · " +
              (result.amount === 0 ? "Aucune mise" : result.correct ? "Gagnée" : "Perdue") + " · " +
              (result.delta > 0 ? "+" : "") + result.delta + " pts", result.delta > 0 ? "wager-gain" : result.delta < 0 ? "wager-loss" : "wager-zero"));
          });
          scene.appendChild(wagerGrid);
          break;
        case "LOBBY":
          scene.appendChild(node("h1", state.subjectVote && state.subjectVote.completed ? "Sujets retenus" : "Rejoignez la partie !"));
          if (state.subjectVote && state.subjectVote.completed) scene.appendChild(node("p", state.subjectVote.selected.join(" · ")));
          var qrUrl = safeImageUrl(state.joinQrUrl, root.location, allowedMediaOrigin);
          if (qrUrl) {
            var qr = node("img", null, "join-qr"); qr.src = qrUrl; qr.alt = "Code QR pour rejoindre la partie";
            scene.appendChild(qr);
          }
          scene.appendChild(node("p", "Même Wi-Fi que l’hôte · Scannez et jouez"));
          if (state.joinUrl) scene.appendChild(node("p", state.joinUrl, "join-url"));
          if (state.hostless) {
            scene.appendChild(node("p", "Équipes : " + state.teams.length + " / " + state.teamSlots + " · Prêtes : " +
              state.teams.filter(function (team) { return team.ready; }).length + "/" + state.teams.length));
          } else scene.appendChild(node("p", state.teams.length + (state.teams.length === 1 ? " équipe prête" : " équipes prêtes")));
          break;
        case "CATEGORY_SELECT":
          scene.appendChild(node("h1", (state.picker || "Le joueur en tête") + " choisit une catégorie"));
          choices(scene, state.categories);
          break;
        case "CATEGORY_INTRO":
          introduceCategory(state, categoryInfo, scene);
          break;
        case "QUESTION_ACTIVE":
        case "ANSWER_REVIEW":
        case "REVEAL_ANSWER":
        case "ROUND_SUMMARY":
          var question = state.question;
          if (question) {
            displayedQuestionId = qid;
            displayedImageRevealStep = question.imageRevealStep == null ? -1 : question.imageRevealStep;
            displayedProgressiveImage = !!question.imageRevealMode || state.inRoundMusicMode === "IMAGE_GUESS_WHO";
            var hasVisual = safeImageUrl(question.imageUrl,root.location,allowedMediaOrigin) || question.mapOptions && question.mapOptions.length;
            var imageBuzzer = hasVisual && (question.imageRevealMode || ['BUZZER','WRITTEN'].indexOf(question.answerMode)>=0 || ['BUZZER','WRITTEN'].indexOf(state.categoryAnswerMode)>=0);
            var layout = node("div", null, hasVisual ? imageBuzzer ? "question-layout image-buzzer" : "question-layout with-visual" : "question-layout");
            var progressiveClues = /\n\n1\.\s/.test(question.prompt || "");
            var details = node("div", null, progressiveClues ? "question-details progressive-clues" : "question-details");
            var events = (question.prompt || '').split('\n').filter(function (line) { return /^\s*•/.test(line); });
            var chronology = events.length >= 2 && !question.options.length;
            promptNode = node("h1");
            if(progressiveClues && state.clueCount>0) {
              details.appendChild(promptNode);updateProgressiveClues(details,question.prompt,state.clueCount);
            } else { setPrompt(promptNode, chronology ? question.prompt.split('\n')[0] : question.prompt); details.appendChild(promptNode); }
            if (chronology) {
              details.className += ' chronology-details';
              var eventList = node('div', null, 'chronology-events');
              eventList.style.gridAutoRows = Math.min(120, Math.floor(500 / events.length)) + 'px';
              events.forEach(function (event) {
                var line = node('div', event.replace(/^\s*•\s*/, ''), 'chronology-line');
                chronologyLines.push(line); eventList.appendChild(line);
              });
              details.appendChild(eventList);
            }
            if (hasVisual) {
              var imagePanel = node("div", null, "image-panel"); visual(imagePanel, question, reveal, state); layout.appendChild(imagePanel);
            }
            if (question.options.length) {
              var list = choices(details, question.options);
              questionOptions = Array.prototype.slice.call(list.children);
              if (reveal && (Number.isInteger(question.correctOptionIndex) || question.options.indexOf(question.answer) >= 0)) questionOptions.forEach(function (option, index) {
                option.className = (Number.isInteger(question.correctOptionIndex) ? index === question.correctOptionIndex : option.textContent === question.answer) ? "correct-choice" : "wrong-choice";
              });
            }
            if (question.options.length || chronology) details.className += " overlaid-answer";
            answerSlot = node("p", null, "answer answer-slot");
            answerText = node("span", null, "answer-text"); answerSlot.appendChild(answerText);
            setAnswer(reveal && (!questionOptions.length || !Number.isInteger(question.correctOptionIndex) && question.options.indexOf(question.answer) < 0) ? question.answer : '');
            details.appendChild(answerSlot);
            layout.appendChild(details); scene.appendChild(layout);
            if (reveal && chronologyLines.length && revealChronology(question.answer)) setAnswer('');
            questionLayout = layout; questionDetails = details; fitLayout();
            if (root.ResizeObserver) { layoutObserver = new root.ResizeObserver(fitLayout); layoutObserver.observe(layout); }
          }
          break;
        case "GAME_ENDED":
          showStandings(state, ranked, scene);
          break;
      }
    }
    render.testAudio = function () { soundPlayer.test(); };
    render.buzzerCue=function(cue) {
      if(!cue || cue.type!=='buzzer' || cue.version!==1 || cue.roomId!==lastSoundRoom || lastPhase!=='QUESTION_ACTIVE' ||
          !Number.isSafeInteger(cue.buzzerSoundId) || cue.buzzerSoundId<=lastBuzzerId) return false;
      lastBuzzerId=cue.buzzerSoundId;return true;
    };
    return render;
  }

  function connectReceiver(context, framework, doc) {
    var render = makeRenderer(doc, {onAudioStatus:function (status) {
      context.getSenders().forEach(function(sender) {
        context.sendCustomMessage(namespace, sender.senderId, {type:'audio-status', version:1, status:status});
      });
    }});
    function ready(senderId) { context.sendCustomMessage(namespace, senderId, { type: "ready", version: 1 }); }
    context.addCustomMessageListener(namespace, function (event) {
      var command = event.data;
      if (typeof command === 'string') { try { command = JSON.parse(command); } catch (_) {} }
      if (command && command.type === 'audio-test' && command.version === 1) { render.testAudio(); return; }
      var state = parseState(event.data);
      if (!state) return;
      render(state);
      doc.getElementById("connection").textContent = "Connecté à l’hôte";
      doc.getElementById("connection").className = "";
    });
    context.addEventListener(framework.system.EventType.READY, function () {
      context.getSenders().forEach(function (sender) { ready(sender.senderId); });
    });
    context.addEventListener(framework.system.EventType.SENDER_CONNECTED, function (event) { ready(event.senderId); });
    context.addEventListener(framework.system.EventType.SENDER_DISCONNECTED, function () {
      if (context.getSenders().length) return;
      doc.getElementById("connection").textContent = "Hôte déconnecté. Reconnectez depuis le téléphone.";
      doc.getElementById("connection").className = "alert";
    });
    var options = { disableIdleTimeout: true, skipPlayersLoad: true, customNamespaces: {} };
    options.customNamespaces[namespace] = framework.system.MessageType.JSON;
    context.start(options);
  }

  function start() {
    var doc = root.document;
    if (new URLSearchParams(root.location.search).has("preview")) {
      var render = makeRenderer(doc);
      var preview = doc.getElementById("preview");
      preview.hidden = false;
      preview.textContent = "Preview phase: ";
      var select = doc.createElement("select");
      phases.forEach(function (phase) {
        var option = doc.createElement("option"); option.textContent = phase; option.value = phase; select.appendChild(option);
      });
      preview.appendChild(select);
      select.onchange = function () {
        render({ type: "state", version: 1, roomId: "1234", phase: select.value, category: "Science",
          categories: ["Science", "History", "Movies"], picker: "Quiz Wizards", round: 2, totalRounds: 5,
          question: { prompt: "Which planet is known as the Red Planet?", options: ["Venus", "Mars", "Jupiter", "Saturn"], answer: "Mars" },
          teams: [{ name: "Quiz Wizards", score: 180, locked: true, connected: true }, { name: "Brainstorm", score: 160, connected: true }],
          flip: 1, secondsRemaining: 8, points: 90 });
      };
      select.onchange();
      doc.getElementById("connection").textContent = "Browser preview · sample game";
      return;
    }
    var script = doc.createElement("script");
    script.src = "https://www.gstatic.com/cast/sdk/libs/caf_receiver/v3/cast_receiver_framework.js";
    script.onload = function () {
      try { connectReceiver(root.cast.framework.CastReceiverContext.getInstance(), root.cast.framework, doc); }
      catch (_) { doc.getElementById("connection").textContent = "Launch this page through Google Cast. For a browser preview, add ?preview=1 to the URL."; }
    };
    script.onerror = function () { doc.getElementById("connection").textContent = "Could not load Google Cast. Check the TV's internet connection and reconnect."; };
    doc.head.appendChild(script);
  }

  var api = { parseState: parseState, safeImageUrl: safeImageUrl, makeSoundPlayer: makeSoundPlayer, makeRenderer: makeRenderer, connectReceiver: connectReceiver, start: start };
  if (typeof module !== "undefined" && module.exports) module.exports = api;
  else root.TriviaReceiver = api;
})(typeof window !== "undefined" ? window : globalThis);
