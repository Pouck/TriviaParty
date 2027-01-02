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
      context.clearRect(0, 0, canvas.width, canvas.height);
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
        smallContext.clearRect(0, 0, small.width, small.height);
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
    self.error = null; self.onended = null; self.onerror = null; self.loop = false;
    function position() {
      if (self.paused) return offset;
      var length = buffer ? buffer.duration : 0;
      var played = offset + (context.currentTime - startedAt) * rate;
      return !length ? played : self.loop ? played % length : Math.min(played, length);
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
      source.playbackRate.value = rate; source.loop = !!self.loop;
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
    var warmedAnitra=null, musicAssetOrigin=null, mazeBed=null;
    var mazeMusicUrl='/tv/music/maze-theme.mp3';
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
    function pauseMusic(){if(musicTimer){root.clearTimeout(musicTimer);musicTimer=null;}musicPaused=true;[musicCue,musicBed,mazeBed].forEach(function(player){if(player)player.pause();});}
    function stopMusic(fadeMs){
      var token=++musicToken;if(musicTimer){root.clearTimeout(musicTimer);musicTimer=null;}activeMusicKey=null;musicPaused=false;
      [musicCue,musicBed,mazeBed].forEach(function(player){if(!player)return;if(fadeMs)fadeMusic(player,0,fadeMs,token,function(){player.pause();player.currentTime=0;player.playbackRate=1;});else{player.pause();player.currentTime=0;player.volume=0;player.playbackRate=1;}});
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
      if(request.mode==='MAZE'){
        mazeBed=mazeBed||newAudio(base+mazeMusicUrl);mazeBed.preload='auto';mazeBed.loop=true;mazeBed.pause();mazeBed.currentTime=0;mazeBed.volume=0;
        mazeBed.onerror=function(){if(token===musicToken)report({name:'MediaError',code:mazeBed.error&&mazeBed.error.code},true);};
        playMusicMedia(mazeBed,token);fadeMusic(mazeBed,.38,1500,token);
        [oldCue,oldBed].forEach(function(player){if(player)fadeMusic(player,0,650,token,function(){player.pause();player.currentTime=0;player.playbackRate=1;});});
        return;
      }
      if(mazeBed){mazeBed.pause();mazeBed.currentTime=0;}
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
      if(musicPaused&&request.mode==='MAZE'){musicPaused=false;if(mazeBed){playMusicMedia(mazeBed,musicToken);fadeMusic(mazeBed,.38,600,musicToken);}return;}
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
    // What a music extract was (singer, title), under the choices, in a place of its own so that nothing moves.
    function syncMusicNote(text) {
      var stage = doc.getElementById("stage"), el = doc.getElementById("music-note");
      if (!el) { if (!text || !stage) return; el = node("div", null, ""); el.id = "music-note"; stage.appendChild(el); }
      el.textContent = text || ""; el.className = text ? "on" : "";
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
    function revealChronology(answer, years) {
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
          var eventTokens = words(chronologyLines[index].eventText);
          var overlap = tokens.filter(function (token) { return eventTokens.indexOf(token) >= 0; }).length;
          if (!overlap) return;
          assign(order.concat(index), remaining.filter(function (v) { return v !== index; }), score + overlap / Math.max(tokens.length, 1));
        });
      }
      assign([], chronologyLines.map(function (_, i) { return i; }), 0);
      if (!best || tied) return false; // Never invent an ambiguous event ordering.
      chronologyRevealed = true;
      // The rows stay where they are: each one takes its rank, its year when known, and turns green.
      best.forEach(function (original, rank) {
        var line = chronologyLines[original], year = years && years[original];
        line.className = 'chronology-line ranked';
        line.children[0].textContent = String(rank + 1);
        line.children[2].textContent = Number.isFinite(year) ? String(year) : '';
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
    // ---------- Intermissions: one frame for every game ----------
    // The category and the clock stay in their corners, one status line sits between them, the game uses the whole area
    // above the score strip (1680 x 665) and the reveal happens in place: nothing moves or resizes, only colours, opacity and
    // values change. What each team has done in the game shows in a row above its tile of the score strip (see bandsFor).
    function teamColourOf(state, index) { var t = state.teams[index]; return teamColour(t && Number.isFinite(t.colorIndex) ? t.colorIndex : index); }
    function forgetQuestion() {
      if (layoutObserver) layoutObserver.disconnect();
      displayedQuestionId = null; displayedImageRevealStep = -1; displayedProgressiveImage = false; questionOptions = []; answerSlot = null; answerText = null;
      questionLayout = null; questionDetails = null; fitKey = ""; progressiveClueList = null; chronologyLines = []; chronologyRevealed = false; promptNode = null;
    }
    function forgetScenes() { connectionsKey = crosswordKey = boggleKey = memoryKey = mazeKey = countryKey = rulesKey = null; }
    function interFrame(scene, cls, background) {
      forgetQuestion(); forgetScenes(); clear(scene);
      scene.className = "question-scene inter-scene " + cls;
      scene.style.background = background;
      var status = node("div", null, "i-status"), area = node("div", null, "i-area");
      scene.appendChild(status); scene.appendChild(area);
      return { status: status, area: area };
    }
    function measurable(element) { return !!(root.getComputedStyle && element && element.clientWidth); }
    // Text that must stay inside its box: from the given size down, two pixels at a time.
    function fitInside(element, box, size, least) {
      element.style.fontSize = size + "px";
      if (!measurable(box)) return;
      while (size > (least || 14) && (box.scrollHeight > box.clientHeight + 1 || box.scrollWidth > box.clientWidth + 1)) { size -= 2; element.style.fontSize = size + "px"; }
    }
    function setText(element, value) { value = value == null ? "" : String(value); if (element.textContent !== value) element.textContent = value; }
    // A one-line text in a card: it shrinks rather than being cut.
    function setLine(element, value) {
      value = value == null ? "" : String(value);
      if (element.textContent === value) return;
      element.textContent = value; element.style.fontSize = "";
      if (value && measurable(element)) shrinkToFit(element, function () { return element.scrollWidth <= element.clientWidth + 1; });
    }
    // The status line: words, a team in its colour ({team}), a quieter note ({small}) or a coloured word ({cls, text}).
    function setStatus(element, state, parts) {
      var key = JSON.stringify(parts.map(function (p) { return p && p.team != null ? [p.team, state.teams[p.team] && state.teams[p.team].name, teamColourOf(state, p.team)] : p; }));
      if (element.statusKey === key) return;
      element.statusKey = key; clear(element); element.textContent = "";
      parts.forEach(function (p) {
        if (p == null || p === "") return;
        if (typeof p === "string") element.appendChild(node("span", p));
        else if (p.team != null) { var chip = node("span", state.teams[p.team] ? state.teams[p.team].name : "", "chip"); chip.style.backgroundColor = teamColourOf(state, p.team); element.appendChild(chip); }
        else if (p.small != null) element.appendChild(node("small", p.small));
        else element.appendChild(node("span", p.text, p.cls || ""));
      });
      element.style.fontSize = "";
      if (measurable(element)) shrinkToFit(element, function () { return element.scrollWidth <= element.clientWidth + 1; });
    }
    function plural(n, one, many) { return n + " " + (n > 1 ? many : one); }
    function intermissionOf(state) { return state.connections || state.crossword || state.countryGuess || state.boggle || state.memory || state.maze || null; }
    var LEVEL_NAMES = ["", "Jaune", "Vert", "Bleu", "Violet"];
    // The row above each tile: the team's state in the game in progress. Null when the screen has none.
    function bandsFor(state) {
      var teams = state.teams, count = teams.length;
      if (state.phase === "CATEGORY_INTRO" && (state.intermissionRules || []).length && state.hostless)
        return teams.map(function (t) { return { parts: t.ready ? [["ok", "✓ prêt"]] : [["dim", "pas encore"]] }; });
      if (state.phase === "WAGER_OPEN" && teams.some(function (t) { return t.wagered != null; }))
        return teams.map(function (t) { return t.wagered == null ? null : { parts: t.wagered ? [["ok", "✓ misé"]] : [["dim", "en attente…"]] }; });
      if (["QUESTION_ACTIVE", "ANSWER_REVIEW", "REVEAL_ANSWER", "ROUND_SUMMARY"].indexOf(state.phase) < 0) return null;
      if (state.maze) {
        return teams.map(function (t, i) {
          var m = state.maze.teams[i];
          if (!m) return null;
          var total = m.points ? (m.points > 0 ? "+" : "−") + Math.abs(m.points) : "";
          var what = m.rank ? (m.rank === 1 ? "1er" : m.rank + "e") : state.maze.over ? "pas sortie" : m.state ? "porte " + m.door : plural(m.doors, "porte", "portes");
          return { parts: [["pawn", m.color], [m.rank ? "ok" : "dim", what]].concat(total ? [[m.points > 0 ? "ok" : "bad", total]] : []) };
        });
      }
      if (state.memory) {
        var m = state.memory, over = state.phase !== "QUESTION_ACTIVE" || m.over;
        return teams.map(function (_, i) {
          var pairs = m.teams[i] ? m.teams[i].pairs : 0, mine = !over && m.turn === i, words = plural(pairs, "paire", "paires");
          return { you: mine, parts: [["", mine ? (count > 8 ? "À vous" : "À vous · " + words) : words]] };
        });
      }
      if (state.boggle) {
        var b = state.boggle, ended = state.phase !== "QUESTION_ACTIVE";
        return teams.map(function (_, i) { var d = b.teams[i] || { words: 0 }; return { parts: [["", plural(d.words, "mot", "mots") + (ended && d.longest && count <= 8 ? " · " + d.longest : "")]] }; });
      }
      if (state.connections) {
        var c = state.connections;
        return teams.map(function (_, i) {
          var p = c.teams[i] || { found: [], mistakes: 0, state: "PLAYING" }, parts = [];
          for (var level = 1; level <= 4; level++) parts.push(["pip" + (p.found.indexOf(level) >= 0 ? " l" + level : ""), ""]);
          var allowed = c.mistakesAllowed || 4, made = Math.min(allowed, p.mistakes || 0);
          if (p.state === "SOLVED") parts.push(["", p.rank ? p.rank + (p.rank === 1 ? "er" : "e") : "✓"]);
          else if (p.state === "FAILED") parts.push(["x", "✗".repeat(allowed)]);
          else { if (made) parts.push(["x", "✗".repeat(made)]); if (allowed - made) parts.push(["dim", "✗".repeat(allowed - made)]); }
          return { parts: parts };
        });
      }
      if (state.crossword) {
        var w = state.crossword;
        return teams.map(function (_, i) { return { parts: [["", plural(w.entries.filter(function (e) { return e.team === i; }).length, "mot", "mots")]] }; });
      }
      if (state.countryGuess) {
        var g = state.countryGuess, done = state.phase !== "QUESTION_ACTIVE" || g.winner != null || g.turn == null;
        return teams.map(function (_, i) {
          var mine = !done && g.turn === i, pts = signedPoints(g.net && g.net[i] || 0) + " pts";
          return { you: mine, parts: [["", mine ? (count > 8 ? "À vous" : "À vous · " + pts) : pts]] };
        });
      }
      return null;
    }
    // The clock in the corner for a game with a time limit: the seconds left and the full length.
    function intermissionClock(state) {
      var active = state.phase === "QUESTION_ACTIVE";
      if (state.phase === "WAGER_OPEN" && state.hostless && Number.isFinite(state.phaseSecondsRemaining) && state.phaseSecondsTotal > 0)
        return { key: "wager", seconds: state.phaseSecondsRemaining, total: state.phaseSecondsTotal };
      if (!active) return null;
      if (state.maze) return !state.maze.over && state.maze.secondsLeft > 0 ? { key: "mz", seconds: state.maze.secondsLeft, total: 300 } : null;
      var m = state.memory;
      if (m) return !m.over && m.secondsLeft > 0 && m.cells.filter(function (c) { return c.state === 1; }).length < 2 ? { key: "mm/" + m.turn + "/" + m.left, seconds: m.secondsLeft, total: m.totalSeconds || 20 } : null;
      if (state.boggle) return state.boggle.secondsLeft > 0 ? { key: "bg", seconds: state.boggle.secondsLeft, total: state.boggle.totalSeconds || 120 } : null;
      if (state.crossword) return !state.crossword.solution && state.crossword.secondsLeft > 0 ? { key: "cw", seconds: state.crossword.secondsLeft, total: 0 } : null;
      var g = state.countryGuess;
      if (g) return g.turn != null && g.winner == null && g.turnSeconds > 0 ? { key: "cg/" + g.turn + "/" + g.entries.length, seconds: g.turnSeconds, total: g.turnTotal || 30 } : null;
      var c = state.connections;
      if (c) return !c.solution && c.secondsLeft != null ? { key: "cx", seconds: c.secondsLeft, total: 60 } : null;
      return null;
    }
    // The corner clock counts down on its own between two updates of the game.
    var clockDeadline = null, clockTotal = 1, clockKey = null, clockTimer = null, clockPaused = false;
    function paintClock() {
      if (clockDeadline == null || !timerLabel) return;
      var now = Date.now(), left = Math.max(0, Math.ceil((clockDeadline - now) / 1000 - 0.05));
      setText(timerLabel, String(left));
      var fraction = Math.max(0, Math.min(1, left / Math.max(1, clockTotal)));
      topSand.style.height = (fraction * 42) + "%"; bottomSand.style.height = ((1 - fraction) * 42) + "%";
      sandStream.style.display = fraction > 0 && !clockPaused ? "" : "none";
    }
    function syncClock(clock, paused) {
      if (!clock) {
        clockDeadline = null; clockKey = null;
        if (clockTimer) { root.clearInterval(clockTimer); clockTimer = null; }
        return;
      }
      var target = Date.now() + clock.seconds * 1000;
      clockPaused = !!paused;
      // A new turn restarts the clock; otherwise it only catches up when it has drifted.
      if (clockKey !== clock.key || clockDeadline == null || paused || Math.abs(target - clockDeadline) > 1500) clockDeadline = target;
      if (clockKey !== clock.key) clockTotal = clock.total || clock.seconds;
      clockTotal = Math.max(clockTotal, clock.total || 0, clock.seconds);
      clockKey = clock.key;
      paintClock();
      if (!clockTimer && root.document && root.setInterval && !paused) clockTimer = root.setInterval(paintClock, 250);
      if (paused && clockTimer) { root.clearInterval(clockTimer); clockTimer = null; }
    }

    // ---------- Grille Connexions ----------
    // The sixteen words in large tiles (the room can think together, each team plays on its phone), then four keys that say how
    // many teams found each colour without naming its theme. At the reveal the tiles take their group's colour in place and the
    // keys name the themes.
    var connectionsKey = null, connectionsParts = null;
    function renderConnectionsScene(state, qid) {
      var scene = doc.getElementById("scene"), data = state.connections, key = state.roomId + "/" + qid, count = state.teams.length;
      var words = data.words && data.words.length ? data.words : [];
      if (connectionsKey !== key || !connectionsParts || connectionsParts.wordCount !== words.length) {
        var frame = interFrame(scene, "cx-scene", "linear-gradient(135deg,#1c3558,#0b1624)");
        var grid = node("div", null, "cx-tiles"), tiles = [];
        for (var i = 0; i < 16; i++) { var tile = node("div", null, "cx-tile"), word = node("span", ""); tile.appendChild(word); grid.appendChild(tile); tiles.push({ tile: tile, word: word, text: null }); }
        var legend = node("div", null, "cx-legend"), keys = [];
        for (var level = 1; level <= 4; level++) {
          var box = node("div", null, "cx-key l" + level), title = node("b", ""), small = node("small", "");
          box.appendChild(title); box.appendChild(small); legend.appendChild(box); keys.push({ box: box, title: title, small: small });
        }
        frame.area.appendChild(grid); frame.area.appendChild(legend);
        connectionsKey = key; connectionsParts = { status: frame.status, tiles: tiles, keys: keys, wordCount: words.length };
        lastScene = "connections";
      }
      var parts = connectionsParts, solution = data.solution || null, levelOf = {};
      (solution || []).forEach(function (group) { group.items.forEach(function (item) { levelOf[item] = group.level; }); });
      parts.tiles.forEach(function (t, i) {
        var text = words[i] || "", level = solution ? levelOf[text] : null;
        t.tile.className = "cx-tile" + (level ? " l" + level : "");
        if (t.text !== text) { t.text = text; setText(t.word, text); fitInside(t.word, t.tile, 46, 20); }
      });
      var finished = data.teams.filter(function (team) { return team.state !== "PLAYING"; }).length;
      parts.keys.forEach(function (k, index) {
        var level = index + 1, foundBy = data.teams.filter(function (team) { return team.found.indexOf(level) >= 0; }).length;
        var group = solution && solution.filter(function (g) { return g.level === level; })[0];
        k.box.className = "cx-key l" + level + (group ? " on" : "");
        setText(k.title, group ? group.theme : LEVEL_NAMES[level]);
        setText(k.small, group ? foundBy + "/" + count + (count > 1 ? " équipes" : " équipe") : foundBy ? "trouvé par " + plural(foundBy, "équipe", "équipes") : "pas encore trouvé");
      });
      setStatus(parts.status, state, solution ? ["La solution"] : ["Regroupez par quatre", { small: finished + "/" + count + " ont fini" }]);
    }

    // A life card: where and when the person was born and, if not alive, died. Years only; the card is only for people who have died.
    function lifeCardNode(card) {
      var wrap = node("div", null, "life-card"); wrap.appendChild(node("div", "Qui suis-je ?", "life-title"));
      function panel(label, year, place, kind) {
        var p = node("div", null, "life-panel " + kind); p.appendChild(node("div", label, "life-label")); p.appendChild(node("div", String(year), "life-year"));
        p.appendChild(node("div", place || "", "life-place")); return p;
      }
      wrap.appendChild(panel("Naissance", card.birthYear, card.birthPlace, "birth"));
      wrap.appendChild(panel("Décès", card.deathYear, card.deathPlace, "death"));
      return wrap;
    }

    // ---------- Mots croisés ----------
    // The numbered grid on the left, the clues on the right. A word found fills its cells and its clue row in the colour of the
    // team that found it, and is written at the end of the row in a place kept for it from the start; the reveal fills the rest.
    var crosswordKey = null, crosswordParts = null;
    function renderCrosswordScene(state, qid) {
      var scene = doc.getElementById("scene"), data = state.crossword, key = state.roomId + "/" + qid;
      var rows = data.layout.length, cols = data.layout[0].length;
      if (crosswordKey !== key || !crosswordParts) {
        var frame = interFrame(scene, "cw-scene", "linear-gradient(135deg,#1c3558,#0b1624)");
        var cell = Math.floor(Math.min((665 - 3 * (rows + 1)) / rows, (920 - 3 * (cols + 1)) / cols, 72));
        var gridWidth = cols * cell + 3 * (cols + 1);
        var grid = node("div", null, "cw-board");
        grid.style.gridTemplateColumns = "repeat(" + cols + "," + cell + "px)"; grid.style.gridAutoRows = cell + "px"; grid.style.fontSize = Math.round(cell * 0.6) + "px";
        var numbers = {};
        data.entries.forEach(function (entry) { var at = entry.row * cols + entry.col; if (numbers[at] == null) numbers[at] = entry.number; });
        var cells = [];
        for (var r = 0; r < rows; r++) for (var c = 0; c < cols; c++) {
          var white = data.layout[r].charAt(c) !== ".", div = node("div", null, "cw-cell" + (white ? "" : " k")), letter = node("span", "");
          if (white && numbers[r * cols + c] != null) { var sup = node("sup", numbers[r * cols + c]); sup.style.fontSize = Math.max(11, Math.round(cell * 0.27)) + "px"; div.appendChild(sup); }
          div.appendChild(letter); grid.appendChild(div); cells.push({ div: div, letter: letter, white: white });
        }
        var count = data.entries.length, two = count > 8, perColumn = two ? Math.ceil(count / 2) : count;
        var rowHeight = Math.min(83, Math.floor((665 - 12 * (perColumn - 1)) / Math.max(1, perColumn)));
        var list = node("div", null, "cw-list" + (two ? " two" : ""));
        list.style.left = (gridWidth + 40) + "px";
        list.style.gridTemplateRows = "repeat(" + perColumn + "," + rowHeight + "px)";
        var listFont = Math.round(Math.min(two ? 30 : 36, rowHeight * 0.43));
        list.style.fontSize = listFont + "px";
        var clues = data.entries.map(function (entry) {
          var row = node("div", null, "cw-row"), num = node("b", entry.number + (entry.across ? "→" : "↓")), text = node("span", entry.clue + " (" + entry.length + ")"), word = node("em", "");
          // The word's place is kept from the start, sized for its length in the row's letters (a long word shrinks into it).
          word.style.width = Math.round((entry.length * 0.9 + 0.2) * listFont * 1.1) + "px";
          row.appendChild(num); row.appendChild(text); row.appendChild(word); list.appendChild(row);
          return { row: row, word: word, text: "" };
        });
        frame.area.appendChild(grid); frame.area.appendChild(list);
        crosswordKey = key; crosswordParts = { status: frame.status, cells: cells, clues: clues };
        lastScene = "crossword";
      }
      var parts = crosswordParts, owner = [];
      data.entries.forEach(function (entry) {
        if (entry.team == null) return;
        for (var k = 0; k < entry.length; k++) owner[(entry.row + (entry.across ? 0 : k)) * cols + entry.col + (entry.across ? k : 0)] = entry.team;
      });
      function letterAt(grid, i) { var ch = grid ? grid[Math.floor(i / cols)].charAt(i % cols) : ""; return ch === "." || ch === " " || ch === "_" ? "" : ch; }
      parts.cells.forEach(function (part, i) {
        if (!part.white) return;
        var found = owner[i] != null, shown = letterAt(data.letters, i) || (data.solution ? letterAt(data.solution, i) : "");
        part.div.className = "cw-cell" + (found ? " found" : data.solution ? " miss" : "");
        part.div.style.backgroundColor = found ? teamColourOf(state, owner[i]) : "";
        setText(part.letter, shown);
      });
      function wordOf(entry, grid) {
        var word = "";
        for (var k = 0; k < entry.length; k++) word += (grid[entry.row + (entry.across ? 0 : k)] || "").charAt(entry.col + (entry.across ? k : 0));
        return word.replace(/[._ ]/g, "");
      }
      data.entries.forEach(function (entry, i) {
        var part = parts.clues[i], found = entry.team != null;
        part.row.className = "cw-row" + (found ? " found" : data.solution ? " shown" : "");
        part.row.style.backgroundColor = found ? teamColourOf(state, entry.team) : "";
        var word = found ? wordOf(entry, data.letters) : data.solution ? wordOf(entry, data.solution) : "";
        if (part.text !== word) { part.text = word; setText(part.word, word); part.word.style.fontSize = ""; if (measurable(part.word)) shrinkToFit(part.word, function () { return part.word.scrollWidth <= part.word.clientWidth + 1; }); }
      });
      var done = data.entries.filter(function (e) { return e.team != null; }).length, last = data.last, status;
      if (data.solution) status = ["La solution", { small: done + "/" + data.entries.length + " trouvés" }];
      else if (last && data.entries[last.entry] && state.teams[last.team]) status = [{ team: last.team }, wordOf(data.entries[last.entry], data.letters), { cls: "gold", text: "+" + last.points }];
      else status = ["Trouvez les mots de la grille"];
      setStatus(parts.status, state, status);
    }

    // ---------- Boggle ----------
    // The grid in large letters on the left; on the right the last word in the colour of its team, its path numbered on the grid,
    // and the longest word so far. At the end the longest word found takes the first card and its path, in the same places.
    var boggleKey = null, boggleParts = null;
    function infoCard(height, rows) {
      var card = node("div", null, "i-card"), parts = { card: card };
      if (height) card.style.height = height + "px"; else card.style.flex = "1";
      rows.forEach(function (name) { parts[name] = node("div", "", name); card.appendChild(parts[name]); });
      return parts;
    }
    function renderBoggleScene(state, qid) {
      var scene = doc.getElementById("scene"), data = state.boggle, key = state.roomId + "/" + qid;
      if (boggleKey !== key || !boggleParts) {
        var frame = interFrame(scene, "bg-scene", "linear-gradient(135deg,#1c4a3a,#0b1b16)");
        var grid = node("div", null, "bg-board"), cells = [];
        data.tiles.forEach(function (letter) {
          var tile = node("div", null, "bg-tile" + (letter.length > 1 ? " qu" : "")), order = node("i", "");
          tile.appendChild(node("span", letter)); tile.appendChild(order); grid.appendChild(tile); cells.push({ tile: tile, order: order });
        });
        var side = node("div", null, "bg-side"), top = infoCard(330, ["lbl", "big", "mid"]), bottom = infoCard(0, ["lbl", "mid", "small"]);
        side.appendChild(top.card); side.appendChild(bottom.card);
        frame.area.appendChild(grid); frame.area.appendChild(side);
        boggleKey = key; boggleParts = { status: frame.status, cells: cells, top: top, bottom: bottom, word: null };
        lastScene = "boggle";
      }
      var parts = boggleParts, over = state.phase !== "QUESTION_ACTIVE", last = data.last, best = data.best || null;
      var lit = over ? best : last, colour = over ? "#2f8a57" : lit ? teamColourOf(state, lit.team) : "";
      var order = {};
      if (lit && lit.path) lit.path.forEach(function (index, k) { order[index] = k + 1; });
      parts.cells.forEach(function (cell, i) {
        var on = order[i] != null;
        cell.tile.className = "bg-tile" + (data.tiles[i] && data.tiles[i].length > 1 ? " qu" : "") + (on ? " lit" : "");
        cell.tile.style.backgroundColor = on ? colour : "";
        setText(cell.order, on ? order[i] : "");
      });
      var top = parts.top, bottom = parts.bottom, name = function (find) { return find && state.teams[find.team] ? state.teams[find.team].name : ""; };
      var word;
      if (over) {
        top.card.className = "i-card good";
        top.card.style.backgroundColor = "";
        setLine(top.lbl, best ? "Le plus long trouvé · " + name(best) : "Le plus long trouvé");
        word = best ? best.word : "Aucun mot";
        setLine(top.mid, best ? plural(best.word.length, "lettre", "lettres") + " · tracé sur la grille" : "");
        setLine(bottom.lbl, "Dans la grille");
        setLine(bottom.mid, data.possible != null ? plural(data.possible, "mot possible", "mots possibles") : "");
        setText(bottom.small, data.longest && data.longest.length ? "Les plus longs : " + data.longest.join(", ") : "");
      } else {
        top.card.className = "i-card" + (last ? " lead" : "");
        top.card.style.backgroundColor = last ? teamColourOf(state, last.team) : "";
        setLine(top.lbl, last ? "Dernier mot · " + name(last) : "Dernier mot");
        word = last ? last.word : "…";
        setLine(top.mid, last ? "+" + last.points : "");
        setLine(bottom.lbl, "Le plus long jusqu’ici");
        setLine(bottom.mid, best ? best.word + (name(best) ? " · " + name(best) : "") : "—");
        setText(bottom.small, plural(data.found || 0, "mot trouvé", "mots trouvés") + " en tout");
      }
      top.mid.className = over ? "mid" : "mid gold";
      if (parts.word !== word) {
        parts.word = word; setText(top.big, word);
        top.big.style.fontSize = "";
        if (measurable(top.big)) shrinkToFit(top.big, function () { return top.big.scrollWidth <= top.big.clientWidth + 1; });
      }
      setStatus(parts.status, state, over ? ["Fin des " + Math.round((data.totalSeconds || 120) / 60) + " minutes"] : ["Tracez des mots sur votre téléphone"]);
    }

    // ---------- Paires ----------
    // The grid over the whole area. A cell turned over shows its text (or its picture) in large on cream, in place; a pair taken
    // takes the colour of its team; a pair found is outlined in green, a miss in red, with a bar that runs down while they show.
    var memoryKey = null, memoryParts = null;
    function renderMemoryScene(state, qid) {
      var scene = doc.getElementById("scene"), data = state.memory, key = state.roomId + "/" + qid, count = state.teams.length;
      if (memoryKey !== key || !memoryParts || memoryParts.cellCount !== data.cells.length) {
        var frame = interFrame(scene, "mm-scene", "linear-gradient(135deg,#2a2a5a,#0e0e1f)");
        var rows = Math.ceil(data.cells.length / data.columns), cellHeight = (665 - 12 * (rows - 1)) / rows;
        var grid = node("div", null, "mm-board");
        grid.style.gridTemplateColumns = "repeat(" + data.columns + ",1fr)"; grid.style.gridTemplateRows = "repeat(" + rows + ",1fr)";
        grid.style.fontSize = Math.round(Math.min(40, cellHeight * 0.4)) + "px";
        var cells = data.cells.map(function () {
          var cell = node("div", null, "mc down"), tag = node("span", "", "tag"), text = node("span", "", "fit"), picture = node("img"), plus = node("span", "", "plus"), drain = node("span", null, "drain");
          picture.alt = ""; picture.hidden = true;
          cell.appendChild(tag); cell.appendChild(text); cell.appendChild(picture); cell.appendChild(plus); cell.appendChild(drain);
          grid.appendChild(cell);
          return { cell: cell, tag: tag, text: text, picture: picture, plus: plus, drain: drain, key: null };
        });
        frame.area.appendChild(grid);
        memoryKey = key; memoryParts = { status: frame.status, cells: cells, cellCount: data.cells.length, up: Math.min(60, cellHeight * 0.42), gone: Math.min(44, cellHeight * 0.34), showKey: null };
        lastScene = "memory";
      }
      var parts = memoryParts, over = state.phase !== "QUESTION_ACTIVE" || data.over;
      var upCells = []; data.cells.forEach(function (c, i) { if (c.state === 1) upCells.push(i); });
      var mark = upCells.length === 2 ? (data.found ? "hit" : "miss") : "";
      data.cells.forEach(function (c, i) {
        var part = parts.cells[i], up = c.state === 1, gone = c.state === 2;
        var picture = !c.state ? null : safeImageUrl(c.image, root.location, allowedMediaOrigin);
        // A picture that cannot be loaded gives way to the cell's text.
        if (picture && part.failed === picture) picture = null;
        if (!part.picture.onerror) part.picture.onerror = function () {
          part.failed = part.picture.src; part.picture.hidden = true; part.key = null;
          part.cell.className = part.cell.className.replace(" pic", "");
          setText(part.text, part.picture.alt || ""); fitInside(part.text, part.cell, Math.round(part.cell.className.indexOf(" up") >= 0 ? memoryParts.up : memoryParts.gone), 14);
        };
        var cellKey = JSON.stringify([c.state, c.owner, c.text, picture, up && mark, up && upCells[upCells.length - 1] === i, c.name]);
        if (part.key === cellKey) return;
        part.key = cellKey;
        part.cell.className = "mc " + (up ? "up" : gone ? "gone" : "down") + (up && mark ? " " + mark : "") + (picture ? " pic" : "");
        part.cell.style.backgroundColor = gone ? teamColourOf(state, c.owner) : "";
        setText(part.tag, up ? c.name : "");
        setText(part.plus, up && mark === "hit" && upCells[upCells.length - 1] === i ? "+5" : "");
        if (picture) { if (part.picture.src !== picture) part.picture.src = picture; part.picture.alt = c.text || ""; part.picture.hidden = false; }
        else part.picture.hidden = true;
        var label = picture ? "" : !c.state ? c.name : c.text || "";
        setText(part.text, label);
        if (!c.state) part.text.style.fontSize = "";
        else if (label) fitInside(part.text, part.cell, Math.round(up ? parts.up : parts.gone), 14);
      });
      // A bar runs down along the two cells turned over while they stay face up.
      var showKey = upCells.length === 2 && !over && data.showSeconds > 0 ? upCells.join("/") + "/" + data.left : null;
      if (showKey !== parts.showKey) {
        parts.showKey = showKey;
        parts.cells.forEach(function (part, i) {
          var d = part.drain, on = showKey && upCells.indexOf(i) >= 0;
          d.style.transition = "none"; d.style.width = on ? Math.min(100, 100 * data.showSeconds / Math.max(1, data.showTotal || 8)) + "%" : "0%";
          if (on && d.offsetWidth !== undefined) { void d.offsetWidth; d.style.transition = "width " + data.showSeconds + "s linear"; d.style.width = "0%"; }
        });
      }
      var turn = data.turn != null && state.teams[data.turn] ? data.turn : null, status;
      if (over) status = ["Fin !", { small: plural(data.total, "paire trouvée", "paires trouvées") }];
      else if (upCells.length === 2) status = [turn != null ? { team: turn } : "", data.found ? { cls: "ok", text: "✓ paire ! +5" } : { cls: "ko", text: "✗ raté" }];
      else if (turn != null) status = ["Au tour de", { team: turn }, { small: upCells.length === 1 ? "deuxième case" : "il reste " + plural(data.left, "paire", "paires") }];
      else status = ["Retrouvez les paires"];
      setStatus(parts.status, state, status);
    }

    // ---------- Chaud ou froid ----------
    // The answers ranked from the closest to the farthest, with their distance and a thermometer (red close, blue far); on the
    // right the last answer in large, then the scale. At the end the secret country takes the first card, in the same place.
    var countryKey = null, countryParts = null;
    var COUNTRY_ROWS = 8;
    function signedPoints(n) { return n > 0 ? "+" + n : n < 0 ? "\u2212" + Math.abs(n) : "0"; }
    function kilometres(km) { return Math.round(km).toLocaleString("fr-FR") + " km"; }
    function renderCountryGuessScene(state, qid) {
      var scene = doc.getElementById("scene"), data = state.countryGuess, key = state.roomId + "/" + qid;
      if (countryKey !== key || !countryParts) {
        var frame = interFrame(scene, "cg-scene", "linear-gradient(135deg,#4a2a1c,#16100b)");
        var list = node("div", null, "cg-list"), rows = [];
        for (var i = 0; i < COUNTRY_ROWS; i++) {
          var row = node("div", null, "cg-row empty"), n = node("span", "", "n"), name = node("b", ""), th = node("span", null, "th"), fill = node("i", null), km = node("span", "", "km"), pts = node("span", "", "p");
          th.appendChild(fill); row.appendChild(n); row.appendChild(name); row.appendChild(th); row.appendChild(km); row.appendChild(pts); list.appendChild(row);
          rows.push({ row: row, n: n, name: name, fill: fill, km: km, pts: pts });
        }
        var side = node("div", null, "cg-side"), top = infoCard(400, ["lbl", "big", "mid", "verdict"]), bottom = infoCard(0, ["lbl", "mid", "small"]);
        side.appendChild(top.card); side.appendChild(bottom.card);
        frame.area.appendChild(list); frame.area.appendChild(side);
        countryKey = key; countryParts = { status: frame.status, rows: rows, top: top, bottom: bottom, word: null };
        lastScene = "country";
      }
      var parts = countryParts, winner = data.winner != null ? data.winner : null;
      var over = state.phase !== "QUESTION_ACTIVE" || winner != null || data.turn == null;
      var latest = data.entries.length - 1;
      var ranked = data.entries.map(function (e, index) { return { e: e, index: index }; }).filter(function (x) { return x.e.verdict !== "PASS"; })
        .sort(function (a, b) { return a.e.km - b.e.km || a.index - b.index; }).slice(0, COUNTRY_ROWS);
      var scale = Math.max(2000, Math.max.apply(null, [0].concat(ranked.map(function (x) { return x.e.km || 0; }))));
      parts.rows.forEach(function (part, i) {
        var item = ranked[i], entry = item && item.e, found = entry && entry.verdict === "FOUND";
        part.row.className = "cg-row" + (!entry ? " empty" : found ? " found" : item.index === latest ? " latest" : "");
        part.row.style.borderLeftColor = entry ? teamColourOf(state, entry.team) : "";
        setText(part.n, entry ? i + 1 : ""); setText(part.name, entry ? entry.name : "");
        var close = entry ? Math.max(0.04, 1 - (entry.km || 0) / scale) : 0, hue = entry ? Math.round(Math.min(220, 220 * (entry.km || 0) / scale)) : 0;
        part.fill.style.width = Math.round(close * 100) + "%"; part.fill.style.background = entry ? "hsl(" + hue + ",85%,58%)" : "";
        setText(part.km, entry && !found ? kilometres(entry.km || 0) : "");
        setText(part.pts, entry ? signedPoints(entry.points || 0) : "");
        part.pts.className = "p" + (entry && entry.points > 0 ? " plus" : entry && entry.points < 0 ? " minus" : "");
      });
      var top = parts.top, bottom = parts.bottom, big;
      var teamName = function (index) { return state.teams[index] ? state.teams[index].name : ""; };
      if (over) {
        var foundEntry = data.entries.filter(function (e) { return e.verdict === "FOUND"; })[0];
        top.card.className = "i-card" + (winner != null ? " good" : ""); top.card.style.backgroundColor = "";
        setLine(top.lbl, "Le pays secret"); big = data.answer || (foundEntry ? foundEntry.name : "?");
        setLine(top.mid, winner != null ? "trouvé par " + teamName(winner) : "Personne n’a trouvé");
        setLine(top.verdict, foundEntry ? signedPoints(foundEntry.points || 0) : ""); top.verdict.className = "verdict good";
        var named = data.entries.filter(function (e) { return e.verdict !== "PASS"; }), closest = ranked.filter(function (x) { return x.e.verdict !== "FOUND"; })[0];
        setLine(bottom.lbl, "En " + plural(named.length, "réponse", "réponses"));
        setLine(bottom.mid, named.length ? named[0].name + " → " + big : "");
        setText(bottom.small, closest ? "Le plus proche avant : " + kilometres(closest.e.km || 0) : "");
      } else {
        var last = data.entries[latest];
        top.card.className = "i-card"; top.card.style.backgroundColor = last ? teamColourOf(state, last.team) : "";
        setLine(top.lbl, last ? "Dernière réponse · " + teamName(last.team) : "Dernière réponse");
        big = last ? (last.verdict === "PASS" ? "Passe" : last.name) : "…";
        setLine(top.mid, last && last.verdict !== "PASS" ? kilometres(last.km || 0) : "");
        var v = !last ? "" : last.verdict === "BETTER" ? "PLUS CHAUD · " + signedPoints(last.points) : last.verdict === "WORSE" ? "PLUS FROID · " + signedPoints(last.points)
          : last.verdict === "PASS" ? "PASSE · " + signedPoints(last.points) : "PREMIÈRES RÉPONSES · 0";
        setLine(top.verdict, v); top.verdict.className = "verdict" + (last && last.verdict === "BETTER" ? " hot" : last && (last.verdict === "WORSE" || last.verdict === "PASS") ? " cold" : "");
        setLine(bottom.lbl, "Barème");
        setLine(bottom.mid, "");
        setText(bottom.small, "Plus proche que tous : +5\nPlus loin : −5 · passer : −5\nTrouvé : +25");
      }
      if (parts.word !== big) {
        parts.word = big; setText(top.big, big); top.big.style.fontSize = "";
        if (measurable(top.big)) shrinkToFit(top.big, function () { return top.big.scrollWidth <= top.big.clientWidth + 1; });
      }
      var turn = !over && data.turn != null && state.teams[data.turn] ? data.turn : null;
      setStatus(parts.status, state, winner != null ? [{ team: winner }, "a trouvé !"] : turn != null ? ["Au tour de", { team: turn }] : over ? ["Personne n’a trouvé"] : ["Trouvez le pays secret"]);
    }

    // ---------- Labyrinthe ----------
    // A treasure map on old parchment. Only what the teams have walked through is drawn: the explored cells, their walls, the
    // doors and holes beside them. The rest of the sheet stays blank, with a few doodles.
    var mazeKey = null, mazeParts = null;
    var mazeArt = root.TriviaMazeArt || (typeof require === "function" ? require("./maze-art.js") : null);
    var MZ_DX = [0, 1, 0, -1], MZ_DY = [-1, 0, 1, 0], MZ_INK = "#4a2a12", MZ_PAPER = "#f4e4b8", MZ_RED = "#9c2b18";
    function mazeEscape(value) { return String(value).replace(/[&<>"]/g, function (c) { return "&#" + c.charCodeAt(0) + ";"; }); }
    // The same "random" drawing at every redraw.
    function mazeNoise(n) { var v = Math.sin(n * 127.1 + 311.7) * 43758.5453; return v - Math.floor(v); }
    function mazeCircle(x, y, r, extra) { return '<circle cx="' + x + '" cy="' + y + '" r="' + r + '" ' + extra + "/>"; }
    function mazeLine(d, colour, width, extra) { return '<path d="' + d + '" stroke="' + colour + '" stroke-width="' + width + '" fill="none" stroke-linecap="round" stroke-linejoin="round"' + (extra || "") + "/>"; }
    function mazeCross(x, y, r, colour, width) { return mazeLine("M" + (x - r) + " " + (y - r) + "l" + 2 * r + " " + 2 * r + "M" + (x + r) + " " + (y - r) + "l" + -2 * r + " " + 2 * r, colour, width); }
    function mazeSheet() {
      var points = [], i, n = 0;
      function jag() { return mazeNoise(++n) * 9; }
      for (i = 0; i <= 1680; i += 40) points.push(i + " " + jag());
      for (i = 40; i <= 640; i += 40) points.push((1680 - jag()) + " " + i);
      for (i = 1680; i >= 0; i -= 40) points.push(i + " " + (665 - jag()));
      for (i = 640; i >= 40; i -= 40) points.push(jag() + " " + i);
      var out = '<defs><radialGradient id="mzpaper" cx="50%" cy="50%" r="62%"><stop offset="0" stop-color="#efdcaa"/><stop offset=".7" stop-color="#dcc085"/><stop offset="1" stop-color="#a87c43"/></radialGradient></defs>' +
        '<path d="M' + points.join("L") + 'Z" fill="url(#mzpaper)" stroke="#5f3d18" stroke-width="3"/>';
      for (i = 0; i < 26; i++) out += mazeCircle(40 + mazeNoise(i + 500) * 1600, 30 + mazeNoise(i + 600) * 600, 12 + mazeNoise(i + 700) * 60, 'fill="#7a4d1d" opacity="' + (.04 + mazeNoise(i + 800) * .07).toFixed(3) + '"');
      return out + mazeLine("M560 8L548 657M1122 8L1134 657M8 333L1672 326", "#8a6330", 2, ' opacity=".28"');
    }
    function mazeRose(x, y, r) {
      var out = mazeCircle(x, y, r * .72, 'fill="none" stroke="' + MZ_INK + '" stroke-width="2"') + mazeCircle(x, y, r * .6, 'fill="none" stroke="' + MZ_INK + '" stroke-width="1"');
      for (var k = 0; k < 8; k++) {
        var long = k % 2 ? r * .62 : r;
        out += '<path transform="translate(' + x + " " + y + ") rotate(" + k * 45 + ')" d="M0 ' + -long + "L" + r * .14 + " " + -r * .14 + 'L0 0Z" fill="' + (k ? MZ_INK : MZ_RED) + '"/>' +
          '<path transform="translate(' + x + " " + y + ") rotate(" + k * 45 + ')" d="M0 ' + -long + "L" + -r * .14 + " " + -r * .14 + 'L0 0Z" fill="#d9bd80" stroke="' + MZ_INK + '" stroke-width="1"/>';
      }
      return out + '<text x="' + x + '" y="' + (y - r - 6) + '" text-anchor="middle" font-size="22" font-weight="700" fill="' + MZ_INK + '">N</text>';
    }
    // A doodle of the old map-makers: mountains, a palm, waves, a serpent or a question mark.
    function mazeDoodle(kind, x, y, s) {
      var P = function (d) { return '<path transform="translate(' + x + " " + y + ") scale(" + s / 50 + ')" d="' + d + '" stroke="' + MZ_INK + '" stroke-width="2.6" fill="none" stroke-linecap="round" stroke-linejoin="round"/>'; };
      return '<g opacity=".34">' + P(["M-22 12L-8 -12L2 4L9 -6L22 12M-13 -3L-8 -6L-4 -2", "M0 18Q4 0 -2 -10M-2 -10Q-16 -18 -22 -4M-2 -10Q-8 -24 8 -22M-2 -10Q14 -18 20 -4M-2 -10Q8 -8 10 4M-12 18H14",
        "M-20 -6q7 -8 14 0t14 0t14 0M-14 8q7 -8 14 0t14 0", "M-22 10Q-14 -14 -4 2T14 0Q16 -14 22 -10M22 -10L16 -6M17 -12l0 .5", "M-8 -8Q-6 -18 3 -17Q12 -15 8 -7Q0 -2 0 6M0 15v1"][kind]) + "</g>";
    }
    // A hole in a wall: the paper shows through the broken stroke, with ragged ends and a few stones.
    function mazeHole(x, y, vertical, unit, fresh) {
      var p = function (m, q) { return vertical ? (x + q * unit) + " " + (y + m * unit) : (x + m * unit) + " " + (y + q * unit); };
      var out = fresh ? mazeCircle(x, y, unit * .5, 'fill="#fff3a8" opacity=".85"') : "";
      out += mazeLine("M" + p(-.3, 0) + "L" + p(.3, 0), fresh ? "#fff3a8" : MZ_PAPER, 12);
      out += mazeLine("M" + p(-.34, -.1) + "L" + p(-.27, -.02) + "L" + p(-.34, .03) + "L" + p(-.28, .11) + "M" + p(.34, -.11) + "L" + p(.26, -.03) + "L" + p(.33, .05) + "L" + p(.27, .1), MZ_INK, 3);
      [[-.14, .13, .045], [-.02, -.11, .055], [.11, .09, .04], [.16, -.13, .035], [.01, .16, .03]].forEach(function (a) {
        var at = p(a[0], a[1]).split(" "); out += mazeCircle(at[0], at[1], a[2] * unit, 'fill="#9b7c52" stroke="' + MZ_INK + '" stroke-width="1.5"');
      });
      return out;
    }
    // A door: a stone portal across the passage, sealed with a numbered medallion; open, only its two jambs are left.
    function mazeDoor(x, y, vertical, unit, door) {
      var turn = ' transform="translate(' + x + " " + y + ") rotate(" + (vertical ? 90 : 0) + ')"', h = unit / 2;
      var out = door.fresh ? mazeCircle(x, y, unit * .62, 'fill="#fff3a8" opacity=".9"') : "";
      var jamb = function (side) { return '<rect x="' + (side < 0 ? -h : h - unit * .17) + '" y="' + -unit * .2 + '" width="' + unit * .17 + '" height="' + unit * .4 + '" rx="3" fill="#8d7751" stroke="' + MZ_INK + '" stroke-width="2.5"/>'; };
      out += "<g" + turn + ">";
      if (!door.open) out += '<rect x="' + -h + '" y="' + -unit * .14 + '" width="' + unit + '" height="' + unit * .28 + '" fill="#6f4d2a" stroke="' + MZ_INK + '" stroke-width="2.5"/>' +
        mazeLine("M" + -unit * .24 + " " + -unit * .13 + "v" + unit * .26 + "M" + unit * .24 + " " + -unit * .13 + "v" + unit * .26, "#2d1a09", 2);
      out += jamb(-1) + jamb(1) + "</g>";
      var r = unit * (door.open ? .19 : .25);
      out += mazeCircle(x, y, r, door.open ? 'fill="' + MZ_PAPER + '" stroke="#6d7d3a" stroke-width="2" stroke-dasharray="4 3"' : 'fill="#d3a23e" stroke="' + MZ_INK + '" stroke-width="2.5"');
      if (!door.open) out += mazeCircle(x, y, r * .76, 'fill="none" stroke="#fbe7a6" stroke-width="1.2" stroke-dasharray="2 3"');
      return out + '<text x="' + x + '" y="' + (y + r * .42) + '" text-anchor="middle" font-size="' + r * 1.2 + '" font-weight="700" fill="' + (door.open ? "#55651f" : MZ_INK) + '">' + door.number + "</text>";
    }
    function mazeTemple(x, y, unit) {
      var s = unit / 100;
      return mazeCircle(x + unit / 2, y + unit / 2, unit * .78, 'fill="#ffd76a" opacity=".45"') +
        '<g transform="translate(' + x + " " + y + ") scale(" + s + ')"><path d="M4 92H96V76H84V60H72V44H62V26H38V44H28V60H16V76H4Z" fill="#d3a23e" stroke="' + MZ_INK + '" stroke-width="5" stroke-linejoin="round"/>' +
        '<path d="M42 92V72Q50 60 58 72V92Z" fill="#2d1a09"/>' + mazeCross(50, 15, 12, MZ_RED, 9) + "</g>";
    }
    function mazeSvg(data) {
      var W = data.width, H = data.height, C = Math.floor(Math.min(1660 / W, 650 / H)), OX = (1680 - W * C) / 2, OY = (665 - H * C) / 2;
      var X = function (c) { return OX + (c % W) * C; }, Y = function (c) { return OY + Math.floor(c / W) * C; };
      var out = mazeSheet(), walls = "", seen = {}, c, i;
      var side = Math.max(60, OX);
      out += mazeRose(side / 2 + 4, 570, Math.min(46, side * .42)) + mazeDoodle(3, side / 2, 110, 70) + mazeDoodle(1, 1680 - side / 2, 130, 70) + mazeDoodle(0, 1680 - side / 2, 520, 70) + mazeDoodle(2, side / 2, 330, 60);
      for (c = 0; c < W * H; c++) {
        if (data.cells.charAt(c) === ".") {
          if (c !== data.exit && mazeNoise(c + 40) < .045) out += mazeDoodle(c % 5, X(c) + C / 2, Y(c) + C / 2, C * .9);
          continue;
        }
        var mask = parseInt(data.cells.charAt(c), 16);
        out += '<rect x="' + X(c) + '" y="' + Y(c) + '" width="' + (C + .6) + '" height="' + (C + .6) + '" fill="' + MZ_PAPER + '"/>';
        if (mazeNoise(c + 90) < .12) out += mazeCircle(X(c) + C * (.25 + mazeNoise(c) / 2), Y(c) + C * (.25 + mazeNoise(c + 3) / 2), 2.5, 'fill="#a5835a" opacity=".7"');
        // Each wall once, slightly crooked, as if drawn by hand.
        [[1, X(c), Y(c), C, 0], [2, X(c) + C, Y(c), 0, C], [4, X(c), Y(c) + C, C, 0], [8, X(c), Y(c), 0, C]].forEach(function (w) {
          var id = w[1] + "," + w[2] + "," + w[3];
          if (mask & w[0] || seen[id]) return;
          seen[id] = true;
          var bend = (mazeNoise(w[1] * 3 + w[2] * 7 + w[3]) - .5) * C * .13;
          walls += "M" + w[1] + " " + w[2] + "Q" + (w[1] + w[3] / 2 + (w[4] ? bend : 0)) + " " + (w[2] + w[4] / 2 + (w[3] ? bend : 0)) + " " + (w[1] + w[3]) + " " + (w[2] + w[4]);
        });
      }
      // The places the teams set out from.
      data.teams.forEach(function (t) {
        if (t.start != null) out += mazeCircle(X(t.start) + C / 2, Y(t.start) + C / 2, C * .42, 'fill="none" stroke="' + MZ_RED + '" stroke-width="3" stroke-dasharray="6 5"');
      });
      // The treasure is in the middle: it shows from the start.
      out += mazeTemple(X(data.exit), Y(data.exit), C);
      out += mazeLine(walls, "#8a6330", Math.max(8, C * .19), ' opacity=".35"') + mazeLine(walls, MZ_INK, Math.max(4, C * .085));
      data.doors.forEach(function (door) {
        var v = door.direction === 1, x = v ? X(door.cell) + C : X(door.cell) + C / 2, y = v ? Y(door.cell) + C / 2 : Y(door.cell) + C;
        out += mazeDoor(x, y, v, C, door);
        // Every team keeps its own place beside the door: a wax seal if it opened it, a crossed one if it is closed to it.
        data.teams.forEach(function (t, i) {
          var mine = door.by === i ? 1 : (door.closed || []).indexOf(i) >= 0 ? 2 : 0;
          if (!mine) return;
          var u = (i % 4 - 1.5) * C * .235, q = (i < 4 ? -1 : 1) * C * .34, mx = x + (v ? q : u), my = y + (v ? u : q), r = C * .11;
          out += mazeCircle(mx, my, r + 1, 'fill="' + mazeArt.colour(t.color) + '" stroke="' + (mine === 1 ? MZ_INK : MZ_RED) + '" stroke-width="' + (mine === 1 ? 2 : 3) + '"');
          if (mine === 2) out += mazeCross(mx, my, r * .6, "#1a0004", 3);
        });
      });
      data.holes.forEach(function (hole) {
        var x = X(hole.cell) + C / 2 + MZ_DX[hole.direction] * C / 2, y = Y(hole.cell) + C / 2 + MZ_DY[hole.direction] * C / 2;
        out += mazeHole(x, y, hole.direction % 2 === 1, C, hole.fresh);
      });
      // No names here: they hid the passages. Each team’s pawn stands over its score.
      var pawns = "", here = {}, size = Math.max(62, C * 1.24);
      data.teams.forEach(function (t) { if (t.at !== data.exit) here[t.at] = (here[t.at] || 0) + 1; });
      var placed = {};
      data.teams.forEach(function (t, i) {
        var x = X(t.at) + C / 2, y = Y(t.at) + C / 2;
        if (t.at === data.exit) {
          var k = t.rank - 1;
          pawns += mazeArt.pawnSvg(t.color, x + (k % 4 - 1.5) * C * .36, Y(t.at) + C * (k < 4 ? .95 : 1.4), C * .55);
          return;
        }
        var n = here[t.at], at = placed[t.at] = (placed[t.at] || 0) + 1;
        x += (at - (n + 1) / 2) * C * .5;
        pawns += '<path transform="translate(' + x + " " + y + ") rotate(" + t.direction * 90 + ')" d="M' + -C * .17 + " " + -C * .5 + "L0 " + -C * .76 + "L" + C * .17 + " " + -C * .5 + 'Z" fill="' + MZ_RED + '" stroke="#fbe7a6" stroke-width="2"/>';
        pawns += mazeArt.pawnSvg(t.color, x, y + size * .42, size);
        if (t.state) {
          var colour = t.state === "asking" ? "#ffd700" : t.state === "right" ? "#4fd693" : "#ff5a63", bx = x + size * .38, by = y - size * .42;
          pawns += mazeCircle(bx, by, 13, 'fill="' + colour + '" stroke="' + MZ_INK + '" stroke-width="2"') + '<text x="' + bx + '" y="' + (by + 6) +
            '" text-anchor="middle" font-size="19" font-weight="700" fill="#10101c">' + (t.state === "asking" ? "?" : t.state === "right" ? "✓" : "✕") + "</text>";
        }
      });
      return '<svg width="1680" height="665" viewBox="0 0 1680 665" font-family="Palatino, Georgia, serif">' + out + pawns + "</svg>";
    }
    function renderMazeScene(state, qid) {
      var scene = doc.getElementById("scene"), data = state.maze, key = state.roomId + "/" + qid;
      if (mazeKey !== key || !mazeParts) {
        var frame = interFrame(scene, "mz-scene", "radial-gradient(ellipse at 50% 45%, #4a3420, #170f08 75%)");
        var board = node("div", null, "mz-board");
        frame.area.appendChild(board);
        mazeKey = key; mazeParts = { status: frame.status, board: board, drawn: null };
        lastScene = "maze";
      }
      var unmoved = data.teams.every(function (t) { return t.start == null || t.at === t.start; });
      setStatus(mazeParts.status, state, data.over ? ["Fin de l’expédition"] :
        [unmoved ? "Votre pion est au-dessus de votre score" : "Le trésor est au centre", { small: "● porte ouverte · ✕ fermée" }]);
      var drawing = mazeSvg(data);
      if (mazeParts.drawn !== drawing) { mazeParts.drawn = drawing; mazeParts.board.innerHTML = drawing; }
    }

    // ---------- The page of rules before an intermission ----------
    // The rules on the left, a small example on the right, and in the row above each tile whether the team is ready.
    var rulesKey = null, rulesParts = null;
    function rulesKind(category) {
      var k = String(category || "").normalize("NFD").replace(/[\u0300-\u036f]/g, "").toLowerCase();
      return /paires/.test(k) ? "memory" : /boggle/.test(k) ? "boggle" : /connexion/.test(k) ? "connections" : /croises/.test(k) ? "crossword" : /chaud/.test(k) ? "country" : /labyrinthe/.test(k) ? "maze" : "";
    }
    function rulesDemo(kind) {
      var demo = node("div", null, "rl-demo " + kind);
      if (kind === "maze") {
        var door = node("div", "?", "mz-demo-door");
        demo.appendChild(door); demo.appendChild(node("div", "Une porte : une question", "cap"));
      } else if (kind === "memory") {
        ["Napoléon", "Waterloo"].forEach(function (word, i) {
          var cell = node("div", null, "mc up hit"); cell.appendChild(node("span", i ? "E4" : "B2", "tag")); cell.appendChild(node("span", word, "fit"));
          if (i) cell.appendChild(node("span", "+5", "plus")); demo.appendChild(cell);
        });
        demo.appendChild(node("div", "Exemple de paire", "cap"));
      } else if (kind === "boggle") {
        var board = node("div", null, "bg-board mini"), path = { 5: 1, 6: 2, 3: 3 };
        "SAUTLMORIENDEPCA".split("").forEach(function (letter, i) {
          var tile = node("div", null, "bg-tile" + (path[i] ? " lit" : "")); tile.appendChild(node("span", letter));
          if (path[i]) { tile.appendChild(node("i", path[i])); tile.style.backgroundColor = "#2f8a57"; }
          board.appendChild(tile);
        });
        demo.appendChild(board); demo.appendChild(node("div", "MOT : des cases voisines", "cap"));
      } else if (kind === "connections") {
        var tiles = node("div", null, "cx-tiles mini");
        ["Lion", "Tigre", "Lynx", "Puma"].forEach(function (word) { var tile = node("div", null, "cx-tile l1"); tile.appendChild(node("span", word)); tiles.appendChild(tile); });
        demo.appendChild(tiles); demo.appendChild(node("div", "Un groupe : les félins", "cap"));
      } else if (kind === "crossword") {
        var cw = node("div", null, "cw-board mini"), letters = ["C", "H", "A", "T", "H", "", "", "", "I", "", "", "", "E", "", "", "", "N", "", "", ""];
        cw.style.gridTemplateColumns = "repeat(4,76px)"; cw.style.gridAutoRows = "76px"; cw.style.fontSize = "46px";
        letters.forEach(function (letter, i) {
          var c = node("div", null, "cw-cell" + (letter ? " found" : " k")); if (letter) c.style.backgroundColor = i < 4 ? teamColour(0) : teamColour(1);
          if (i === 0) c.appendChild(node("sup", "1")); c.appendChild(node("span", letter)); cw.appendChild(c);
        });
        demo.appendChild(cw); demo.appendChild(node("div", "Chaque mot à son équipe", "cap"));
      } else if (kind === "country") {
        var list = node("div", null, "cg-list mini");
        [["Chili", "1 500 km", "+5", 55, 90, "plus"], ["Brésil", "2 800 km", "−5", 10, 205, "minus"]].forEach(function (r) {
          var row = node("div", null, "cg-row"), th = node("span", null, "th"), fill = node("i", null);
          fill.style.width = r[3] + "%"; fill.style.background = "hsl(" + r[4] + ",85%,58%)"; th.appendChild(fill);
          row.appendChild(node("b", r[0])); row.appendChild(th); row.appendChild(node("span", r[1], "km")); row.appendChild(node("span", r[2], "p " + r[5])); list.appendChild(row);
        });
        demo.appendChild(list); demo.appendChild(node("div", "Plus proche : +5", "cap"));
      }
      return demo;
    }
    function renderRulesScene(state, info) {
      var scene = doc.getElementById("scene"), key = state.roomId + "/" + state.category + "/" + JSON.stringify(state.intermissionRules);
      if (rulesKey !== key || !rulesParts) {
        var frame = interFrame(scene, "rules-scene", "linear-gradient(135deg,#5a1f5e,#2a1424)");
        var kind = rulesKind(state.category), grid = node("div", null, "rl" + (kind ? "" : " wide")), left = node("div", null, "rl-text");
        var title = node("h1", info.titleParts.join(" · ")), list = node("ol");
        state.intermissionRules.forEach(function (line, i) { var li = node("li"); li.appendChild(node("b", i + 1)); li.appendChild(node("span", line)); list.appendChild(li); });
        left.appendChild(title); left.appendChild(list); grid.appendChild(left);
        if (kind) grid.appendChild(rulesDemo(kind));
        frame.area.appendChild(grid);
        if (measurable(left)) {
          list.style.fontSize = "";
          shrinkToFit(list, function () { return left.scrollHeight <= left.clientHeight + 1; });
          Array.prototype.forEach.call(grid.querySelectorAll(".rl-demo .fit"), function (text) { fitInside(text, text.parentNode, 46, 20); });
        }
        rulesKey = key; rulesParts = { status: frame.status };
        lastScene = "rules";
      }
      setStatus(rulesParts.status, state, ["Touchez PRÊT sur votre téléphone", { small: (state.readyCount || 0) + "/" + (state.connectedCount || 0) }]);
    }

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
        : state.categoryAnswerMode === "WRITTEN" ? "R\u00e9ponses \u00e9crites" : "Tout le monde r\u00e9pond";
      var facts = node("div", null, "intro-facts");
      var rules = state.intermissionRules || [];
      // An intermission is introduced by its rules, and waits for every team to be ready (no timeout).
      if (rules.length) {
        facts = node("div", null, "intro-irules");
        rules.forEach(function (line) { facts.appendChild(node("p", line)); });
        scene.appendChild(facts);
        scene.appendChild(node("p", "Prêts\u00a0: " + (state.readyCount || 0) + " sur " + (state.connectedCount || 0) + " · touchez PRÊT sur votre téléphone", "intro-volunteers"));
      } else {
      [count + (count === 1 ? " question" : " questions"), format, answering].forEach(function (fact) {
        if (fact) facts.appendChild(node("span", fact));
      });
      scene.appendChild(facts);
      }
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
        if (!rules.length) shrinkToFit(facts, function () { return facts.scrollWidth <= facts.clientWidth + 1; });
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
      // An intermission pays no pot: its status line takes the place between the corners.
      var shown = ['LOBBY', 'GAME_ENDED', 'SUBJECT_VOTING', 'CATEGORY_INTRO'].indexOf(state.phase) < 0 && !onFloor && !intermissionOf(state);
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
      var bands = onFloor ? null : bandsFor(state);
      scores.className = (count > 8 ? "n8 many" : count > 6 ? "n8" : count > 4 ? "n6" : "") + (onFloor ? " focus" : "") + (bands ? " banded" : "");
      var nextScoreKey = JSON.stringify([state.teams, state.answeringTeam, state.phase, verdictKey, verdicts, state.pot || 0, state.hostless || false, bands, state.phase === "WAGER_RESULTS" ? state.wagerResults : null]);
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
        // The stakes' results: each tile shows what its stake won or lost, as it would for a question.
        if (state.phase === "WAGER_RESULTS") {
          var settled = (state.wagerResults || []).filter(function (r) { return r.teamName === team.name; })[0];
          if (settled && settled.amount > 0 && settled.delta) { result = settled.delta > 0; gain = settled.delta; }
        }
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
        var band = bands && bands[index];
        if (bands) {
          var row = node("div", null, "band" + (band && band.you ? " you" : ""));
          (band ? band.parts : []).forEach(function (part) {
            if (part[0] !== "pawn") { row.appendChild(node("span", part[1], part[0])); return; }
            var pawn = node("span", null, "pawn"); pawn.innerHTML = '<svg viewBox="0 0 100 100" width="100%" height="100%">' + mazeArt.pawnSvg(part[1], 50, 100, 100) + "</svg>"; row.appendChild(pawn);
          });
          card.appendChild(row);
          if (band && band.you) card.className += " turn";
        } else if (aboveCount) card.appendChild(above);
        if (state.hostless && team.ready && !team.quit) card.className += " ready";
        if (team.quit) card.style.opacity = ".45";
        scores.appendChild(card);
      });
    }
    // Music questions: the 3, 2, 1 before the extract, then the extract itself (the phone fetched its fresh link).
    var clipNorm = 1, clipAudio = null, clipFade = null, clipEnded = false, clipStart = 0, clipUrl = null, countdownEl = null, countdownShown = 0;
    // Deezer's loudness figure (dB) for the track: loud tracks are turned down towards -16 so extracts sound alike. Quieter ones stay at full volume (nothing is amplified).
    function loudnessFactor(gainDb) { var g = Number(gainDb); return isFinite(g) && gainDb !== null ? Math.max(0.1, Math.min(1, Math.pow(10, (-16 - g) / 20))) : 1; }
    function syncMusicClip(state) {
      var n = Number(state.countdown) || 0;
      if (n > 0 && !countdownEl && doc.body && doc.createElement) {
        countdownEl = doc.createElement("div");
        countdownEl.className = "music-countdown";
        countdownEl.innerHTML = "<div class=\"mc-num\"></div><div class=\"mc-note\">Préparez-vous à écouter</div>";
        doc.body.appendChild(countdownEl);
      }
      if (countdownEl) {
        countdownEl.style.display = n > 0 ? "flex" : "none";
        if (n > 0 && n !== countdownShown) { countdownEl.querySelector(".mc-num").textContent = String(n); countdownShown = n; }
        if (n <= 0) countdownShown = 0;
      }
      var url = state.audioUrl || null;
      if (!url) { if (clipAudio) clipAudio.pause(); if (clipFade) { root.clearInterval(clipFade); clipFade = null; } clipUrl = null; clipEnded = false; syncEqualizer(false); return; }
      if (!clipAudio) {
        clipAudio = new root.Audio();
        clipAudio.addEventListener("ended", function () { clipEnded = true; syncEqualizer(false); });
      }
      if (clipUrl !== url) {
        clipUrl = url; clipEnded = false; clipNorm = loudnessFactor(state.audioGainDb); clipAudio.src = url; clipAudio.currentTime = 0; clipStart = Date.now();
        clipAudio.volume = 0;
        if (clipFade) root.clearInterval(clipFade);
        // A very short fade-in (some extracts start on the beat) and a fade-out over the last second and a half.
        clipFade = root.setInterval(function () {
          var fadeIn = Math.min(1, (Date.now() - clipStart) / 400);
          var left = isFinite(clipAudio.duration) ? clipAudio.duration - clipAudio.currentTime : 99;
          clipAudio.volume = Math.max(0, Math.min(fadeIn, left / 1.5)) * clipNorm;
        }, 40);
      }
      if (state.audioPaused) clipAudio.pause();
      // An extract that has ended is not played again by the next state update.
      else if (!clipEnded) { var started = clipAudio.play(); if (started && started.catch) started.catch(function () {}); }
      syncEqualizer(!state.audioPaused && !clipEnded && n <= 0);
    }
    // While an extract plays, a row of bars jumps like an equaliser. It is absolutely placed and only fades in and out, so nothing moves.
    var equalizer = null, equalizerTimer = null;
    function syncEqualizer(on) {
      if (on && !equalizer && doc.createElement) {
        var stageEl = doc.getElementById("stage");
        if (!stageEl) return;
        equalizer = doc.createElement("div");
        equalizer.id = "clip-viz";
        for (var i = 0; i < 24; i++) equalizer.appendChild(doc.createElement("i"));
        stageEl.appendChild(equalizer);
      }
      if (!equalizer) return;
      equalizer.className = on ? "on" : "";
      if (on && !equalizerTimer) {
        equalizerTimer = root.setInterval(function () {
          Array.prototype.forEach.call(equalizer.children, function (bar) { bar.style.height = (14 + Math.random() * 96) + "px"; });
        }, 120);
      } else if (!on && equalizerTimer) { root.clearInterval(equalizerTimer); equalizerTimer = null; }
    }

    function render(state) {
      syncMusicClip(state);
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
      // The Labyrinthe has its own looping theme for as long as the teams are walking.
      var expedition=state.maze&&!state.maze.over&&state.phase==='QUESTION_ACTIVE'?{mode:'MAZE',key:state.roomId+'/maze',paused:!!state.timerPaused}:null;
      soundPlayer.setMusic(expedition||(musicMode?{mode:musicMode,key:soundtrackKey,paused:!!state.timerPaused,duration:state.secondsPerFlip||32,speedUp:!!state.speedUpMusicForClueTransition}:null));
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
      var rulesPage = state.phase === "CATEGORY_INTRO" && (state.intermissionRules || []).length > 0;
      text("category", state.phase === "SUBJECT_VOTING" ? "Choix des catégories" : state.category ? categoryInfo.titleParts.join(" · ") : "Salon");
      text("round", state.phase === "LOBBY" ? "" : state.phase === "SUBJECT_VOTING" ?
        state.subjectVote && state.subjectVote.hostTieBreak ? "Décision de l’hôte" : "Vote " + (state.subjectVote && state.subjectVote.round || 1) :
        state.phase === "WAGER_OPEN" ? "Mise" : rulesPage ? "Intermission · règles" :
        state.boggle ? "Intermission · 2 minutes" : state.maze ? "Intermission · 5 minutes" : state.memory ? "Intermission · " + (state.memory.theme || "5 points par paire") : state.connections || state.crossword || state.countryGuess ? "Intermission · 100 points en jeu" : "Question " + state.round + " sur " + state.totalRounds);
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
      var running = active && !state.questionReading && !state.connections && !state.crossword && !state.countryGuess && !state.boggle && !state.memory && !state.maze;
      var fraction = running ? Math.max(0, Math.min(1, (Number(seconds) || 0) / Math.max(1, duration))) : 0;
      // Any timeout of a hostless game (between questions, a vote, the invitation) runs on the same glass.
      var phaseTimed = !!state.hostless && !running && Number.isFinite(state.phaseSecondsRemaining) && state.phaseSecondsTotal > 0;
      if (phaseTimed) { running = true; fraction = Math.max(0, Math.min(1, state.phaseSecondsRemaining / state.phaseSecondsTotal)); }
      hourglass.style.display = "";
      topSand.style.height = (fraction * 42) + "%";
      bottomSand.style.height = ((running ? 1 - fraction : 0) * 42) + "%";
      sandStream.style.display = fraction > 0 && !state.timerPaused && !answering ? "" : "none";
      var timerFlip = state.flip;
      if (timerFlip !== lastTimerFlip) { hourglass.className = "hourglass " + (Number(state.flip) % 2 ? "turn-odd" : "turn-even"); lastTimerFlip = timerFlip; }
      var waitingForReady = state.hostless && ['REVEAL_ANSWER','WAGER_RESULTS','ROUND_SUMMARY'].indexOf(state.phase) >= 0;
      timerLabel.textContent = waitingForReady ? 'Prêts : ' + state.readyCount + '/' + state.connectedCount : !active ? "" : state.questionReading ? state.playersReadyReading ?
        'Prêts : '+state.readyCount+'/'+state.connectedCount : "Lecture · réponses fermées" : String(state.points);
      if (state.connections || state.crossword || state.countryGuess || state.boggle || state.memory || state.maze) timerLabel.textContent = "";
      timerLabel.className = "timer-label" + (waitingForReady || active && state.questionReading ? " note" : "");
      // An intermission or the stakes: the seconds left in the corner, counting down between two updates.
      syncClock(intermissionClock(state), !!state.timerPaused || !!state.pausedBy);
      var reviewing = state.phase === 'ANSWER_REVIEW' && typeof state.submittedAnswer === 'string';
      var onFloor = reviewing || active && !!state.answeringTeam;
      renderFloor(state, onFloor, reviewing, answering);
      var gateWait = ['REVEAL_ANSWER','WAGER_RESULTS','ROUND_SUMMARY'].indexOf(state.phase) >= 0;
      var hostlessNote = !state.hostless ? null : state.pauseNote ? state.pauseNote : state.pausedBy ? '⏸ Partie en pause · ' + state.pausedBy : state.contestText ? state.contestText :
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
        rulesPage ? "rules" : state.phase === "CATEGORY_INTRO" ? "intro bare" : state.phase === "WAGER_OPEN" ? "wager" : showsPicture ? "picture" : "";
      var ranked = state.teams.slice().sort(function (a, b) { return b.score - a.score; });
      // Timer ticks must not reload images or reset the scene's scroll position.
      var isQuestion = ["QUESTION_ACTIVE", "ANSWER_REVIEW", "REVEAL_ANSWER", "ROUND_SUMMARY"].indexOf(state.phase) >= 0;
      var qid = state.question && (state.question.id || state.question.imageUrl || "legacy-question");
      var reveal = ["REVEAL_ANSWER","ROUND_SUMMARY"].indexOf(state.phase)>=0;
      syncMusicNote(reveal && state.question && state.question.note);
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
        if (revealChronology(correct, state.question.years)) { fitLayout(); return; }
        if (questionOptions.length && (Number.isInteger(state.question.correctOptionIndex) || questionOptions.some(function (option) { return option.textContent === correct; }))) {
          questionOptions.forEach(function (option, index) {
            var good = Number.isInteger(state.question.correctOptionIndex) ? index === state.question.correctOptionIndex : option.textContent === correct;
            option.className = good ? "correct-choice" : "wrong-choice";
          });
        } else setAnswer(state.question.note ? "" : correct);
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
      if (isQuestion && state.connections) { renderConnectionsScene(state, qid); return; }
      if (isQuestion && state.crossword) { renderCrosswordScene(state, qid); return; }
      if (isQuestion && state.countryGuess) { renderCountryGuessScene(state, qid); return; }
      if (isQuestion && state.boggle) { renderBoggleScene(state, qid); return; }
      if (isQuestion && state.memory) { renderMemoryScene(state, qid); return; }
      if (isQuestion && state.maze) { renderMazeScene(state, qid); return; }
      if (rulesPage) { renderRulesScene(state, categoryInfo); return; }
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
      clear(scene); forgetScenes();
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
            var voteCount = vote.candidates.length;
            var voteGrid = node("div", null, "subject-vote-grid" + (voteCount > 24 ? " many most" : voteCount > 12 ? " many" : ""));
            vote.candidates.slice().sort(function (a,b) { return vote.totals[b] - vote.totals[a]; }).forEach(function (subject) {
              voteGrid.appendChild(node("div", subject + " · " + vote.totals[subject] + (vote.totals[subject] === 1 ? " vote" : " votes"), "subject-vote-card"));
            });
            scene.appendChild(voteGrid);
            scene.appendChild(node("p", vote.hostTieBreak ? "Égalité persistante : choix de l’hôte" : "Votez sur votre téléphone"));
          }
          break;
        case "WAGER_OPEN":
          // Whether each team's stake came in shows in the row above its tile.
          categoryHeading();
          scene.appendChild(node("p", "Misez sur votre téléphone · première question seulement", "wager-instructions"));
          break;
        case "WAGER_RESULTS":
          // One column per team, above its tile of the score strip (same width, same order): the stake, won or lost.
          scene.appendChild(node("h1", "Résultats des mises", "wager-title"));
          scene.appendChild(node("p", categoryInfo.titleParts.join(" · "), "wager-subtitle"));
          var wagerCount = state.teams.length;
          var wagerColumns = node("div", null, "wager-columns" + (wagerCount > 8 ? " n8 many" : wagerCount > 6 ? " n8" : wagerCount > 4 ? " n6" : ""));
          state.teams.forEach(function (team) {
            var result = (state.wagerResults || []).filter(function (r) { return r.teamName === team.name; })[0];
            var staked = result && result.amount > 0, kind = !staked ? "wager-zero" : result.correct ? "wager-gain" : "wager-loss";
            var column = node("div", null, "wager-column " + kind);
            column.appendChild(node("span", staked ? "MISE" : "", "lbl"));
            column.appendChild(node("span", staked ? result.amount : "—", "amt"));
            column.appendChild(node("span", !result ? "" : !staked ? "sans mise" : result.correct ? "GAGNÉE" : "PERDUE", "res"));
            wagerColumns.appendChild(column);
          });
          scene.appendChild(wagerColumns);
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
            if (question.lifeCard) details.appendChild(lifeCardNode(question.lifeCard));
            if (chronology) {
              details.className += ' chronology-details';
              var eventList = node('div', null, 'chronology-events');
              eventList.style.gridAutoRows = Math.min(120, Math.floor(500 / events.length)) + 'px';
              events.forEach(function (event) {
                // Each row keeps a place for its rank (left) and its year (right) from the start: the reveal fills them in place.
                var label = event.replace(/^\s*•\s*/, ''), line = node('div', null, 'chronology-line');
                line.appendChild(node('span', '', 'rk')); line.appendChild(node('span', label, 'ev')); line.appendChild(node('span', '', 'yr'));
                line.eventText = label; chronologyLines.push(line); eventList.appendChild(line);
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
            setAnswer(reveal && question.note ? '' : reveal && (!questionOptions.length || !Number.isInteger(question.correctOptionIndex) && question.options.indexOf(question.answer) < 0) ? question.answer : '');
            details.appendChild(answerSlot);
            layout.appendChild(details); scene.appendChild(layout);
            if (reveal && chronologyLines.length && revealChronology(question.answer, question.years)) setAnswer('');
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
