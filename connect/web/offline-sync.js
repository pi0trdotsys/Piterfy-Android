/* Local favorite-song storage. Credentials are used only for same-origin requests and never cached. */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  if(window.PiterfyOffline)return;
  const core=window.PiterfyOfflineCore;
  let owner='',bucket='',cache,manifest={songs:[]},enabled=true,busy=false,controller,generation=0,lastSync=0,shellReady=false;
  let status={phase:'waiting',done:0,total:0,bytes:0,percent:0,message:tr('Przygotowuję ulubione offline…', 'Preparing your liked songs for offline…')};
  const listeners=new Set(),workerURL='/app/piterfy-offline-sw.js?v=4';
  const identity=()=>localStorage.getItem('username')||'';
  const pref=()=> 'piterfy.offline.enabled:'+bucket;
  const mediaKey=id=>'/app/offline/data/'+bucket+'/'+encodeURIComponent(id);
  const metaKey=()=>'/app/offline/data/'+bucket+'/metadata';
  function emit(update={}){status={...status,...update,enabled,busy,shellReady};for(const fn of listeners)fn({...status});renderLauncher();}
  function authenticated(){return owner&&identity()===owner&&!!localStorage.getItem('token')&&!location.hash.startsWith('#/login');}
  function url(command,id,options={}){
    if(!authenticated())throw Error(tr('Zaloguj się do Piterfy, aby pobrać ulubione.', 'Sign in to Piterfy to download your liked songs.'));
    const token=localStorage.getItem('subsonic-token'),salt=localStorage.getItem('subsonic-salt');
    if(!token||!salt)throw Error(tr('Odśwież logowanie do Piterfy.', 'Sign in to Piterfy again.'));
    const p=new URLSearchParams({u:owner,t:token,s:salt,v:'1.16.1',c:'PiterfyOffline',f:'json',...options});if(id)p.set('id',id);
    return '/rest/'+command+'?'+p;
  }
  async function setupWorker(){
    const existing=await navigator.serviceWorker.getRegistration('/app/');
    const reg=!navigator.onLine&&existing?.active?existing:await navigator.serviceWorker.register(workerURL,{scope:'/app/'});
    if(!reg.active){const worker=reg.installing||reg.waiting;if(!worker)throw Error(tr('Ekran offline nie jest gotowy.', 'The offline screen is not ready.'));
      await new Promise((resolve,reject)=>{const timer=setTimeout(()=>reject(Error(tr('Nie udało się przygotować ekranu offline.', 'Could not prepare the offline screen.'))),20000);const check=()=>{if(worker.state==='activated'){clearTimeout(timer);resolve();}else if(worker.state==='redundant'){clearTimeout(timer);reject(Error(tr('Nie udało się zapisać ekranu offline.', 'Could not save the offline screen.')));}};worker.addEventListener('statechange',check);check();});}
    shellReady=true;
  }
  async function changeAccount(){
    const name=identity();if(name===owner&&cache)return;
    // Let the old job unwind before replacing its cache/manifest references.
    if(name!==owner&&busy){generation++;controller?.abort();emit({phase:'signed-out',message:tr('Zmieniono konto. Otwieram właściwe ulubione…', 'The account has changed. Opening the right liked songs…')});return;}
    generation++;controller?.abort();owner=name;cache=null;manifest={songs:[]};lastSync=0;shellReady=false;
    if(!name){emit({phase:'signed-out',done:0,total:0,message:tr('Zaloguj się do Piterfy, aby otworzyć ulubione offline.', 'Sign in to Piterfy to open your liked songs offline.')});return;}
    const token=generation;
    const hash=await crypto.subtle.digest('SHA-256',new TextEncoder().encode(name));const key=Array.from(new Uint8Array(hash),n=>n.toString(16).padStart(2,'0')).join('');
    const opened=await caches.open('piterfy-favorites-v1-'+key);if(token!==generation)return;
    bucket=key;cache=opened;enabled=localStorage.getItem(pref())!=='false';
    try{manifest=await (await cache.match(metaKey()))?.json()||{songs:[]};}catch(_){manifest={songs:[]};}
    emit({done:manifest.songs.length,total:manifest.songs.length,phase:'waiting',message:tr(manifest.songs.length+' utworów zapisanych na tym komputerze.', manifest.songs.length+(manifest.songs.length===1?' song':' songs')+' saved on this computer.')});
    try{await setupWorker();if(token===generation)emit();}catch(_){if(token===generation)emit({phase:'error',message:tr('Nie udało się przygotować ekranu offline. Odśwież stronę z dostępem do sieci.', 'Could not prepare the offline screen. Refresh the page while you are online.')});}
  }
  async function save(){await cache.put(metaKey(),new Response(JSON.stringify(manifest),{headers:{'Content-Type':'application/json'}}));}
  async function download(song,run){
    const estimate=await navigator.storage?.estimate?.();if(!core.enoughSpace(estimate,song.size))throw Error(tr('Brakuje miejsca w pamięci przeglądarki. Zapisane utwory pozostają dostępne.', 'The browser storage is running out of space. Saved songs stay available.'));
    const response=await fetch(url('stream',song.id,{format:'raw',maxBitRate:'0'}),{signal:controller.signal,cache:'no-store'});
    if(!core.isAudio(response))throw Error(tr('Serwer nie zwrócił pełnego pliku audio. Spróbuj ponownie.', 'The server did not return the full audio file. Try again.'));
    const reader=response.body.getReader(),chunks=[];let bytes=0;const length=Number(response.headers.get('Content-Length'))||song.size;
    while(true){const {done,value}=await reader.read();if(done)break;bytes+=value.byteLength;
      if(bytes>512*1024*1024){await reader.cancel();throw Error(tr('Plik jest zbyt duży do zapisania w przeglądarce.', 'The file is too large to save in the browser.'));}
      chunks.push(value);emit({bytes,percent:length?Math.min(99,Math.round(bytes/length*100)):0});
      if(run!==generation||!enabled||!authenticated())throw new DOMException(tr('Przerwano', 'Aborted'),'AbortError');
    }
    if(!bytes)throw Error(tr('Serwer zwrócił pusty plik audio.', 'The server returned an empty audio file.'));
    if(length&&bytes<length)throw Error(tr('Pobieranie urwało się przed końcem pliku. Ponów synchronizację.', 'The download stopped before the end of the file. Sync again.'));
    const blob=new Blob(chunks,{type:response.headers.get('Content-Type')});
    if(run!==generation||!enabled||!authenticated())throw new DOMException(tr('Przerwano', 'Aborted'),'AbortError');
    // Only complete files become visible offline. The cache key contains no authentication data.
    await cache.put(mediaKey(song.id),new Response(blob,{headers:{'Content-Type':blob.type,'Content-Length':String(bytes)}}));
    manifest.songs=manifest.songs.filter(s=>s.id!==song.id);manifest.songs.push({...song,bytes,savedAt:Date.now()});await save();
  }
  async function performSync(){
    if(busy||!cache||!enabled||!authenticated())return;
    if(!navigator.onLine){emit({phase:'offline',message:tr('Bez sieci · zapisane utwory są dostępne offline.', 'No network · saved songs are available offline.')});return;}
    if(!core.networkAllowed(navigator.connection)){emit({phase:'waiting',message:tr('Pobieranie czeka: oszczędzanie danych lub sieć komórkowa.', 'Downloads are waiting: data saver or a mobile network.')});return;}
    busy=true;const run=generation;controller=new AbortController();const timeout=setInterval(()=>{if(run!==generation||!enabled||!authenticated()||!core.networkAllowed(navigator.connection))controller?.abort();},1000);
    try{
      manifest=await (await cache.match(metaKey()))?.json()||{songs:[]};
      emit({phase:'checking',message:tr('Sprawdzam ulubione utwory…', 'Checking your liked songs…'),percent:0});
      const response=await fetch(url('getStarred2'),{signal:controller.signal,cache:'no-store'});if(!response.ok)throw Error(tr('Nie udało się sprawdzić ulubionych.', 'Could not check your liked songs.'));
      const data=(await response.json())['subsonic-response'];if(data?.status!=='ok')throw Error(tr('Serwer odrzucił synchronizację ulubionych.', 'The server rejected the liked songs sync.'));
      if(!window.PiterfyMediaKinds)throw Error(tr('Odśwież Piterfy, aby dokończyć przygotowanie offline.', 'Refresh Piterfy to finish preparing offline.'));
      const songs=(data.starred2?.song||[]).filter(s=>!window.PiterfyMediaKinds.isPodcast(s)).map(core.safeSong).filter(Boolean);
      const unique=[...new Map(songs.map(s=>[s.id,s])).values()];
      const available=new Set();for(const song of manifest.songs)if(await cache.match(mediaKey(song.id)))available.add(song.id);
      manifest.songs=manifest.songs.filter(s=>available.has(s.id));
      let done=unique.filter(s=>available.has(s.id)).length;emit({total:unique.length,done});
      const failures=[];
      for(const song of unique){
        if(available.has(song.id))continue;
        if(run!==generation||!enabled||!authenticated())throw new DOMException(tr('Przerwano', 'Aborted'),'AbortError');
        emit({phase:'downloading',message:tr('Zapisuję: ', 'Saving: ')+song.artist+' — '+song.title,percent:0,bytes:0,done});
        const timer=setTimeout(()=>controller.abort(),180000);
        try{await download(song,run);done++;emit({done,percent:100});}
        catch(e){if(e.name==='AbortError'||e.name==='QuotaExceededError'||!navigator.onLine)throw e;failures.push(song.id);}
        finally{clearTimeout(timer);}
      }
      await save();lastSync=Date.now();emit({phase:failures.length?'error':'ready',done,message:failures.length?tr('Zapisano '+done+'/'+unique.length+' utworów. '+failures.length+' plików czeka na ponowienie.', done+'/'+unique.length+' songs saved. '+failures.length+(failures.length===1?' file is':' files are')+' waiting to retry.'):tr('Ulubione gotowe offline · ', 'Liked songs ready offline · ')+done+'/'+unique.length+'.'});
    }catch(e){if(run===generation)emit({phase:e.name==='AbortError'?'waiting':'error',message:e.name==='AbortError'?tr('Pobieranie wstrzymane. Kompletne utwory są zachowane.', 'Downloads paused. Complete songs are kept.'):e.name==='QuotaExceededError'?tr('Pamięć przeglądarki jest pełna. Zapisane utwory pozostają dostępne.', 'The browser storage is full. Saved songs stay available.'):e.message});}
    finally{clearInterval(timeout);busy=false;controller=null;emit();}
  }
  async function sync(){
    if(busy)return;
    if(navigator.locks)await navigator.locks.request('piterfy-favorites-sync',{ifAvailable:true},async lock=>{if(lock)await performSync();else emit({phase:'waiting',message:tr('Ulubione pobiera już inna karta Piterfy.', 'Another Piterfy tab is already downloading your liked songs.')});});
    else await performSync();
  }
  function renderLauncher(){
    if(document.body.dataset.offlinePage)return;
    let link=document.getElementById('pf-offline-link');const liked=document.querySelector(/* i18n:ok (adres strony) */ 'a[href="#/ulubione"]');
    if(!liked)return;
    if(!link){link=document.createElement('a');link.id='pf-offline-link';link.href='/app/offline/';link.className=liked.className;link.style.cssText='display:flex;gap:12px;align-items:center;min-height:44px;padding:0 16px;color:inherit;text-decoration:none';liked.after(link);}
    link.textContent='↓ Offline'+(status.total?' · '+status.done+'/'+status.total:'');link.title=status.message;
  }
  window.PiterfyOffline={
    subscribe(fn){listeners.add(fn);fn({...status});return()=>listeners.delete(fn);},sync,
    async songs(){if(!cache)await changeAccount();return manifest.songs.slice();},
    async blob(id){if(!cache||!identity()||identity()!==owner)throw Error(tr('Zaloguj się do właściwego konta.', 'Sign in to the right account.'));const response=await cache.match(mediaKey(id));if(!response)throw Error(tr('Ten utwór nie został zapisany.', 'This song has not been saved.'));return response.blob();},
    setEnabled(value){enabled=!!value;if(cache)localStorage.setItem(pref(),String(enabled));if(!enabled)controller?.abort();emit({message:enabled?tr('Synchronizacja ulubionych włączona.', 'Liked songs sync is on.'):tr('Automatyczne pobieranie wyłączone. Pliki są zachowane.', 'Automatic downloads are off. The files are kept.')});if(enabled)sync();},
    async persist(){return navigator.storage?.persist?.();}
  };
  async function tick(){
    try{await changeAccount();renderLauncher();if(cache&&enabled&&!busy&&Date.now()-lastSync>60000)await sync();}
    catch(_){emit({phase:'error',message:tr('Przeglądarka blokuje zapis offline. Sprawdź ustawienia pamięci witryny.', 'The browser is blocking offline storage. Check the site storage settings.')});}
  }
  if(!core||!('caches' in window)||!navigator.serviceWorker){emit({phase:'error',message:tr('Ta przeglądarka nie udostępnia trybu offline.', 'This browser does not support offline mode.')});return;}
  setInterval(tick,15000);window.addEventListener('online',()=>{lastSync=0;tick();});window.addEventListener('storage',()=>tick());tick();
})();
