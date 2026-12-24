/* DJ controls and narration reuse the native music queue; speech is never a music item. */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  async function beforeMusic(voice,music,valid){try{await voice();}catch(_){}if(valid())await music();}
  function readyBlock(state){if(!state?.active)return null;if(state.buffered)return(state.blocks||[]).find(b=>b.id===state.startBlock&&b.ready!==false)||null;return state.progress?.complete&&!state.progress.failed?(state.blocks||[]).filter(b=>b.ready!==false).at(-1)||null:null;}
  function nextBlock(state,alternative=false){if(!state?.active)return null;if(alternative){const id=state?.buffer?.alternatives?.[0];const b=state?.blocks?.find(b=>b.id===id&&b.ready!==false);if(b)return b;}return readyBlock(state);}
  function blockGroups(state){const all=state?.blocks||[],current=all.filter(b=>b.id===state.currentBlock),ready=all.filter(b=>!b.consumed&&b.id!==state.currentBlock&&b.ready!==false).sort((a,b)=>(a.id===state.startBlock?-2:a.variant==='alternative'?1:0)-(b.id===state.startBlock?-2:b.variant==='alternative'?1:0));return{current,ready,history:all.filter(b=>!current.includes(b)&&!ready.includes(b)).slice().reverse()};}
  function incomingId(src){try{const u=new URL(src,'https://piterfy.invalid');return u.searchParams.get('mediaId')||u.searchParams.get('id')||'';}catch(_){return '';}}
  if(typeof module==='object'&&module.exports){module.exports={beforeMusic,readyBlock,nextBlock,blockGroups,incomingId};return;}
  if(window.PiterfyDJ)return;
  let dialog,mode='dj',states={},account=localStorage.getItem('username')||'',busy=false,clip=null,clipUrl='',narrating=false,lastRefill=0,wantStart='',speechGeneration=0;
  let pendingPlayback=null,skipIntro=null,settleIntro=null;
  let armedSession=sessionStorage.getItem('pf-dj-armed:'+account)||'',hookedPending=null,manualDiscover=[],bypassPlay=0,pausedDJ=null;
  const hooked=new WeakSet();
  const voices=new Map();let preloadBusy=false,warmed='',lastPreload='';
  function clearPreload(){voices.clear();lastPreload='';warmed='';}
  async function preload(){
    if(preloadBusy||current()?.remote||navigator.connection?.saveData||navigator.connection?.type==='cellular')return;
    preloadBusy=true;const user=account;
    try{
      const blocks=Object.values(states).flatMap(s=>(s.blocks||[]).filter(b=>b.id===s.startBlock||s.buffer?.alternatives?.includes(b.id)||b.id===s.currentBlock).map(b=>({s,b})));
      const tracks=blocks.flatMap(({b})=>b.tracks).slice(0,20),key=tracks.map(t=>t.id).join();
      if(key!==lastPreload){await window.PiterfyLibrary.prefetch(tracks);if(user===account)lastPreload=key;}
      const candidates=[...blocks.map(({s,b})=>({s,a:b})),...blocks.flatMap(({s,b})=>(b.announcements||[]).map(a=>({s,a})))].filter(({a})=>a.voiceKey&&!a.announced).map(({s,a})=>({mode:s.mode,key:a.voiceKey}));
      for(const item of candidates.slice(0,8)){
        if(user!==account||current()?.remote)break;
        if(voices.has(item.key))continue;
        const data=await request({action:'audio',...item});
        if(user!==account)break;
        if(data.audio.length<3*1024*1024)voices.set(item.key,data);
        while([...voices.values()].reduce((n,d)=>n+d.audio.length,0)>8*1024*1024)voices.delete(voices.keys().next().value);
      }
    }catch(_){}finally{preloadBusy=false;}
  }
  function arm(state){manualDiscover=[];armedSession=state.id;sessionStorage.setItem('pf-dj-armed:'+account,armedSession);}
  function disarm(){manualDiscover=[];armedSession='';sessionStorage.removeItem('pf-dj-armed:'+account);}
  function introduction(state,block,index){return index===0?block:block.announcements?.find(a=>a.track===block.tracks[index]?.id);}
  function selected(song=current()){
    for(const state of Object.values(states))if(state.active&&(state.id===armedSession||song?.remote))for(const block of state.blocks||[]){const index=block.tracks.findIndex(t=>t.id===song?.id);if(index>=0)return{state,block,index};}
    return null;
  }
  function sourceLabel(){const s=selected();return s?(s.state.mode==='dj'?'DJ':tr('Odkrywaj', 'Discover')):manualDiscover.includes(current()?.id)?tr('Odkrywaj', 'Discover'):'';}
  async function queueMusic(block,index){bypassPlay++;try{await window.PiterfyLibrary.play(block.tracks,index,0,true);}finally{bypassPlay--;}}
  function pauseNarration(){
    if(!pendingPlayback)return false;
    const chosen=selected();if(chosen)pausedDJ={...chosen,oldId:incomingId(element()?.getAttribute('src')||element()?.src||'')};
    stopVoice();element()?.pause();render();return true;
  }
  const element=()=>document.querySelector('audio.music-player-audio');
  const current=()=>window.PiterfyPlayback?.current();
  const messages={queued:tr('Przygotowuję następny blok…', 'Preparing the next block…'),downloading:tr('Szukam i pobieram nowe utwory…', 'Finding and downloading new songs…'),
    ready:tr('Kolejny blok gotowy', 'The next block is ready'),no_new_tracks:tr('Nowe utwory jeszcze niedostępne. Możesz wybrać gotowy blok.', 'New songs are not available yet. You can choose a ready block.'),
    temporarily_unavailable:tr('Pobieranie chwilowo niedostępne. Możesz słuchać gotowych bloków.', 'Downloads are temporarily unavailable. You can play the ready blocks.'),hourly_limit:tr('Wykorzystano limit pobierania na tę godzinę.', 'The download limit for this hour has been used up.')};
  async function request(body){
    const user=localStorage.getItem('username');
    const response=await fetch('/piterfy-api/connect/dj',{method:'POST',headers:{'Content-Type':'application/json',
      'X-ND-Authorization':'Bearer '+localStorage.getItem('token')},body:JSON.stringify({...body,device:window.PiterfyPlayback?.deviceId?.()}),signal:AbortSignal.timeout(12000)});
    if(user!==localStorage.getItem('username'))throw Error(tr('Zmieniono konto', 'The account has changed'));
    if(!response.ok)throw Error(response.status===409?tr('Przenieś odtwarzanie na to urządzenie.', 'Move playback to this device.'):tr('DJ jest chwilowo niedostępny. Spróbuj ponownie.', 'DJ is temporarily unavailable. Try again.'));
    const result=await response.json();
    if(result.mode&&result.blocks&&states[result.mode]?.revision>result.revision)return states[result.mode];
    if(body.action==='list')for(const kind of ['dj','discover'])if(states[kind]?.revision>result[kind]?.revision)result[kind]=states[kind];
    return result;
  }
  function button(parent,label,handler,needsNet=false){const b=document.createElement('button');b.className='pf-library-button';b.textContent=label;b.type='button';if(needsNet)b.setAttribute('data-pf-needs-net','');b.onclick=async()=>{if(b.disabled)return;b.disabled=true;try{await handler();}catch(e){status(e.message);}finally{b.disabled=b.dataset.djSkip?!skipIntro:false;}};for(const kind of ['keydown','keyup'])b.addEventListener(kind,event=>{if(event.key===' '||event.key==='Enter')event.stopPropagation();});parent.append(b);return b;}
  function status(text){const s=dialog?.querySelector('[role=status]');if(s&&s.textContent!==text)s.textContent=text;}
  function transportLabel(){const s=selected();return s?.state.mode===mode&&(pendingPlayback||current()?.playing)?tr('Wstrzymaj', 'Pause'):tr('Uruchom', 'Start');}
  function stopVoice(){speechGeneration++;settleIntro?.();settleIntro=null;if(clip){clip.pause();clip.removeAttribute('src');clip.load();clip=null;}if(clipUrl)URL.revokeObjectURL(clipUrl);clipUrl='';narrating=false;pendingPlayback=null;skipIntro=null;}
  async function prepare(kind,seeds){
    const valid=seeds.filter(s=>s.artist&&!(window.PiterfyMediaKinds?.isPodcast(s)||/podcast/i.test(s.genre||''))).slice(0,6);
    if(!valid.length)throw Error(tr('Wybierz najpierw muzykę, od której zaczniemy.', 'Choose some music to start from first.'));
    const state=await request({action:'start',mode:kind,seeds:valid.map(s=>({id:s.id,artist:s.artist,title:s.title,genre:s.genre||''})),
      exploration:dialog?.open&&mode===kind?Number(dialog.querySelector('input[type=range]').value):window.PiterfyLibrary.exploration()});
    states[kind]=state;return state;
  }
  async function playBlock(state,block,index=0,resume=null){
    if(current()?.remote)throw Error(tr('Najpierw wybierz „Przenieś tutaj” w Connect.', 'Choose “Move here” in Connect first.'));
    if(block.ready===false)throw Error(tr('Ten blok jeszcze się przygotowuje.', 'This block is still being prepared.'));
    if(state.buffered&&!resume){state=await request({action:'select',mode:state.mode,session:state.id,block:block.id});states[state.mode]=state;}
    pausedDJ=null;arm(state);const announcement=introduction(state,block,index);
    stopVoice();window.PiterfyCrossfade?.cancel();element()?.pause();
    if(!state.active||!state.voice||!announcement?.voiceKey||announcement.announced)return resume?resume():queueMusic(block,index);
    const volume=element()?.volume??1,guard=speechGeneration;
    // Connect sees the intended queue during the introduction, although no music has started.
    pendingPlayback={items:block.tracks.map(s=>({id:s.id,title:s.title||'',artist:s.artist||'',album:s.album||'',albumId:s.albumId||'',artistId:s.artistId||'',cover:s.coverArt||s.id,suffix:s.suffix||'',duration:Number(s.duration)||0,bitrate:Number(s.bitRate)||0})),index,position:0,playing:true,volume,repeat:0,shuffle:false,speed:1};
    const startMusic=async()=>{
      if(guard!==speechGeneration)return;
      if(current()?.remote){stopVoice();return;}
      stopVoice();await (resume?resume():queueMusic(block,index));render();
    };
    skipIntro=startMusic;render();
    const voice=async()=>{
      const claimed=await request({action:'claim',mode:state.mode,block:block.id,track:block.tracks[index].id});
      if(guard!==speechGeneration)return;
      announcement.announced=true;
      if(!claimed.speak)return;
      const data=voices.get(claimed.voiceKey)||await request({action:'audio',mode:state.mode,key:claimed.voiceKey});
      if(guard!==speechGeneration||current()?.remote)return;
      const bytes=Uint8Array.from(atob(data.audio),c=>c.charCodeAt(0));
      clipUrl=URL.createObjectURL(new Blob([bytes],{type:'audio/wav'}));clip=new Audio(clipUrl);clip.volume=volume;
      await new Promise((resolve,reject)=>{
        settleIntro=resolve;clip.onended=resolve;clip.onerror=reject;
        narrating=true;render();clip.play().catch(reject);
      });
    };
    await beforeMusic(voice,startMusic,()=>guard===speechGeneration&&!current()?.remote);
  }
  function render(){
    if(!dialog?.open)return;const state=states[mode];
    const launch=dialog.querySelector('[data-dj-start]');if(launch)launch.textContent=transportLabel();
    status(pendingPlayback?(narrating?tr('DJ zapowiada kolejny utwór…', 'DJ is introducing the next song…'):tr('Przygotowuję zapowiedź…', 'Preparing the introduction…')):state?.active?(messages[state.status]||tr('Sesja gotowa', 'Session ready')):tr('Uruchom sesję. Nowe utwory pobiorę niezależnie od codziennego Odkrywaj.', 'Start a session. New songs are downloaded separately from the daily Discover.'));
    if(state?.buffer&&!pendingPlayback)status(tr(`Gotowe bloki: ${state.buffer.ready}/2 · inne klimaty: ${state.buffer.alternatives.length}. ${state.buffer.ready?'Możesz uruchomić odsłuch.':'Przygotowuję muzykę z biblioteki…'}`, `Blocks ready: ${state.buffer.ready}/2 · other moods: ${state.buffer.alternatives.length}. ${state.buffer.ready?'You can start playback.':'Preparing music from your library…'}`));
    const talk=dialog.querySelector('[data-dj-talk]');if(talk&&document.activeElement!==talk)talk.value=state?.talkLevel||'radio';
    const voiceButton=dialog.querySelector('[data-dj-voice]');if(voiceButton){voiceButton.textContent=state?.voice?tr('Głos DJ-a: włączony', 'DJ voice: on'):tr('Głos DJ-a: wyłączony', 'DJ voice: off');voiceButton.setAttribute('aria-pressed',String(!!state?.voice));}
    dialog.querySelector('.pf-dj-avatar')?.classList.toggle('is-active',!!pendingPlayback||!!current()?.playing&&!!state?.active);
    const skip=dialog.querySelector('[data-dj-skip]');if(skip){skip.disabled=!skipIntro;skip.hidden=!skipIntro;}
    const progress=dialog.querySelector('.pf-dj-progress');
    if(progress){const p=state?.progress||{},value=Math.max(0,Math.min(100,p.percent||0)),unknown=['queued','matching','searching'].includes(p.stage)||!p.stage;
      progress.classList.toggle('is-indeterminate',unknown);progress.setAttribute('aria-valuenow',String(value));progress.querySelector('i').style.width=value+'%';
      const stages={queued:tr('Oczekiwanie', 'Waiting'),matching:tr('Dobieranie muzyki', 'Choosing music'),searching:tr('Wyszukiwanie plików', 'Searching for files'),downloading:tr('Pobieranie', 'Downloading'),importing:tr('Import do biblioteki', 'Importing to the library'),voice:tr('Przygotowanie zapowiedzi', 'Preparing the introduction'),ready:tr('Cały blok gotowy', 'The whole block is ready'),unavailable:tr('Przygotowanie niedostępne', 'Preparation unavailable')};
      progress.querySelector('span').textContent=(stages[p.stage]||tr('Kliknij Uruchom, aby przygotować blok', 'Click Start to prepare a block'))+(p.total?' · '+p.completed+'/'+p.total:'');
      progress.setAttribute('aria-valuetext',progress.querySelector('span').textContent);
      if(unknown)progress.removeAttribute('aria-valuenow');
      if(state?.buffer?.ready){const count=state.buffer.ready;progress.classList.remove('is-indeterminate');progress.setAttribute('aria-valuenow',String(Math.min(100,count*50)));progress.querySelector('i').style.width=Math.min(100,count*50)+'%';progress.querySelector('span').textContent=tr(`Zapas gotowych bloków · ${count}/2`, `Blocks in reserve · ${count}/2`);progress.setAttribute('aria-valuetext',progress.querySelector('span').textContent);}
      if(p.complete&&p.failed&&!state?.buffer?.ready)status(tr('Nowe pliki jeszcze niedostępne. Przygotowuję blok z biblioteki.', 'New files are not available yet. Preparing a block from your library.'));}
    for(const key of ['summaryEmail','summaryTelegram']){const b=dialog.querySelector(`[data-dj-setting="${key}"]`);if(b){b.textContent=(key==='summaryEmail'?tr('Podsumowania e-mail: ', 'Email summaries: '):tr('Podsumowania Telegram: ', 'Telegram summaries: '))+(state?.[key]===false?tr('wyłączone', 'off'):tr('włączone', 'on'));b.setAttribute('aria-pressed',String(state?.[key]!==false));}}
    const rows=dialog.querySelector('.pf-dj-blocks'),signature=JSON.stringify([state?.currentBlock,state?.startBlock,state?.blocks]);
    if(rows.dataset.signature===signature||rows.contains(document.activeElement))return;
    const expanded=new Set([...rows.querySelectorAll('details[open]')].map(e=>e.dataset.key));rows.replaceChildren();rows.dataset.signature=signature;
    const groups=blockGroups(state);
    function card(block,parent,label,rate){
      const section=document.createElement('section');section.className='pf-library-song pf-dj-card';parent.append(section);
      const eyebrow=document.createElement('small');eyebrow.className='pf-dj-eyebrow';eyebrow.textContent=label+' · '+tr(block.tracks.length+' utworów', block.tracks.length+(block.tracks.length===1?' song':' songs'));section.append(eyebrow);
      const title=document.createElement('h3');title.textContent=block.title;section.append(title);
      const artists=document.createElement('p');artists.className='pf-library-muted';artists.textContent=[...new Set(block.tracks.map(t=>t.artist))].slice(0,3).join(' · ');section.append(artists);
      const tracks=document.createElement('details');tracks.dataset.key=block.id;tracks.open=expanded.has(block.id);const summary=document.createElement('summary');summary.textContent=tr('Zobacz utwory', 'Show songs');tracks.append(summary);section.append(tracks);
      const list=document.createElement('ol');list.className='pf-dj-tracklist';tracks.append(list);
      for(const t of block.tracks){const item=document.createElement('li'),name=document.createElement('strong'),artist=document.createElement('span');name.textContent=t.title;artist.textContent=t.artist;item.append(name,artist);list.append(item);}
      if(block.text){const text=document.createElement('p');text.className='pf-library-muted';text.textContent=block.text;tracks.append(text);}
      const actions=document.createElement('div');actions.className='pf-library-actions';section.append(actions);
      button(actions,tr('Odtwórz gotowy blok', 'Play this block'),()=>playBlock(state,block)).disabled=block.ready===false;
      if(rate)for(const [text,vote] of [[tr('Blok OK', 'Good block'),1],[tr('Nie mój klimat', 'Not my mood'),-1]])button(actions,text,async()=>{await request({action:'block-feedback',mode:state.mode,block:block.id,vote});status(tr('Zapisano ocenę bloku.', 'Block rating saved.'));});
    }
    for(const b of groups.current)card(b,rows,tr('Bieżący blok', 'Current block'),true);
    for(const b of groups.ready)card(b,rows,b.variant==='alternative'?tr('Inny klimat', 'Another mood'):tr('Gotowy blok', 'Ready block'));
    if(groups.history.length){const history=document.createElement('details');history.className='pf-dj-history';history.dataset.key='history';history.open=expanded.has('history');const summary=document.createElement('summary');summary.textContent=tr(`Historia bloków (${groups.history.length})`, `Block history (${groups.history.length})`);history.append(summary);rows.append(history);for(const b of groups.history)card(b,history,tr('Poprzedni blok', 'Previous block'),true);}
    if(!state?.blocks?.length){const empty=document.createElement('p');empty.className='pf-library-muted';empty.textContent=tr('Przygotowuję Twoje propozycje. Możesz już kliknąć Uruchom — odsłuch ruszy, gdy blok będzie gotowy.', 'Preparing your suggestions. You can click Start now; playback begins when a block is ready.');rows.append(empty);}
  }
  async function open(kind='dj'){
    mode=kind;dialog?.close();dialog?.remove();dialog=document.createElement('dialog');dialog.className='pf-library-dialog pf-dj-dialog';dialog.setAttribute('aria-labelledby','pf-dj-heading');document.body.append(dialog);
    const head=document.createElement('header');head.className='pf-library-heading';const h=document.createElement('h2');h.id='pf-dj-heading';h.textContent=kind==='dj'?'Piterfy DJ':tr('Odkrywaj', 'Discover');head.append(h);button(head,tr('Zamknij', 'Close'),()=>dialog.close());dialog.append(head);
    if(kind==='dj'){const avatar=document.createElement('div');avatar.className='pf-dj-avatar';avatar.setAttribute('aria-hidden','true');const core=document.createElement('div');core.className='pf-dj-orb';for(let i=0;i<5;i++)core.append(document.createElement('i'));avatar.append(core);dialog.append(avatar);}
    const intro=document.createElement('p');intro.className='pf-dj-intro';intro.textContent=kind==='dj'?tr('Znajome brzmienia. Nowe kierunki. Twój DJ.', 'Familiar sounds. New directions. Your DJ.'):tr('Nowa muzyka, gotowa do słuchania.', 'New music, ready to play.');dialog.append(intro);
    const settings=document.createElement('details');settings.className='pf-dj-settings';const settingsTitle=document.createElement('summary');settingsTitle.textContent=tr('Ustawienia audycji', 'Session settings');settings.append(settingsTitle);
    const progress=document.createElement('div');progress.className='pf-dj-progress';progress.setAttribute('role','progressbar');progress.setAttribute('aria-label',tr('Przygotowanie całego bloku', 'Preparing the whole block'));progress.setAttribute('aria-valuemin','0');progress.setAttribute('aria-valuemax','100');progress.append(document.createElement('i'),document.createElement('span'));dialog.append(progress);
    const label=document.createElement('label');label.textContent=tr('Eksperymentowanie', 'Exploration');const slider=document.createElement('input');slider.type='range';slider.min=0;slider.max=100;slider.step=5;slider.value=states[kind]?.exploration??window.PiterfyLibrary.exploration();slider.setAttribute('aria-label',tr('Eksperymentowanie DJ-a', 'DJ exploration level'));label.append(slider);settings.append(label);const hint=document.createElement('p');hint.className='pf-library-muted';hint.textContent=tr('Znajome brzmienia ← → Odważne odkrycia', 'Familiar sounds ← → Bold discoveries');settings.append(hint);
    slider.onchange=()=>request({action:'settings',mode:kind,exploration:Number(slider.value)}).then(s=>{states[kind]=s;render();}).catch(e=>status(e.message));
    const actions=document.createElement('div');actions.className='pf-library-actions pf-dj-transport';dialog.append(actions);
    const primary=button(actions,tr('Uruchom', 'Start'),async()=>{
      if(pausedDJ?.state.mode===kind){const p=pausedDJ;pausedDJ=null;await queueMusic(p.block,p.index);render();return;}
      const chosen=selected();
      if(chosen?.state.mode===kind){
        if(pendingPlayback){pauseNarration();render();return;}
        if(current()?.playing){window.PiterfyPlayback.control('pause');render();return;}
        await window.PiterfyPlayback.control('play');render();return;
      }
      stopVoice();element()?.pause();disarm();status(tr('Uruchamiam gotowy blok…', 'Starting the ready block…'));const state=await request({action:'start',mode:kind,exploration:Number(slider.value)});states[kind]=state;const block=readyBlock(state);if(block){wantStart='';playBlock(state,block).catch(e=>status(e.message));}else wantStart=state.id;render();
    },true);primary.dataset.djStart='true';primary.classList.add('pf-button-primary');
    button(actions,tr('Zmień klimat', 'Change the mood'),async()=>{
      const state=states[kind],song=current(),blocks=state?.blocks||[];
      if(!state?.active)throw Error(tr('Najpierw uruchom sesję DJ.', 'Start a DJ session first.'));
      const index=blocks.findIndex(b=>b.tracks.some(t=>t.id===song?.id));
      if(current()?.remote)throw Error(tr('Najpierw wybierz „Przenieś tutaj” w Connect.', 'Choose “Move here” in Connect first.'));
      const alternative=nextBlock(state,true);
      if(alternative)await playBlock(state,alternative);
      else{nextWanted={mode:kind,session:state.id,seen:blocks.map(b=>b.id)};states[kind]=await request({action:'next',mode:kind});render();status(tr('Przygotowuję inny klimat. Przejdę do niego, gdy będzie gotowy.', 'Preparing another mood. It will play when it is ready.'));}
    },true);
    if(kind==='dj')button(settings,tr('Głos DJ-a: włączony', 'DJ voice: on'),async()=>{const state=states[kind];states[kind]=await request({action:'settings',mode:kind,voice:!state?.voice});if(!states[kind].voice)await skipIntro?.();render();}).dataset.djVoice='true';
    if(kind==='dj'){
      const label=document.createElement('label');label.textContent=tr('Ile mówi DJ', 'How much the DJ talks');settings.append(label);
      const level=document.createElement('select');level.setAttribute('aria-label',tr('Ile mówi DJ', 'How much the DJ talks'));level.dataset.djTalk='true';
      for(const [value,text] of [['sparse',tr('Mało mówienia', 'Little talk')],['balanced',tr('Równowaga', 'Balanced')],['radio',tr('Audycja radiowa', 'Radio show')]]){const o=document.createElement('option');o.value=value;o.textContent=text;level.append(o);}
      level.addEventListener('change',async()=>{try{states[kind]=await request({action:'settings',mode:kind,talkLevel:level.value});render();}catch(e){status(e.message);}});settings.append(level);
    }
    button(actions,tr('Pomiń zapowiedź', 'Skip the introduction'),()=>skipIntro?.()).dataset.djSkip='true';
    {
      const feedback=document.createElement('div');feedback.className='pf-library-actions';dialog.append(feedback);
      for(const [label,vote] of [[tr('Więcej takich', 'More like this'),1],[tr('Mniej takich', 'Less like this'),-1]])button(feedback,label,async()=>{
        const song=current();if(!song||(states[kind]?.blocks||[]).every(b=>b.tracks.every(t=>t.id!==song.id)))throw Error(tr('Odtwórz najpierw utwór z tej sesji.', 'Play a song from this session first.'));
        const metadata=(states[kind]?.blocks||[]).flatMap(b=>b.tracks).find(t=>t.id===song.id)||song;
        const saved=await window.PiterfyLibrary.feedback(metadata,vote);if(!saved)return;
        states[kind]=await request({action:'invalidate',mode:kind});status(tr('Zapisano reakcję na: ', 'Reaction saved for: ')+song.title);
      });
    }
    for(const key of ['summaryEmail','summaryTelegram'])button(settings,key==='summaryEmail'?tr('Podsumowania e-mail', 'Email summaries'):tr('Podsumowania Telegram', 'Telegram summaries'),async()=>{states[kind]=await request({action:'settings',mode:kind,[key]:states[kind]?.[key]===false});render();}).dataset.djSetting=key;
    button(settings,tr('Zakończ sesję', 'End the session'),async()=>{wantStart='';nextWanted=null;disarm();if(skipIntro)await skipIntro();else stopVoice();states[kind]=await request({action:'stop',mode:kind});render();}).classList.add('pf-button-subtle');
    dialog.append(settings);
    const info=document.createElement('p');info.setAttribute('role','status');info.setAttribute('aria-live','polite');dialog.append(info);const rows=document.createElement('div');rows.className='pf-dj-blocks';dialog.append(rows);dialog.showModal();render();
    try{states[kind]=await request({action:'warm',mode:kind});slider.value=states[kind].exploration??window.PiterfyLibrary.exploration();render();}catch(e){status(e.message);}
  }
  let lastTrack='',observed=null,nextWanted=null;
  function completeObserved(){const previous=observed;observed=null;if(previous?.heard)request({action:'complete',mode:previous.mode,session:previous.session,block:previous.block}).catch(()=>{});}
  function observe(song){
    let match=null;
    for(const state of Object.values(states))if(state.active&&state.id===armedSession)for(const b of state.blocks||[])if(b.tracks.some(t=>t.id===song?.id))match={mode:state.mode,session:state.id,block:b.id,last:b.tracks.at(-1)?.id===song.id};
    if(observed&&(!match||match.block!==observed.block||match.session!==observed.session))completeObserved();
    if(match){observed=observed||{...match,heard:false};if(song?.playing&&Number(song.position)>10000)observed.heard=true;if(match.last&&element()?.ended)completeObserved();}
  }
  async function poll(){
    const identity=localStorage.getItem('username')||'';
    if(identity!==account){stopVoice();clearPreload();states={};observed=null;wantStart='';nextWanted=null;manualDiscover=[];account=identity;armedSession=sessionStorage.getItem('pf-dj-armed:'+account)||'';}
    if(!identity||busy)return;busy=true;
    try{if(warmed!==identity){for(const kind of ['dj','discover'])states[kind]=await request({action:'warm',mode:kind});warmed=identity;}else states=await request({action:'list'});if(pendingPlayback&&!states.dj?.voice)await skipIntro?.();render();preload();}
    catch(_){}finally{busy=false;}
  }
  setInterval(poll,8000);
  setInterval(()=>{if(wantStart||nextWanted)poll();},1000);
  poll();
  setInterval(()=>{
    const song=current();if(song?.remote){stopVoice();return;}
    const launch=dialog?.querySelector('[data-dj-start]');if(launch)launch.textContent=transportLabel();
    dialog?.querySelector('.pf-dj-avatar')?.classList.toggle('is-active',!!pendingPlayback||!!song?.playing&&!!states[mode]?.active);
    observe(song);
    if(nextWanted){const s=states[nextWanted.mode],b=s?.blocks?.find(b=>!nextWanted.seen.includes(b.id)&&b.ready!==false);if(!s?.active||s.id!==nextWanted.session)nextWanted=null;else if(b){nextWanted=null;playBlock(s,b).catch(e=>status(e.message));return;}}
    if(pendingPlayback){if(element()&&!element().paused)stopVoice();return;}
    for(const state of Object.values(states))if(state.active&&state.id===wantStart){const block=readyBlock(state);if(block){wantStart='';playBlock(state,block).catch(e=>status(e.message));return;}}
    if(!song)return;
    if(narrating&&element()&&!element().paused)stopVoice();
    for(const state of Object.values(states))if(state.active&&state.id===armedSession){
      const blocks=state.blocks||[], index=blocks.findIndex(b=>b.tracks.some(t=>t.id===song.id));
      if(index<0)continue;
      const block=blocks[index];
      const last=block.tracks.at(-1)?.id===song.id;
      const next=nextBlock(state);
      if(last&&element()?.ended&&next)playBlock(state,next).catch(()=>{});
      if(song.playing&&!narrating&&Date.now()-lastRefill>30000){
        lastRefill=Date.now();request({action:'refill',mode:state.mode}).then(s=>{states[state.mode]=s;}).catch(()=>{});}
    }lastTrack=song.id;
  },1000);
  window.addEventListener('pagehide',stopVoice);
  window.PiterfyDJ={open,prepare,sourceLabel,statuses:()=>Object.values(states).map(s=>({mode:s.mode,progress:s.progress,buffer:s.buffer})),refreshBuffer:async mode=>{states[mode]=await request({action:"warm",mode});return states[mode];},pauseNarration,markDiscovery:songs=>{disarm();manualDiscover=songs.map(s=>s.id);},isNarrating:()=>narrating||!!pendingPlayback,pendingPlayback:()=>pendingPlayback,cancelNarration:()=>{pausedDJ=null;stopVoice();},canCrossfade:()=>!selected()?.state.voice};
  document.addEventListener('click',event=>{
    if(!event.target?.closest?.('.music-player-panel .play-btn'))return;
    if(pendingPlayback){event.preventDefault();event.stopImmediatePropagation();pauseNarration();}
    else if(pausedDJ){event.preventDefault();event.stopImmediatePropagation();const p=pausedDJ;pausedDJ=null;queueMusic(p.block,p.index).catch(e=>status(e.message));}
  },true);
  setInterval(()=>{
    const audio=element();if(audio&&!hooked.has(audio)){
      const original=audio.play;hooked.add(audio);
      audio.play=function(...args){
        if(bypassPlay)return original.apply(audio,args);
        // Navidrome publishes Redux current only on the play event. Resolve the already-set
        // native element's incoming ID first, without ever forwarding its authenticated URL.
        const id=incomingId(audio.getAttribute('src')||audio.src);
        if(pausedDJ){const p=pausedDJ;pausedDJ=null;if(id===p.oldId||id===p.block.tracks[p.index]?.id)return queueMusic(p.block,p.index);}
        if(hookedPending)return hookedPending;
        const chosen=selected(id?{id,remote:false}:current()),a=chosen&&introduction(chosen.state,chosen.block,chosen.index);
        if(!pendingPlayback&&chosen?.state.voice&&a?.voiceKey&&!a.announced&&audio.currentTime<1.5){
          hookedPending=playBlock(chosen.state,chosen.block,chosen.index,()=>queueMusic(chosen.block,chosen.index)).finally(()=>{hookedPending=null;});return hookedPending;
        }
        return original.apply(audio,args);
      };
    }
    const label=sourceLabel();
    for(const target of document.querySelectorAll('.music-player-panel .panel-content,.react-jinke-music-player-mobile,.pf-mobile-bar')){
      let badge=target.querySelector('.pf-dj-source');if(!badge){badge=document.createElement('span');badge.className='pf-dj-source';target.append(badge);}badge.textContent=label;badge.hidden=!label;badge.setAttribute('aria-label',label?tr('Tryb odtwarzania: ', 'Playback mode: ')+label:'');
    }
  },500);
  setInterval(()=>{const header=document.querySelector('.pf-discovery-launch')?.parentElement;if(header&&!header.querySelector('[data-dj-launch]'))button(header,'DJ',()=>open('dj'),true).dataset.djLaunch='true';},1500);
})();
