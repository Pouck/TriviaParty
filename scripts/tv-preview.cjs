// Drives the real TV renderer in headless Chrome with sample games.
// Saves a screenshot of each screen to build/tv-preview/ and checks that nothing moves between a
// question and its reveal, that nothing overlaps the score strip or leaves the screen, and that
// the page raises no script error. Exits with code 1 if a check fails.
//
//   node scripts/tv-preview.cjs               all screens
//   node scripts/tv-preview.cjs mc intro      only screens whose name starts with one of these
//
// Needs Node 22 or later and Chrome (or set CHROME_PATH).
const fs=require('node:fs'),http=require('node:http'),os=require('node:os'),path=require('node:path');
const {spawn}=require('node:child_process');
const repo=path.resolve(__dirname,'..'),assets=path.join(repo,'app/src/main/assets/tv');
const output=path.join(repo,'build/tv-preview');
const filters=process.argv.slice(2),wanted=name=>!filters.length||filters.some(f=>name.startsWith(f));
const browser=[process.env.CHROME_PATH,
  'C:/Program Files/Google/Chrome/Application/chrome.exe',
  'C:/Program Files (x86)/Google/Chrome/Application/chrome.exe',
  path.join(process.env.LOCALAPPDATA||'','Google/Chrome/Application/chrome.exe'),
  'C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe',
  '/Applications/Google Chrome.app/Contents/MacOS/Google Chrome','/usr/bin/google-chrome','/usr/bin/chromium'
].find(p=>p&&fs.existsSync(p));
if(!browser){console.error('Chrome not found: set CHROME_PATH.');process.exit(1);}
// A stand-in picture with the proportions of a real map, so no image file is needed.
const map='<svg xmlns="http://www.w3.org/2000/svg" width="1312" height="1199" viewBox="0 0 1312 1199"><rect width="1312" height="1199" fill="#9ccbe8"/>'+
  '<path d="M300 120L760 90L1010 330L930 520L1120 640L900 1080L690 1130L600 820L330 640L170 380Z" fill="#d9c58b" stroke="#6b5a2e" stroke-width="8"/>'+
  [['A',520,300],['B',700,520],['C',848,942]].map(([t,x,y])=>'<circle cx="'+x+'" cy="'+y+'" r="46" fill="#fff" stroke="#222" stroke-width="7"/><text x="'+x+'" y="'+(y+22)+'" font-size="62" font-family="sans-serif" text-anchor="middle">'+t+'</text>').join('')+'</svg>';
const server=http.createServer((req,res)=>{
  const url=req.url.split('?')[0];
  const files={'/tv/display.css':['receiver.css','text/css'],'/tv/receiver.js':['receiver.js','application/javascript'],'/tv/hourglass.svg':['hourglass.svg','image/svg+xml']};
  if(files[url]){res.setHeader('Content-Type',files[url][1]);return res.end(fs.readFileSync(path.join(assets,files[url][0])));}
  if(url==='/map.svg'){res.setHeader('Content-Type','image/svg+xml');return res.end(map);}
  if(url!=='/tv'){res.statusCode=404;return res.end();}
  res.setHeader('Content-Type','text/html; charset=utf-8');
  // display.js connects to the phone; the sample states are fed to the renderer directly instead.
  res.end(fs.readFileSync(path.join(assets,'display.html'),'utf8').replace(/<script src="\/tv\/display\.js[^"]*"><\/script>/,''));
});
server.listen(0,'127.0.0.1',async()=>{
  let chrome,ws;
  const profile=fs.mkdtempSync(path.join(os.tmpdir(),'tv-preview-'));
  try{
    fs.rmSync(output,{recursive:true,force:true});fs.mkdirSync(output,{recursive:true});
    const origin='http://127.0.0.1:'+server.address().port;
    chrome=spawn(browser,['--headless','--disable-gpu','--no-first-run','--remote-debugging-port=0','--user-data-dir='+profile,'about:blank'],{windowsHide:true,stdio:['ignore','ignore','pipe']});
    const endpoint=await new Promise((ok,no)=>{let log='';chrome.stderr.on('data',d=>{log+=d;const m=log.match(/DevTools listening on (ws:\/\/\S+)/);if(m)ok(m[1]);});chrome.once('error',no);chrome.once('exit',()=>no(new Error('Chrome stopped:\n'+log)));});
    ws=new WebSocket(endpoint);await new Promise((ok,no)=>{ws.onopen=ok;ws.onerror=no;});
    let n=0;const pending=new Map(),errors=[];
    ws.onmessage=e=>{const r=JSON.parse(e.data);if(r.id){const p=pending.get(r.id);pending.delete(r.id);r.error?p[1](new Error(JSON.stringify(r.error))):p[0](r.result);}else if(r.method==='Runtime.exceptionThrown')errors.push(r.params.exceptionDetails.exception?.description);};
    const send=(method,params={},sessionId)=>new Promise((ok,no)=>{const id=++n;pending.set(id,[ok,no]);ws.send(JSON.stringify({id,method,params,sessionId}));});
    const {targetId}=await send('Target.createTarget',{url:'about:blank'});
    const {sessionId}=await send('Target.attachToTarget',{targetId,flatten:true});
    const run=async x=>{const r=await send('Runtime.evaluate',{expression:x,returnByValue:true},sessionId);if(r.exceptionDetails)throw new Error(r.exceptionDetails.exception.description);return r.result.value;};
    const wait=ms=>new Promise(r=>setTimeout(r,ms));
    const size=(width,height,deviceScaleFactor=1,mobile=false)=>send('Emulation.setDeviceMetricsOverride',{width,height,deviceScaleFactor,mobile},sessionId);
    await send('Runtime.enable',{},sessionId);await send('Page.enable',{},sessionId);await size(1920,1080);
    const open=async()=>{await send('Page.navigate',{url:origin+'/tv?screen=1'},sessionId);for(let i=0;i<80&&await run("typeof TriviaReceiver").catch(()=>'undefined')==='undefined';i++)await wait(100);// As display.js leaves it once connected, so the "waiting for the host" notice stays away.
      await run("const c=document.getElementById('connection');c.textContent='Connecté à la partie sur le réseau local';c.className='';window.draw=TriviaReceiver.makeRenderer(document);1").catch(async e=>{const info=await run('document.readyState+" "+location.href+" "+document.scripts.length+" "+typeof TriviaReceiver+" "+document.body.innerHTML.length').catch(x=>String(x));throw new Error(e.message+' | page errors: '+errors.join(' || ')+' | '+info)});};
    const show=async(s,ms=700)=>{await run('draw('+JSON.stringify(s)+');1');await wait(ms);};
    let shots=0;
    const shot=async name=>{const png=await send('Page.captureScreenshot',{format:'png'},sessionId);fs.writeFileSync(path.join(output,name+'.png'),Buffer.from(png.data,'base64'));shots++;};
    const names=['Les étoiles','Les voyageurs','Les érudits','Les explorateurs','Les noctambules','Team Baguette','Les cinéphiles','Les retardataires','Les inséparables','Quiz en folie','Les hiboux','Dream Team'];
    const teams=(count,gain)=>names.slice(0,count).map((name,i)=>({name,score:[45,30,15,15,40,25,10,5,20,0,35,50][i]+(gain?[15,0,15,-5,0,15,0,15,0,15,0,0][i]:0),connected:true,colorIndex:i}));
    const base=(count,q,extra={})=>({type:'state',version:1,roomId:'r',phase:'QUESTION_ACTIVE',category:'Géographie - Capitales',categories:[],categoryQuestionTypes:[],categoryQuestionCount:8,round:3,totalRounds:10,flip:0,secondsPerFlip:15,secondsRemaining:12,points:12,answerTimeSeconds:10,teams:teams(count),question:q,wagerResults:[],clueCount:0,...extra});
    const long='Parti de Séville en 1519 avec cinq navires, quel navigateur a lancé la première expédition qui fit le tour du monde, sans toutefois en voir lui-même la fin, après avoir franchi le détroit qui porte désormais son nom ?';
    const cases={
      mc:{q:{prompt:'Quelle est la capitale de l’Australie ?',options:['Sydney','Canberra','Melbourne','Perth']},r:{answer:'Canberra',correctOptionIndex:1}},
      long:{q:{prompt:long,options:['Christophe Colomb, au service de la couronne d’Espagne','Vasco de Gama, au service du roi du Portugal','Fernand de Magellan, au service de Charles Quint','Amerigo Vespucci, au service des Médicis']},r:{answer:'x',correctOptionIndex:2}},
      open:{q:{prompt:'Dans quel film entend-on la réplique « Vous êtes sur la bonne voie, mais vous n’avez pas pris le bon train » ?',options:[]},r:{answer:'Le Père Noël est une ordure'}},
      openlong:{q:{prompt:long+' '+long,options:[]},r:{answer:'Le château de Chenonceau, dont la galerie traverse le Cher, avec ses jardins et ses collections historiques.'}},
      map:{q:{prompt:'Quel repère indique le Zimbabwe ?',imageUrl:origin+'/map.svg',options:[],mapTarget:{type:'x.CenterRadius',xRatio:848/1312,yRatio:942/1199,maxDistanceRatio:.045}},r:{answer:'C — Zimbabwe'}},
      picmc:{q:{prompt:'Quel continent est représenté ?',imageUrl:origin+'/map.svg',options:['L’Asie','L’Afrique','L’Europe','L’Océanie']},r:{answer:'L’Afrique',correctOptionIndex:1}},
      hidden:{q:{prompt:'Quel continent se cache ici ?',imageUrl:origin+'/map.svg',options:[],imageRevealMode:'PIXELATE',imageRevealSteps:5,imageRevealStep:1,answerMode:'BUZZER'},r:{answer:'L’Afrique'}},
      clues:{q:{prompt:'Qui suis-je ?\n\n1. Je suis née à Varsovie en 1867\n2. J’ai étudié à la Sorbonne',options:[]},r:{answer:'Marie Curie',prompt:'Qui suis-je ?'},extra:{clueCount:4}},
      chrono:{q:{prompt:'Du plus ancien au plus récent ?\n• Fondation de Québec\n• Premier voyage de Cartier\n• Arrivée de Cabot\n• Traité de Paris\n• Bataille des plaines d’Abraham',options:[]},r:{answer:'Cabot → Cartier → Québec → Bataille d’Abraham → Traité de Paris',prompt:'Chronologie'}}
    };
    const rects=`(()=>[...document.querySelectorAll('header,.question-details h1,.options li,.team,.team-name,.score,.rank,.visual,.clue-text,.answer-slot')].map(e=>{const r=e.getBoundingClientRect();return [e.tagName,r.left,r.top,r.width,r.height].map(v=>typeof v==='number'?Math.round(v):v).join(' ')}))()`;
    const collide=`(()=>{const out=[],limit=document.getElementById('scores').getBoundingClientRect().top+1;
      for(const e of document.querySelectorAll('.question-details h1,.options li,.answer-text:not(:empty),.visual,.chronology-line,.clue-text,.said')){if(!e.getClientRects().length||getComputedStyle(e).visibility==='hidden')continue;const r=e.getBoundingClientRect();if(r.bottom>limit)out.push(e.className+' hits strip '+Math.round(r.bottom));if(r.left<-1||r.right>1921||r.top<-1)out.push(e.className+' off stage');}
      for(const e of document.querySelectorAll('.clue-text,.chronology-line,.team-name'))if(e.scrollHeight>e.clientHeight+1)out.push(e.className+' clipped '+e.textContent.slice(0,20));
      for(const t of document.querySelectorAll('.team')){const g=t.querySelector('.gain');if(g&&g.getBoundingClientRect().right>t.getBoundingClientRect().right+1)out.push('gain overflow')}
      return [...new Set(out)].join('; ')})()`;
    const problems=[];let pairs=0;
    for(const [name,c] of Object.entries(cases).filter(([name])=>wanted(name)))for(const count of [2,4,8,12]){
      await open();
      const q={id:name,answer:null,...c.q};
      await show(base(count,q,c.extra),900);
      const before=await run(rects);let f=await run(collide);if(f)problems.push(name+' '+count+' question: '+f);
      if(count===4)await shot(name+'-q');
      await show(base(count,{...q,...c.r},{...c.extra,phase:'REVEAL_ANSWER',teams:teams(count,true)}),name==='chrono'?1700:1100);
      const after=await run(rects);f=await run(collide);if(f)problems.push(name+' '+count+' reveal: '+f);
      if(count===4||count===12&&name==='mc')await shot(name+'-r'+(count===12?'12':''));
      pairs++;
      const moved=before.filter((v,i)=>v!==after[i]);
      if(before.length!==after.length||moved.length)problems.push(name+' '+count+' MOVED '+before.length+'/'+after.length+' '+moved.slice(0,3).map(v=>v+' -> '+after[before.indexOf(v)]).join(' | '));
    }
    // Answering sequence.
    for(const count of wanted('floor')?[4,8]:[]){
      await open();const q={id:'floor',answer:null,...cases.open.q},got=[];
      const floorRects=`(()=>[...document.querySelectorAll('header,.floor-question,.drain,.floor-reply,.team,.team-name,.score,.rank')].map(e=>{const r=e.getBoundingClientRect();return [e.tagName,r.left,r.top,r.width,r.height].map(v=>typeof v==='number'?Math.round(v):v).join(' ')}))()`;
      await show(base(count,q));
      await show(base(count,q,{answeringTeam:names[1],answerSecondsRemaining:10}),600);
      await show(base(count,q,{answeringTeam:names[1],answerSecondsRemaining:6}),1400);got.push(await run(floorRects));if(count===4)await shot('floor-wait');
      const review={phase:'ANSWER_REVIEW',answeringTeam:names[1],submittedAnswer:'Le Père Noël est une ordure'};
      await show(base(count,q,review));got.push(await run(floorRects));if(count===4)await shot('floor-shown');
      const scored=teams(count);scored[1].score+=15;
      await show(base(count,q,{...review,submittedAnswerResult:true,teams:scored.map((t,i)=>i===1?{...t,answerResult:true}:t)}));got.push(await run(floorRects));if(count===4)await shot('floor-ok');
      let f=await run(collide);if(f)problems.push('floor '+count+': '+f);
      if(!got.every(g=>g.join()===got[0].join()))problems.push('floor '+count+' MOVED '+got[0].filter((v,i)=>v!==got[2][i]).slice(0,4).join(' | '));
    }
    // Ronde Délégation: the team on the floor with its note, then the outcome line at the reveal.
    if(wanted('delegation')){
      await open();const q={id:'deleg',answer:null,...cases.mc.q};
      const gold={special:true,specialKind:'DELEGATION',category:'Ronde Délégation',pot:30,points:40};
      await show(base(4,q,{...gold,answeringTeam:names[1],answerSecondsRemaining:8,answerTimeSeconds:10,floorNote:'Choisit un délégué ou répond seule · enjeu +40'}),700);await shot('delegation-choose');
      await show(base(4,q,{...gold,answeringTeam:names[2],answerSecondsRemaining:25,answerTimeSeconds:30,floorNote:'Délégué par '+names[1]+' · +20 / −40'}),700);await shot('delegation-answer');
      const rv=teams(4);
      await show(base(4,{...q,answer:'B',correctOptionIndex:1},{...gold,phase:'REVEAL_ANSWER',teams:rv,specialNote:'Bonne réponse · '+names[1]+' +40 · '+names[2]+' +20 · cagnotte vidée'}),700);await shot('delegation-reveal');
      const f=await run(collide);if(f)problems.push('delegation: '+f);
    }
    const others={
      lobby:base(4,null,{phase:'LOBBY',joinUrl:'http://192.168.1.5:8080/play',joinQrUrl:'data:image/svg+xml;base64,'+Buffer.from(map).toString('base64')}),
      lobbyvoted:base(12,null,{phase:'LOBBY',joinUrl:'http://192.168.1.5:8080/play',joinQrUrl:'data:image/svg+xml;base64,'+Buffer.from(map).toString('base64'),
        subjectVote:{candidates:[],selected:['Géographie du monde','Histoire de France','Cinéma des années 80'],totals:{},round:1,slots:3,hostTieBreak:false,completed:true,ballots:12}}),
      intro:base(4,null,{phase:'CATEGORY_INTRO',category:'Architecture — Monuments et sites célèbres — Qui suis-je ?',pictureReveal:true,categoryQuestionTypes:['Qui suis-je ?'],categoryAnswerMode:'BUZZER'}),
      wager:base(4,null,{phase:'WAGER_OPEN'}),
      wagers:base(8,null,{phase:'WAGER_RESULTS',wagerResults:teams(8).map((t,i)=>({teamName:t.name,amount:15,correct:i%2===0,delta:i%2===0?15:-15}))}),
      select:base(4,null,{phase:'CATEGORY_SELECT',picker:'Les étoiles',categories:['Histoire de France','Cinéma des années 80','Géographie','Sciences et techniques','Musique','Sports']}),
      vote:base(4,null,{phase:'SUBJECT_VOTING',subjectVote:{candidates:['Arts','Musique','Histoire','Cinéma','Sport','Nature','Sciences','Cuisine','Jeux vidéo'],selected:[],totals:{Arts:2,Musique:1,Histoire:0,Cinéma:3,Sport:0,Nature:1,Sciences:0,Cuisine:0,'Jeux vidéo':0},round:1,slots:3,hostTieBreak:false,completed:false,ballots:4}}),
      final:base(8,null,{phase:'GAME_ENDED'}),
      introlong:base(4,null,{phase:'CATEGORY_INTRO',category:'Géographie — Villes célèbres et monuments remarquables du patrimoine mondial de l’humanité — Europe centrale et orientale',categoryQuestionTypes:['Carte — choix multiples','Choix multiples avec mise'],categoryAnswerMode:'SIMULTANEOUS'}),
      finaltie:base(4,null,{phase:'GAME_ENDED',teams:teams(4).map((t,i)=>({...t,score:i<2?45:20}))}),
      finalnone:base(4,null,{phase:'GAME_ENDED',teams:teams(4).map(t=>({...t,score:0}))}),
      final16:base(4,null,{phase:'GAME_ENDED',teams:[...teams(12),...teams(4).map((t,i)=>({...t,name:'Autre '+i,colorIndex:12+i}))]}),
      finalname:base(4,null,{phase:'GAME_ENDED',teams:teams(3).map((t,i)=>i?t:{...t,name:'Les incroyables explorateurs du dimanche après-midi',score:90})}),
      potfull:base(4,{id:'pf',prompt:'Quelle est la capitale de l’Australie ?',options:['Sydney','Canberra','Melbourne','Perth'],answer:null},{pot:15,potPending:10}),
      reading:base(4,{id:'read',prompt:cases.chrono.q.prompt,options:[],answer:null},{questionReading:true,playersReadyReading:true,readyCount:1,connectedCount:4}),
      hostlesslobby:base(4,null,{phase:'LOBBY',hostless:true,teamSlots:6,joinUrl:'http://192.168.1.5:8080/play',joinQrUrl:'data:image/svg+xml;base64,'+Buffer.from(map).toString('base64'),teams:teams(4).map((t,i)=>({...t,ready:i<2}))}),
      hostlessvote:base(4,{id:'hv',prompt:'Quelle est la capitale de la France ?',options:[],answer:'Paris',imageUrl:null},{phase:'REVEAL_ANSWER',hostless:true,teamSlots:4,readyCount:1,connectedCount:4,
        contestText:'Vote : « Pariss » de Les étoiles — accepter ? (1/3)',teams:teams(4).map((t,i)=>({...t,typed:i===0?'Pariss':i===1?'Paris':'Londres',answerResult:i===1,vote:i===2?true:i===3?false:null,ready:i===1,wager:i<3?20:null,wagerDelta:i===1?20:i===0?-20:null,wagerApplied:i===1?20:i===0?-20:0,potShare:i===1?10:0,attempts:i===0?[{text:'Lyon',correct:false},{text:'Pariss',correct:false}]:i===1?[{text:'Paris',correct:true}]:[{text:'Londres',correct:false}]}))}),
      hostlessmany:base(12,{id:'hm',prompt:'Quelle est la capitale de la France ?',options:[],answer:'Paris',imageUrl:null},{phase:'REVEAL_ANSWER',hostless:true,teamSlots:12,pausedBy:'Les étoiles',
        teams:teams(12).map((t,i)=>({...t,typed:i%2?'Paris':'Pariss',vote:i%3===0?true:null,quit:i===5}))})
    };
    for(const [name,s] of Object.entries(others).filter(([name])=>wanted(name))){
      await open();await show(s,name.startsWith('final')?3800:900);await shot(name);
      const f=await run(`(()=>{const sc=document.getElementById('scene');if(sc.className==='question-scene')return '';const strip=document.getElementById('scores'),limit=getComputedStyle(strip).display==='none'?1080:strip.getBoundingClientRect().top+1;return [...sc.children].filter(e=>{const r=e.getBoundingClientRect();return r.bottom>limit||r.top<0}).map(e=>(e.className||e.tagName)+' overflows').join('; ')})()`);
      if(f)problems.push(name+': '+f);
    }
    // Scaled display, as on a 720p Cast receiver.
    if(wanted('scaled720')){await size(1280,720);await open();await show(base(4,{id:'s',answer:null,...cases.mc.q}));await shot('scaled720');}
    // TV browsers behave like mobile ones: unscaled content widens their innerWidth.
    if(wanted('tvdevice')){
      await size(960,540,2,true);await open();await show(others.lobby);await shot('tvdevice');
      const box=await run("(()=>{const r=document.getElementById('stage').getBoundingClientRect();return [r.left,r.top,r.right,r.bottom].map(Math.round).join()})()");
      if(box!=='0,0,960,540')problems.push('tvdevice: stage does not fit the screen: '+box);
    }
    if(!shots)problems.push('no screen matches: '+filters.join(' '));
    console.log(shots+' screenshots in '+output);
    console.log(pairs+' question/reveal pairs; '+problems.length+' problems');if(problems.length)console.log(problems.join('\n'));
    console.log('script errors: '+(errors.join('\n')||'none'));
    if(problems.length||errors.length)process.exitCode=1;
    await send('Browser.close');
  }catch(e){console.error(e);process.exitCode=1;}finally{
    ws?.close();chrome?.kill();server.close();
    try{fs.rmSync(profile,{recursive:true,force:true,maxRetries:5,retryDelay:200});}catch{}
  }
});
