const {test}=require('node:test');
const assert=require('node:assert/strict');
const {smart}=require('./library.js');

// Pominięcia, oceny i adaptacyjna częstotliwość — te same przypadki co w PiterfySmartPolicy.kt (jawny zegar).
const song=(id,artist,extra={})=>({id,artist,title:'t'+id,genre:'Rock',...extra});
const lcg=seed=>()=>((seed=(seed*1664525+1013904223)>>>0)/4294967296);
const NOW=1_800_000_000_000,DAY=864e5;
const listen=(id,artist,playedMs,endedBy,durationMs=200000)=>({id,artist,playedMs,durationMs,endedBy});

test('classify: skip only when the user moved on early; completed on natural end or >=80%',()=>{
  assert.equal(smart.classify(listen('a','A',5000,'manual')),'skip');
  assert.equal(smart.classify(listen('a','A',29999,'manual')),'skip');
  assert.equal(smart.classify(listen('a','A',30000,'manual')),'neither');          // próg 30 s
  assert.equal(smart.classify(listen('a','A',5000,'manual',30000)),'skip');        // krótki utwór: próg to 20% (6 s)
  assert.equal(smart.classify(listen('a','A',6000,'manual',30000)),'neither');
  assert.equal(smart.classify(listen('a','A',150000,'manual')),'neither');
  assert.equal(smart.classify(listen('a','A',160000,'manual')),'completed');       // 80% z 200 s
  assert.equal(smart.classify(listen('a','A',1000,'auto')),'completed');
  assert.equal(smart.classify(listen('a','A',5000,'auto',0)),'completed');
  assert.equal(smart.classify(listen('a','A',5000,'manual',0)),'skip');            // nieznana długość: próg 30 s
});

test('a skipped track is excluded for 30 days and then returns',()=>{
  const st=smart.recordListen(smart.emptyListens(),listen('s1','Band',4000,'manual'),NOW);
  assert.ok(smart.skippedIds(st,NOW+29*DAY).has('s1'));
  assert.ok(!smart.skippedIds(st,NOW+31*DAY).has('s1'));
  const candidates=smart.merge([[song('s1','Band'),song('ok','Other')]]);
  assert.deepEqual(smart.pick({candidates,count:5,listens:st,now:NOW+DAY,rng:lcg(5)}).map(s=>s.id),['ok']);
  assert.deepEqual(smart.pick({candidates,count:5,listens:st,now:NOW+31*DAY,rng:lcg(5)}).map(s=>s.id).sort(),['ok','s1']);
});

test('seeds ignore skipped tracks but fall back when nothing is left',()=>{
  const history=[song('1','A'),song('2','B'),song('3','C')];
  assert.deepEqual(smart.seeds(history,4,new Set(['1'])).map(s=>s.id),['2','3']);
  assert.deepEqual(smart.seeds(history,4,new Set(['1','2','3'])).map(s=>s.id),['1','2','3']);   // jak dawniej
  assert.deepEqual(smart.seeds(history,2).map(s=>s.id),['1','2']);
});

test('artist suppression: one skip x0.6 for 3 days, two in a row x0.15 for 14 days, a completed listen clears it',()=>{
  const key=smart.artistKey('Band');
  let st=smart.recordListen(smart.emptyListens(),listen('a','Band',3000,'manual'),NOW);
  assert.equal(smart.artistFactor(st,key,NOW+DAY),0.6);
  assert.equal(smart.artistFactor(st,key,NOW+2.9*DAY),0.6);
  assert.equal(smart.artistFactor(st,key,NOW+3.1*DAY),1);
  st=smart.recordListen(st,listen('b','Band feat. X',2000,'manual'),NOW+DAY);
  assert.equal(smart.artistFactor(st,key,NOW+DAY),0.15);
  assert.equal(smart.artistFactor(st,key,NOW+14*DAY),0.15);
  assert.equal(smart.artistFactor(st,key,NOW+15.1*DAY),1);
  st=smart.recordListen(st,listen('c','Band',200000,'auto'),NOW+2*DAY);               // dosłuchany: koniec wyciszenia
  assert.equal(smart.artistFactor(st,key,NOW+2*DAY),1);
  assert.equal(smart.artistFactor(st,'unknown',NOW),1);
});

test('a skip after an expired suppression counts as the first one again',()=>{
  const key=smart.artistKey('Band');
  let st=smart.recordListen(smart.emptyListens(),listen('a','Band',3000,'manual'),NOW);
  st=smart.recordListen(st,listen('b','Band',3000,'manual'),NOW+4*DAY);
  assert.equal(smart.artistFactor(st,key,NOW+4*DAY),0.6);
});

test('a half-listened track neither suppresses nor clears',()=>{
  let st=smart.recordListen(smart.emptyListens(),listen('a','Band',3000,'manual'),NOW);
  st=smart.recordListen(st,listen('b','Band',100000,'manual'),NOW+DAY);
  assert.equal(smart.artistFactor(st,smart.artistKey('Band'),NOW+DAY),0.6);
  assert.deepEqual(Object.keys(st.skipped),['a']);
});

test('suppressed artists are picked far less often than normal ones',()=>{
  let st=smart.recordListen(smart.emptyListens(),listen('x0','Muted',2000,'manual'),NOW);
  st=smart.recordListen(st,listen('x00','Muted',2000,'manual'),NOW);
  const many=[];for(let i=0;i<20;i++)many.push(song('m'+i,'Muted'),song('n'+i,'Normal'+i));
  const candidates=smart.merge([many]);
  let muted=0,normal=0;
  for(let seed=1;seed<=80;seed++){
    for(const s of smart.pick({candidates,count:3,maxPerArtist:3,listens:st,now:NOW+DAY,rng:lcg(seed)}))s.artist==='Muted'?muted++:normal++;
  }
  assert.ok(muted*4<normal,`muted=${muted} normal=${normal}`);
});

test('listens state stays compact: 300 skipped ids, 200 artists, expired entries dropped',()=>{
  let st=smart.emptyListens();
  for(let i=0;i<350;i++)st=smart.recordListen(st,listen('id'+i,'Artist'+i,1000,'manual'),NOW+i);
  assert.equal(Object.keys(st.skipped).length,300);
  assert.equal(Object.keys(st.artists).length,200);
  assert.ok(st.skipped.id349&&!st.skipped.id0);                                       // zostają najnowsze
  assert.deepEqual(smart.normalizeListens(st,NOW+40*DAY),{skipped:{},artists:{}});
  assert.deepEqual(smart.normalizeListens(null),{skipped:{},artists:{}});
  assert.deepEqual(smart.normalizeListens({skipped:'x',artists:[1]}),{skipped:{},artists:{}});
});

test('ratings: 1 star excluded, 4-5 stars like a star (once), 2 stars x0.8',()=>{
  const candidates=smart.merge([[song('r1','A',{userRating:1}),song('ok','B')]]);
  assert.deepEqual(smart.pick({candidates,count:5,rng:lcg(6)}).map(s=>s.id),['ok']);
  const wins=extra=>{
    let n=0;
    for(let seed=1;seed<=300;seed++){
      const cands=smart.merge([[song('t','T',extra),song('u','U')]]);
      if(smart.pick({candidates:cands,count:1,maxPerArtist:1,rng:lcg(seed)})[0].id==='t')n++;
    }
    return n;
  };
  const plain=wins({}),starred=wins({starred:'2026-01-01'}),five=wins({userRating:5}),both=wins({starred:'x',userRating:5}),two=wins({userRating:2});
  assert.ok(starred>plain&&five>plain);
  assert.equal(both,starred);                                                          // max, nie suma
  assert.equal(five,starred);
  assert.ok(two<plain);
});

test('nextEvery adapts to how the last recommended tracks were received',()=>{
  assert.equal(smart.nextEvery([]),3);
  assert.equal(smart.nextEvery(['skip','completed']),5);                                // 50% pominięć
  assert.equal(smart.nextEvery(['skip','skip','completed','completed','completed','completed']),3);   // 33%
  assert.equal(smart.nextEvery(['completed','completed','completed']),3);              // za mało prób na „częściej”
  assert.equal(smart.nextEvery(['completed','completed','neither','completed']),2);
  assert.equal(smart.nextEvery(['skip','completed','completed','completed','completed','completed','completed']),2);  // tylko ostatnie 6: 0 pominięć
  assert.equal(smart.nextEvery(['skip','skip','skip','completed','completed','completed','completed','skip','skip','skip']),5);
  assert.equal(smart.nextEvery(['completed','completed','completed','completed','completed','skip']),3);   // 1/6 = 17% > 15%
});

test('dislike: jak dwa pominięcia z rzędu — wykonawca ×0,15 przez 14 dni, utwór ukryty na 30 dni',()=>{
  const st=smart.dislike(smart.emptyListens(),{id:'d1',artist:'Band'},NOW);
  const key=smart.artistKey('Band');
  assert.equal(smart.artistFactor(st,key,NOW+DAY),0.15);
  assert.equal(smart.artistFactor(st,key,NOW+13*DAY),0.15);
  assert.equal(smart.artistFactor(st,key,NOW+15*DAY),1);
  assert.ok(smart.skippedIds(st,NOW+29*DAY).has('d1'));
  assert.ok(!smart.skippedIds(st,NOW+31*DAY).has('d1'));
});

test('dislike: po jednym wcześniejszym pominięciu też daje ×0,15, a dosłuchany utwór zdejmuje wyciszenie',()=>{
  const once=smart.recordListen(smart.emptyListens(),listen('a','Band',3000,'manual'),NOW);
  assert.equal(smart.artistFactor(once,smart.artistKey('Band'),NOW),0.6);
  const strong=smart.dislike(once,{id:'b',artist:'Band'},NOW+1000);
  assert.equal(smart.artistFactor(strong,smart.artistKey('Band'),NOW+2000),0.15);
  const cleared=smart.recordListen(strong,listen('c','Band',190000,'auto'),NOW+3000);
  assert.equal(smart.artistFactor(cleared,smart.artistKey('Band'),NOW+4000),1);
});

test('dislike: nie mutuje stanu (cofnięcie przywraca poprzedni) i znosi śmieci',()=>{
  const before=smart.recordListen(smart.emptyListens(),listen('a','Band',3000,'manual'),NOW);
  const frozen=JSON.stringify(before);
  smart.dislike(before,{id:'b',artist:'Band'},NOW);
  assert.equal(JSON.stringify(before),frozen);
  assert.doesNotThrow(()=>smart.dislike(null,null,NOW));
  assert.doesNotThrow(()=>smart.dislike({skipped:'x',artists:5},{id:'q'},NOW));
  assert.deepEqual(smart.dislike(null,{id:'q'},NOW).skipped,{q:NOW});
});

test('dislike: wykonawca po „mniej takich” znika z propozycji (pick)',()=>{
  const st=smart.dislike(smart.emptyListens(),{id:'x',artist:'Band'},NOW);
  const candidates=smart.merge([[song('1','Band'),song('2','Band'),song('3','Other')]]);
  const counts={Band:0,Other:0};
  for(let i=1;i<=200;i++)smart.pick({candidates,count:1,listens:st,now:NOW+DAY,rng:lcg(i)}).forEach(s=>{counts[s.artist]+=1;});
  assert.ok(counts.Other>counts.Band*3,JSON.stringify(counts));
});
