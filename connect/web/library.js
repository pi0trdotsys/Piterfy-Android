/* Shared discovery and podcast experience for the existing Navidrome player. */
(() => {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  function queueIndex(queue,current,saved=0){const at=queue.findIndex(t=>t.uuid===current);return at>=0?at:queue.length?Math.max(0,Math.min(queue.length-1,saved||0)):-1;}
  function protectedQueue(songs,queue,current,pinned){
    if(!songs.length)return songs;
    const at=queue.findIndex(t=>t.uuid===current),ids=new Set(songs.map(s=>s.id));
    const pins=queue.slice(at+1).filter(t=>t.song).map(t=>({...t.song,id:t.trackId||t.song.mediaFileId||t.song.id}))
      .filter(s=>{if(podcast(s)||!pinned.includes(s.id)||ids.has(s.id))return false;ids.add(s.id);return true;});
    return [songs[0],...pins,...songs.slice(1)].slice(0,500);
  }
  function podcast(song){const core=typeof module==='object'&&module.exports?require('./media-kind-core.js'):window.PiterfyMediaKinds;return core?core.isPodcast(song):String(song?.type).toLowerCase()==='podcast'||/(^|[;,/])\s*(podcasts?|podcasty)\s*($|[;,/])/i.test(song?.genre||'')||/(^|[/\\])(podcasts?|podcasty)([/\\]|$)/i.test(song?.path||'');}

  // piterfy-appearance-data:begin (wygenerowane przez tools/appearance/generate.py; nie edytuj ręcznie)
  const APPEARANCE_DATA = {"window":2,"themes":[{"id":"noir_neon","name":"Noir Neon","dark":true,"accent":"#FF4FA3","accent2":"#00E5FF","bg":"#07070D","surface":"#12121C","text":"#F5F5FA"},{"id":"synthwave","name":"Synthwave","dark":true,"accent":"#FF6EC7","accent2":"#FFB000","bg":"#150A28","surface":"#211040","text":"#FBEFFF"},{"id":"las","name":tr("Las", "Forest"),"dark":true,"accent":"#6FE3A1","accent2":"#E3C26F","bg":"#08150F","surface":"#0F2418","text":"#E8F5EC"},{"id":"ocean","name":"Ocean","dark":true,"accent":"#4FC3F7","accent2":"#26E0C1","bg":"#050E1A","surface":"#0A1D33","text":"#E6F3FF"},{"id":"terminal","name":"Retro Terminal","dark":true,"accent":"#39FF14","accent2":"#00C8FF","bg":"#000000","surface":"#06100A","text":"#B8FFC9"},{"id":"zloto","name":tr("Złoto", "Gold"),"dark":true,"accent":"#E7C25B","accent2":"#B87333","bg":"#0A0803","surface":"#17120A","text":"#F6ECD2"},{"id":"summer","name":tr("Lato", "Summer"),"dark":true,"accent":"#FF7A3D","accent2":"#22C3C3","bg":"#190B1C","surface":"#2A1330","text":"#FFF0E5"},{"id":"winter","name":tr("Zima", "Winter"),"dark":true,"accent":"#A8E0FF","accent2":"#FFFFFF","bg":"#08121C","surface":"#11202F","text":"#EAF6FF"},{"id":"halloween","name":"Halloween","dark":true,"accent":"#FF8A1F","accent2":"#9B5DE5","bg":"#0D0614","surface":"#1A0F24","text":"#FFEFD9"},{"id":"christmas","name":tr("Boże Narodzenie", "Christmas"),"dark":true,"accent":"#FF4D4D","accent2":"#3DDC84","bg":"#0A1410","surface":"#13241B","text":"#FFF3F0"},{"id":"valentine","name":tr("Walentynki", "Valentine's"),"dark":true,"accent":"#FF5C8A","accent2":"#FFB3C6","bg":"#14050B","surface":"#240B14","text":"#FFEEF3"},{"id":"newyear","name":tr("Sylwester", "New Year"),"dark":true,"accent":"#F5C542","accent2":"#C0C8FF","bg":"#05070F","surface":"#0E1424","text":"#F8F5E8"},{"id":"independence","name":tr("Biało-czerwony", "Red and white"),"dark":true,"accent":"#E8314F","accent2":"#FFFFFF","bg":"#0E0508","surface":"#1E0C11","text":"#FFF4F5"},{"id":"birthday","name":tr("Urodziny Piterfy", "Piterfy birthday"),"dark":true,"accent":"#1ED760","accent2":"#FFC107","bg":"#000000","surface":"#121212","text":"#FFFFFF"}],"icons":[{"id":"classic","name":tr("Klasyk", "Classic"),"svg":"<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 108 108\"><rect width=\"108\" height=\"108\" rx=\"24\" fill=\"#000000\"/><path d=\"M26,54a28,28 0,1 1,56,0a28,28 0,1 1,-56,0zM40.56,50.27L40.56,61.47A2.24,2.24 0,0 0,45.04,61.47L45.04,50.27A2.24,2.24 0,0 0,40.56,50.27zM48.03,42.8L48.03,65.2A2.24,2.24 0,0 0,52.51,65.2L52.51,42.8A2.24,2.24 0,0 0,48.03,42.8zM55.49,46.53L55.49,59.6A2.24,2.24 0,0 0,59.97,59.6L59.97,46.53A2.24,2.24 0,0 0,55.49,46.53zM62.96,50.27L62.96,55.87A2.24,2.24 0,0 0,67.44,55.87L67.44,50.27A2.24,2.24 0,0 0,62.96,50.27z\" fill=\"#1DB954\" fill-rule=\"evenodd\"/></svg>"},{"id":"neon","name":"Neon","svg":"<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 108 108\"><defs><linearGradient id=\"gibg\" gradientUnits=\"userSpaceOnUse\" x1=\"0\" y1=\"0\" x2=\"108\" y2=\"108\"><stop offset=\"0\" stop-color=\"#0B0B18\"/><stop offset=\"1\" stop-color=\"#2A0B4A\"/></linearGradient></defs><rect width=\"108\" height=\"108\" rx=\"24\" fill=\"url(#gibg)\"/><path d=\"M26,54a28,28 0,1 1,56,0a28,28 0,1 1,-56,0z\" fill=\"#FF2E93\" opacity=\"0.14\"/><path d=\"M23,54a31,31 0,1 1,62,0a31,31 0,1 1,-62,0z\" fill=\"none\" stroke=\"#FF2E93\" stroke-width=\"3\" opacity=\"0.95\"/><path d=\"M23,54a31,31 0,1 1,62,0a31,31 0,1 1,-62,0z\" fill=\"none\" stroke=\"#FF2E93\" stroke-width=\"7\" opacity=\"0.18\"/><path d=\"M40.56,50.27L40.56,61.47A2.24,2.24 0,0 0,45.04,61.47L45.04,50.27A2.24,2.24 0,0 0,40.56,50.27z\" fill=\"#00E5FF\"/><path d=\"M48.03,42.8L48.03,65.2A2.24,2.24 0,0 0,52.51,65.2L52.51,42.8A2.24,2.24 0,0 0,48.03,42.8z\" fill=\"#00E5FF\"/><path d=\"M55.49,46.53L55.49,59.6A2.24,2.24 0,0 0,59.97,59.6L59.97,46.53A2.24,2.24 0,0 0,55.49,46.53z\" fill=\"#00E5FF\"/><path d=\"M62.96,50.27L62.96,55.87A2.24,2.24 0,0 0,67.44,55.87L67.44,50.27A2.24,2.24 0,0 0,62.96,50.27z\" fill=\"#00E5FF\"/></svg>"},{"id":"vinyl","name":tr("Winyl", "Vinyl"),"svg":"<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 108 108\"><defs><linearGradient id=\"gibg\" gradientUnits=\"userSpaceOnUse\" x1=\"0\" y1=\"0\" x2=\"108\" y2=\"108\"><stop offset=\"0\" stop-color=\"#101010\"/><stop offset=\"1\" stop-color=\"#242424\"/></linearGradient></defs><rect width=\"108\" height=\"108\" rx=\"24\" fill=\"url(#gibg)\"/><path d=\"M19,54a35,35 0,1 1,70,0a35,35 0,1 1,-70,0z\" fill=\"#0B0B0B\"/><path d=\"M23,54a31,31 0,1 1,62,0a31,31 0,1 1,-62,0z\" fill=\"none\" stroke=\"#2C2C2C\" stroke-width=\"1.2\"/><path d=\"M28,54a26,26 0,1 1,52,0a26,26 0,1 1,-52,0z\" fill=\"none\" stroke=\"#2C2C2C\" stroke-width=\"1.2\"/><path d=\"M33,54a21,21 0,1 1,42,0a21,21 0,1 1,-42,0z\" fill=\"none\" stroke=\"#2C2C2C\" stroke-width=\"1.2\"/><path d=\"M54,22A32,32 0,0 1,84,43\" fill=\"none\" stroke=\"#FFFFFF\" stroke-width=\"2.6\" stroke-linecap=\"round\" opacity=\"0.16\"/><path d=\"M41,54a13,13 0,1 1,26,0a13,13 0,1 1,-26,0z\" fill=\"#1DB954\"/><path d=\"M51,54a3,3 0,1 1,6,0a3,3 0,1 1,-6,0z\" fill=\"#0B0B0B\"/></svg>"},{"id":"valentine","name":tr("Walentynki", "Valentine's"),"svg":"<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 108 108\"><defs><linearGradient id=\"gibg\" gradientUnits=\"userSpaceOnUse\" x1=\"0\" y1=\"0\" x2=\"108\" y2=\"108\"><stop offset=\"0\" stop-color=\"#FF5C8A\"/><stop offset=\"1\" stop-color=\"#B5123F\"/></linearGradient></defs><rect width=\"108\" height=\"108\" rx=\"24\" fill=\"url(#gibg)\"/><path d=\"M54,82C28,63 20,48 28,37C35,28 48,31 54,41C60,31 73,28 80,37C88,48 80,63 54,82zM40.56,50.27L40.56,61.47A2.24,2.24 0,0 0,45.04,61.47L45.04,50.27A2.24,2.24 0,0 0,40.56,50.27zM48.03,42.8L48.03,65.2A2.24,2.24 0,0 0,52.51,65.2L52.51,42.8A2.24,2.24 0,0 0,48.03,42.8zM55.49,46.53L55.49,59.6A2.24,2.24 0,0 0,59.97,59.6L59.97,46.53A2.24,2.24 0,0 0,55.49,46.53zM62.96,50.27L62.96,55.87A2.24,2.24 0,0 0,67.44,55.87L67.44,50.27A2.24,2.24 0,0 0,62.96,50.27z\" fill=\"#FFFFFF\" fill-rule=\"evenodd\"/><path d=\"M86,19L87.3,22.6L91,24L87.3,25.4L86,29L84.7,25.4L81,24L84.7,22.6z\" fill=\"#FFE0EA\"/><path d=\"M22,76L23.1,78.9L26,80L23.1,81.1L22,84L20.9,81.1L18,80L20.9,78.9z\" fill=\"#FFE0EA\"/></svg>"},{"id":"easter","name":tr("Wielkanoc", "Easter"),"svg":"<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 108 108\"><defs><linearGradient id=\"gibg\" gradientUnits=\"userSpaceOnUse\" x1=\"0\" y1=\"0\" x2=\"108\" y2=\"108\"><stop offset=\"0\" stop-color=\"#FFF1F7\"/><stop offset=\"1\" stop-color=\"#C9E9FF\"/></linearGradient></defs><rect width=\"108\" height=\"108\" rx=\"24\" fill=\"url(#gibg)\"/><path d=\"M54,22C69,22 81,45 81,62C81,77 69,86 54,86C39,86 27,77 27,62C27,45 39,22 54,22z\" fill=\"#9BE3B4\"/><path d=\"M28,56L37,49L46,56L54,49L62,56L71,49L80,56L80,64L71,57L62,64L54,57L46,64L37,57L28,64z\" fill=\"#FF8FB1\"/><path d=\"M32,72L40,68L48,72L56,68L64,72L72,68L78,71L77,76L72,73L64,77L56,73L48,77L40,73L33,76z\" fill=\"#FFFFFF\" opacity=\"0.9\"/><path d=\"M43.4,38a2.6,2.6 0,1 1,5.2,0a2.6,2.6 0,1 1,-5.2,0z\" fill=\"#FFE066\"/><path d=\"M57.8,42a2.2,2.2 0,1 1,4.4,0a2.2,2.2 0,1 1,-4.4,0z\" fill=\"#FFE066\"/></svg>"},{"id":"summer","name":tr("Lato", "Summer"),"svg":"<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 108 108\"><defs><linearGradient id=\"gibg\" gradientUnits=\"userSpaceOnUse\" x1=\"0\" y1=\"0\" x2=\"0\" y2=\"108\"><stop offset=\"0\" stop-color=\"#FFB347\"/><stop offset=\"0.55\" stop-color=\"#FF3D77\"/><stop offset=\"1\" stop-color=\"#7B2FF7\"/></linearGradient></defs><rect width=\"108\" height=\"108\" rx=\"24\" fill=\"url(#gibg)\"/><path d=\"M30,48a24,24 0,1 1,48,0a24,24 0,1 1,-48,0zM40.56,42.27L40.56,53.47A2.24,2.24,0,0,0,45.04,53.47L45.04,42.27A2.24,2.24,0,0,0,40.56,42.27zM48.03,34.8L48.03,57.2A2.24,2.24,0,0,0,52.51,57.2L52.51,34.8A2.24,2.24,0,0,0,48.03,34.8zM55.49,38.53L55.49,51.6A2.24,2.24,0,0,0,59.97,51.6L59.97,38.53A2.24,2.24,0,0,0,55.49,38.53zM62.96,42.27L62.96,47.87A2.24,2.24,0,0,0,67.44,47.87L67.44,42.27A2.24,2.24,0,0,0,62.96,42.27z\" fill=\"#FFE066\" fill-rule=\"evenodd\"/><path d=\"M20,76Q30,69 40,76T60,76T80,76T100,76\" fill=\"none\" stroke=\"#FFFFFF\" stroke-width=\"3.2\" stroke-linecap=\"round\" opacity=\"0.9\"/><path d=\"M20,86Q30,79 40,86T60,86T80,86T100,86\" fill=\"none\" stroke=\"#FFFFFF\" stroke-width=\"3.2\" stroke-linecap=\"round\" opacity=\"0.5\"/></svg>"},{"id":"halloween","name":"Halloween","svg":"<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 108 108\"><defs><linearGradient id=\"gibg\" gradientUnits=\"userSpaceOnUse\" x1=\"0\" y1=\"0\" x2=\"108\" y2=\"108\"><stop offset=\"0\" stop-color=\"#1B0B2E\"/><stop offset=\"1\" stop-color=\"#45106B\"/></linearGradient></defs><rect width=\"108\" height=\"108\" rx=\"24\" fill=\"url(#gibg)\"/><path d=\"M54,38C44,38 38,46 38,57C38,69 45,77 54,77C63,77 70,69 70,57C70,46 64,38 54,38z\" fill=\"#FF8A1F\"/><path d=\"M44,40C32,41 25,50 26,60C27,70 34,77 44,76C38,72 36,64 36,57C36,49 39,43 44,40z\" fill=\"#F26A00\"/><path d=\"M64,40C76,41 83,50 82,60C81,70 74,77 64,76C70,72 72,64 72,57C72,49 69,43 64,40z\" fill=\"#F26A00\"/><path d=\"M51,38L52,30L57,30L58,38z\" fill=\"#53B94F\"/><path d=\"M54,46L47,53L61,53z\" fill=\"#2A0A3F\"/><path d=\"M40,55L46,51L47,58z\" fill=\"#2A0A3F\"/><path d=\"M68,55L62,51L61,58z\" fill=\"#2A0A3F\"/><path d=\"M39,64L44,68L48,64L54,69L60,64L64,68L69,64L66,72L54,75L42,72z\" fill=\"#2A0A3F\"/><path d=\"M86,21L87.3,24.6L91,26L87.3,27.4L86,31L84.7,27.4L81,26L84.7,24.6z\" fill=\"#FFD166\"/><path d=\"M24,26L25.1,28.9L28,30L25.1,31.1L24,34L22.9,31.1L20,30L22.9,28.9z\" fill=\"#FFD166\"/></svg>"},{"id":"christmas","name":tr("Boże Narodzenie", "Christmas"),"svg":"<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 108 108\"><defs><linearGradient id=\"gibg\" gradientUnits=\"userSpaceOnUse\" x1=\"0\" y1=\"0\" x2=\"108\" y2=\"108\"><stop offset=\"0\" stop-color=\"#0E5A32\"/><stop offset=\"1\" stop-color=\"#052A19\"/></linearGradient></defs><rect width=\"108\" height=\"108\" rx=\"24\" fill=\"url(#gibg)\"/><path d=\"M26,54a28,28 0,1 1,56,0a28,28 0,1 1,-56,0zM40.56,50.27L40.56,61.47A2.24,2.24 0,0 0,45.04,61.47L45.04,50.27A2.24,2.24 0,0 0,40.56,50.27zM48.03,42.8L48.03,65.2A2.24,2.24 0,0 0,52.51,65.2L52.51,42.8A2.24,2.24 0,0 0,48.03,42.8zM55.49,46.53L55.49,59.6A2.24,2.24 0,0 0,59.97,59.6L59.97,46.53A2.24,2.24 0,0 0,55.49,46.53zM62.96,50.27L62.96,55.87A2.24,2.24 0,0 0,67.44,55.87L67.44,50.27A2.24,2.24 0,0 0,62.96,50.27z\" fill=\"#E63946\" fill-rule=\"evenodd\"/><path d=\"M36,46C37,31 53,23 70,28C63,32 60,39 61,46z\" fill=\"#E63946\"/><path d=\"M32,43L76,43A4.5,4.5 0,0 1,76,52L32,52A4.5,4.5 0,0 1,32,43z\" fill=\"#FFFFFF\"/><path d=\"M66.5,27a5.5,5.5 0,1 1,11.0,0a5.5,5.5 0,1 1,-11.0,0z\" fill=\"#FFFFFF\"/><path d=\"M88,70L89.1,72.9L92,74L89.1,75.1L88,78L86.9,75.1L84,74L86.9,72.9z\" fill=\"#FFE066\"/><path d=\"M20,26L21.1,28.9L24,30L21.1,31.1L20,34L18.9,31.1L16,30L18.9,28.9z\" fill=\"#FFE066\"/><path d=\"M22,81L22.8,83.2L25,84L22.8,84.8L22,87L21.2,84.8L19,84L21.2,83.2z\" fill=\"#FFFFFF\"/></svg>"},{"id":"newyear","name":tr("Sylwester", "New Year"),"svg":"<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 108 108\"><defs><linearGradient id=\"gibg\" gradientUnits=\"userSpaceOnUse\" x1=\"0\" y1=\"0\" x2=\"108\" y2=\"108\"><stop offset=\"0\" stop-color=\"#0A0F2C\"/><stop offset=\"1\" stop-color=\"#3A1B6E\"/></linearGradient></defs><rect width=\"108\" height=\"108\" rx=\"24\" fill=\"url(#gibg)\"/><path d=\"M26,54a28,28 0,1 1,56,0a28,28 0,1 1,-56,0zM40.56,50.27L40.56,61.47A2.24,2.24 0,0 0,45.04,61.47L45.04,50.27A2.24,2.24 0,0 0,40.56,50.27zM48.03,42.8L48.03,65.2A2.24,2.24 0,0 0,52.51,65.2L52.51,42.8A2.24,2.24 0,0 0,48.03,42.8zM55.49,46.53L55.49,59.6A2.24,2.24 0,0 0,59.97,59.6L59.97,46.53A2.24,2.24 0,0 0,55.49,46.53zM62.96,50.27L62.96,55.87A2.24,2.24 0,0 0,67.44,55.87L67.44,50.27A2.24,2.24 0,0 0,62.96,50.27z\" fill=\"#F5C542\" fill-rule=\"evenodd\"/><path d=\"M24,19L25.9,24.1L31,26L25.9,27.9L24,33L22.1,27.9L17,26L22.1,24.1z\" fill=\"#FFFFFF\"/><path d=\"M86,25L87.3,28.6L91,30L87.3,31.4L86,35L84.7,31.4L81,30L84.7,28.6z\" fill=\"#F5C542\"/><path d=\"M82,80L83.6,84.4L88,86L83.6,87.6L82,92L80.4,87.6L76,86L80.4,84.4z\" fill=\"#FFFFFF\"/><path d=\"M17.6,78a2.4,2.4 0,1 1,4.8,0a2.4,2.4 0,1 1,-4.8,0z\" fill=\"#FF6EC7\"/><path d=\"M89.8,58a2.2,2.2 0,1 1,4.4,0a2.2,2.2 0,1 1,-4.4,0z\" fill=\"#00E5FF\"/><path d=\"M28,92a2,2 0,1 1,4,0a2,2 0,1 1,-4,0z\" fill=\"#F5C542\"/><path d=\"M68,20a2,2 0,1 1,4,0a2,2 0,1 1,-4,0z\" fill=\"#FF6EC7\"/></svg>"},{"id":"birthday","name":tr("Urodziny", "Birthday"),"svg":"<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 108 108\"><defs><linearGradient id=\"gibg\" gradientUnits=\"userSpaceOnUse\" x1=\"0\" y1=\"0\" x2=\"108\" y2=\"108\"><stop offset=\"0\" stop-color=\"#1DB954\"/><stop offset=\"1\" stop-color=\"#0B5A37\"/></linearGradient></defs><rect width=\"108\" height=\"108\" rx=\"24\" fill=\"url(#gibg)\"/><path d=\"M26,62a28,28,0,1,1,56,0a28,28,0,1,1,-56,0zM40.56,58.27L40.56,69.47A2.24,2.24,0,0,0,45.04,69.47L45.04,58.27A2.24,2.24,0,0,0,40.56,58.27zM48.03,50.8L48.03,73.2A2.24,2.24,0,0,0,52.51,73.2L52.51,50.8A2.24,2.24,0,0,0,48.03,50.8zM55.49,54.53L55.49,67.6A2.24,2.24,0,0,0,59.97,67.6L59.97,54.53A2.24,2.24,0,0,0,55.49,54.53zM62.96,58.27L62.96,63.87A2.24,2.24,0,0,0,67.44,63.87L67.44,58.27A2.24,2.24,0,0,0,62.96,58.27z\" fill=\"#FFFFFF\" fill-rule=\"evenodd\"/><path d=\"M54,14L69,42L39,42z\" fill=\"#FFC107\"/><path d=\"M46.5,28L61.5,28L65,35L43,35z\" fill=\"#FF4081\"/><path d=\"M50.4,13.5a3.6,3.6 0,1 1,7.2,0a3.6,3.6 0,1 1,-7.2,0z\" fill=\"#FF4081\"/><path d=\"M19.4,24a2.6,2.6 0,1 1,5.2,0a2.6,2.6 0,1 1,-5.2,0z\" fill=\"#FF4081\"/><path d=\"M85.4,30a2.6,2.6 0,1 1,5.2,0a2.6,2.6 0,1 1,-5.2,0z\" fill=\"#FFC107\"/><path d=\"M87.4,82a2.6,2.6 0,1 1,5.2,0a2.6,2.6 0,1 1,-5.2,0z\" fill=\"#FF4081\"/><path d=\"M15.6,80a2.4,2.4 0,1 1,4.8,0a2.4,2.4 0,1 1,-4.8,0z\" fill=\"#FFC107\"/><path d=\"M84,14L85.1,16.9L88,18L85.1,19.1L84,22L82.9,19.1L80,18L82.9,16.9z\" fill=\"#FFFFFF\"/></svg>"},{"id":"independence","name":tr("Biało-czerwona", "Red and white"),"svg":"<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 108 108\"><defs><linearGradient id=\"gibg\" gradientUnits=\"userSpaceOnUse\" x1=\"0\" y1=\"0\" x2=\"108\" y2=\"108\"><stop offset=\"0\" stop-color=\"#E0173A\"/><stop offset=\"1\" stop-color=\"#8E0C23\"/></linearGradient></defs><rect width=\"108\" height=\"108\" rx=\"24\" fill=\"url(#gibg)\"/><path d=\"M26,54a28,28 0,1 1,56,0a28,28 0,1 1,-56,0zM40.56,50.27L40.56,61.47A2.24,2.24 0,0 0,45.04,61.47L45.04,50.27A2.24,2.24 0,0 0,40.56,50.27zM48.03,42.8L48.03,65.2A2.24,2.24 0,0 0,52.51,65.2L52.51,42.8A2.24,2.24 0,0 0,48.03,42.8zM55.49,46.53L55.49,59.6A2.24,2.24 0,0 0,59.97,59.6L59.97,46.53A2.24,2.24 0,0 0,55.49,46.53zM62.96,50.27L62.96,55.87A2.24,2.24 0,0 0,67.44,55.87L67.44,50.27A2.24,2.24 0,0 0,62.96,50.27z\" fill=\"#FFFFFF\" fill-rule=\"evenodd\"/><path d=\"M20,26L88,26\" fill=\"none\" stroke=\"#FFFFFF\" stroke-width=\"3\" opacity=\"0\"/><path d=\"M88,23L89.3,26.6L93,28L89.3,29.4L88,33L86.7,29.4L83,28L86.7,26.6z\" fill=\"#FFFFFF\"/><path d=\"M20,80L21.1,82.9L24,84L21.1,85.1L20,88L18.9,85.1L16,84L18.9,82.9z\" fill=\"#FFFFFF\"/></svg>"}],"occasions":[{"id":"newyear","name":tr("Sylwester i Nowy Rok", "New Year's Eve"),"rule":["fixed",12,31],"icon":"newyear","theme":"newyear"},{"id":"valentine","name":tr("Walentynki", "Valentine's Day"),"rule":["fixed",2,14],"icon":"valentine","theme":"valentine"},{"id":"easter","name":tr("Wielkanoc", "Easter"),"rule":["easter",0],"icon":"easter","theme":"las"},{"id":"music","name":tr("Dzień Muzyki", "Music Day"),"rule":["fixed",6,21],"icon":"neon","theme":"noir_neon"},{"id":"independence","name":tr("Dzień Niepodległości", "Independence Day"),"rule":["fixed",11,11],"icon":"independence","theme":"independence"},{"id":"halloween","name":"Halloween","rule":["fixed",10,31],"icon":"halloween","theme":"halloween"},{"id":"mikolajki","name":tr("Mikołajki", "St. Nicholas Day"),"rule":["fixed",12,6],"icon":"christmas","theme":"christmas"},{"id":"christmas","name":tr("Boże Narodzenie", "Christmas"),"rule":["fixed",12,24],"icon":"christmas","theme":"christmas"},{"id":"birthday","name":tr("Urodziny Piterfy", "Piterfy birthday"),"rule":["fixed",10,12],"icon":"birthday","theme":"birthday"}]};
  // piterfy-appearance-data:end

  // ── wygląd: dni okolicznościowe (±2 dni), motywy i ikony; ta sama logika co PiterfyOccasions.kt (testy: appearance-core.test.cjs) ──
  const appearanceCore=(()=>{
    const D=APPEARANCE_DATA;
    const epochDay=(y,m,d)=>{
      const yy=m<=2?y-1:y,era=Math.floor(yy/400),yoe=yy-era*400;
      const doy=Math.floor((153*(m+(m>2?-3:9))+2)/5)+d-1,doe=yoe*365+Math.floor(yoe/4)-Math.floor(yoe/100)+doy;
      return era*146097+doe-719468;
    };
    const easter=y=>{
      const a=y%19,b=Math.floor(y/100),c=y%100,d=Math.floor(b/4),e=b%4,f=Math.floor((b+8)/25),g=Math.floor((b-f+1)/3);
      const h=(19*a+b-d-g+15)%30,i=Math.floor(c/4),k=c%4,l=(32+2*e+2*i-h-k)%7,m=Math.floor((a+11*h+22*l)/451);
      return [Math.floor((h+l-7*m+114)/31),(h+l-7*m+114)%31+1];
    };
    const eventDay=(rule,y)=>rule[0]==='fixed'?epochDay(y,rule[1],rule[2]):(([m,d])=>epochDay(y,m,d))(easter(y))+rule[1];
    /** Okazja aktywna danego dnia (od `window` dni przed świętem do `window` dni po) albo null; przy zazębieniu wygrywa bliższa. */
    function active(y,m,d,list=D.occasions,window=D.window){
      const today=epochDay(y,m,d);let best=null;
      for(const o of list)for(let yy=y-1;yy<=y+1;yy++){
        const delta=today-eventDay(o.rule,yy);
        if(delta<-window||delta>window)continue;
        if(!best||Math.abs(delta)<Math.abs(best.daysFromEvent))best={occasion:o,daysFromEvent:delta};
      }
      return best;
    }
    /** Najbliższa przyszła okazja (od jutra): {occasion, inDays} do podpisu w oknie wyboru. */
    function next(y,m,d,list=D.occasions,window=D.window){
      const today=epochDay(y,m,d);let best=null;
      for(const o of list)for(let yy=y;yy<=y+1;yy++){
        const until=eventDay(o.rule,yy)-window-today;
        if(until>0&&(!best||until<best.inDays))best={occasion:o,inDays:until};
      }
      return best;
    }
    const theme=id=>D.themes.find(t=>t.id===id)||null;
    const icon=id=>D.icons.find(i=>i.id===id)||null;
    /** Motyw i ikona na dany dzień: okazja (gdy automat włączony) ma pierwszeństwo przed własnym wyborem. */
    function effective(prefs,y,m,d){
      const hit=prefs.auto===false?null:active(y,m,d);
      const themeId=hit?hit.occasion.theme:prefs.theme,iconId=hit?hit.occasion.icon:prefs.icon;
      return {theme:theme(themeId)?themeId:'classic',icon:icon(iconId)?iconId:'classic',occasion:hit?hit.occasion:null};
    }
    return {epochDay,easter,active,next,effective,theme,icon,data:D};
  })();
  // ── inteligentne odtwarzanie: czysty rdzeń wyboru (bez sieci, testowany w smart-core.test.cjs) ──
  // Wzorem są ostatnio grane utwory (nie tylko bieżący), podobieństwa z kilku źródeł się sumują, wykonawcy z ostatniej
  // chwili są wyciszani, a utwory losuje się ważonym losowaniem, nie biorąc zawsze początku listy.
  const smartCore=(()=>{
    const fold=s=>String(s||'').normalize('NFKD').replace(/[̀-ͯ]/g,'').toLowerCase().replace(/[^a-z0-9]+/g,' ').trim();
    const artistKey=s=>fold(String(typeof s==='string'?s:s?.artist||'').split(/\s*(?:,|;|&|\bfeat\.?|\bft\.?|\bx\b)\s*/i)[0]);
    const songKey=s=>artistKey(s)+'|'+fold(String(s?.title||'').replace(/\s*[\(\[].*?[\)\]]\s*/g,' '));
    const DAY=864e5, MEMORY_DAYS=14, MEMORY_MAX=600;
    /** Do kilku ostatnich wykonawców (najnowszy pierwszy), z których pytamy o podobne utwory. */
    function seeds(history,max=4,skipped){
      const pick=list=>{
        const out=[],seen=new Set();
        for(const song of list||[]){
          const key=artistKey(song);
          if(!key||seen.has(key))continue;
          seen.add(key);out.push(song);
          if(out.length>=max)break;
        }
        return out;
      };
      // pominięte utwory nie są wzorami; gdy nic by nie zostało, działa jak dawniej (cała historia)
      const kept=skipped&&skipped.size?(history||[]).filter(song=>!skipped.has(song?.id||song?.trackId)):history;
      const out=pick(kept);
      return out.length?out:pick(history);
    }
    /** Sumuje listy podobnych utworów: utwór polecany przez kilka wzorów dostaje większą wagę (`hits`). */
    function merge(lists){
      const byId=new Map();
      lists.forEach((songs,source)=>{
        (songs||[]).forEach((song,rank)=>{
          if(!song?.id)return;
          const row=byId.get(song.id)||{song,hits:0,sources:new Set(),best:rank};
          if(!row.sources.has(source)){row.sources.add(source);row.hits+=1;}
          row.best=Math.min(row.best,rank);
          byId.set(song.id,row);
        });
      });
      return [...byId.values()];
    }
    /** Pamięć „już to było”: {id: czas} z ostatnich dni, ograniczona liczbą wpisów. */
    function remember(memory,ids,now=Date.now()){
      const next={...(memory||{})};
      for(const id of ids)if(id)next[id]=now;
      const live=Object.entries(next).filter(([,at])=>now-at<MEMORY_DAYS*DAY).sort((a,b)=>b[1]-a[1]).slice(0,MEMORY_MAX);
      return Object.fromEntries(live);
    }
    function recentIds(memory,now=Date.now(),days=7){return new Set(Object.entries(memory||{}).filter(([,at])=>now-at<days*DAY).map(([id])=>id));}
    // ── pominięcia jako sygnał ──
    // Wpis odsłuchu: {id, artist(Key), playedMs, durationMs, endedBy:'auto'|'manual'}. POMINIĘCIE = ręczna zmiana przed
    // min(30 s, 20% utworu); DOSŁUCHANY = naturalny koniec albo ≥ 80% odegrane. Stan: {skipped:{id:czas}, artists:{klucz:{skips,at}}}.
    const SKIP_MS=30000,SKIPPED_DAYS=30,SKIPPED_MAX=300,ARTISTS_MAX=200,ONE_SKIP_DAYS=3,TWO_SKIPS_DAYS=14;
    function classify(rec){
      const played=Number(rec?.playedMs)||0,dur=Number(rec?.durationMs)||0;
      if(rec?.endedBy==='auto'||(dur>0&&played>=0.8*dur))return 'completed';
      const limit=dur>0?Math.min(SKIP_MS,0.2*dur):SKIP_MS;
      return rec?.endedBy==='manual'&&played<limit?'skip':'neither';
    }
    const emptyListens=()=>({skipped:{},artists:{}});
    function artistExpired(a,now){return now-(Number(a.at)||0)>=(a.skips>=2?TWO_SKIPS_DAYS:ONE_SKIP_DAYS)*DAY;}
    /** Czyści stan z przeterminowanych wpisów i trzyma go w limicie (najnowsze zostają). */
    function normalizeListens(raw,now=Date.now()){
      const skipped=Object.entries(raw?.skipped&&typeof raw.skipped==='object'?raw.skipped:{})
        .filter(([id,at])=>id&&Number.isFinite(Number(at))&&now-Number(at)<SKIPPED_DAYS*DAY)
        .sort((a,b)=>b[1]-a[1]).slice(0,SKIPPED_MAX).map(([id,at])=>[id,Number(at)]);
      const artists=Object.entries(raw?.artists&&typeof raw.artists==='object'?raw.artists:{})
        .map(([key,a])=>[key,{skips:Math.max(0,Math.floor(Number(a?.skips)||0)),at:Number(a?.at)||0}])
        .filter(([key,a])=>key&&a.skips>0&&!artistExpired(a,now))
        .sort((a,b)=>b[1].at-a[1].at).slice(0,ARTISTS_MAX);
      return {skipped:Object.fromEntries(skipped),artists:Object.fromEntries(artists)};
    }
    /** Nowy stan po jednym odsłuchu (czysta funkcja, jawny czas). Dosłuchany utwór zdejmuje wyciszenie wykonawcy. */
    function recordListen(state,rec,now=Date.now()){
      const next=normalizeListens(state,now),kind=classify(rec),key=rec?.artist?artistKey(rec.artist):'';
      if(kind==='skip'){
        if(rec.id)next.skipped[rec.id]=now;
        if(key){
          const cur=next.artists[key];
          next.artists[key]={skips:(cur?cur.skips:0)+1,at:now};
        }
      }else if(kind==='completed'&&key){
        delete next.artists[key];
      }
      return normalizeListens(next,now);
    }
    /** „Mniej takich” z poleconego utworu: jak dwa pominięcia z rzędu (wykonawca ×0,15 przez 14 dni) i utwór wraca dopiero po 30 dniach.
     *  Czysta funkcja z jawnym czasem; zwraca nowy stan (poprzedni zostaje do cofnięcia). */
    function dislike(state,rec,now=Date.now()){
      const next=normalizeListens(state,now),key=rec?.artist?artistKey(rec.artist):'';
      if(rec?.id)next.skipped[rec.id]=now;
      if(key){
        const cur=next.artists[key];
        next.artists[key]={skips:Math.max(2,(cur?cur.skips:0)+1),at:now};
      }
      return normalizeListens(next,now);
    }
    function skippedIds(state,now=Date.now()){
      return new Set(Object.entries(state?.skipped||{}).filter(([,at])=>now-Number(at)<SKIPPED_DAYS*DAY).map(([id])=>id));
    }
    /** 1 pominięcie → ×0,6 przez 3 dni; 2 z rzędu (bez dosłuchania między nimi) → ×0,15 przez 14 dni. */
    function artistFactor(state,key,now=Date.now()){
      const a=state?.artists?.[key];
      if(!a||!key||artistExpired(a,now))return 1;
      return a.skips>=2?0.15:0.6;
    }
    /** Co ile utworów wstawiać polecony: z wyników ostatnich 6 odegranych poleconych ('skip'|'completed'|'neither'). */
    function nextEvery(outcomes){
      const last=(outcomes||[]).slice(-6);
      if(!last.length)return 3;
      const rate=last.filter(o=>o==='skip').length/last.length;
      if(rate>=0.5)return 5;
      if(rate<=0.15&&last.length>=4)return 2;
      return 3;
    }
    const ratingOf=song=>{const r=Number(song?.userRating!==undefined?song.userRating:song?.rating);return Number.isFinite(r)?r:0;};
    function weight(row,ctx){
      const song=row.song,artist=artistKey(song),n=Math.max(1,ctx.size);
      let w=1+0.6*(row.hits-1)+0.5*(1-Math.min(row.best,40)/40);
      if(row.rank!==undefined)w+=0.8*(1-row.rank/n);                      // wyższe miejsce w rankingu gustu
      const novelty=(ctx.exploration-50)/50,played=Number(song.playCount)>0;
      w+=novelty*(played?-0.3:0.6);                                      // suwak odkrywania: więcej nowych albo znajomych
      const rating=ratingOf(song);
      if(song.starred||rating>=4)w+=0.7;                                  // gwiazdka albo 4–5★ (raz, nie podwójnie)
      if(rating===2)w*=0.8;
      const age=ctx.artists.indexOf(artist);
      if(age>=0)w*=age<6?0.12:0.45;                                       // ten wykonawca grał przed chwilą
      w*=artistFactor(ctx.listens,artist,ctx.now);                        // pominięcia wykonawcy
      if(ctx.flow){try{const k=Number(ctx.flow(song));if(Number.isFinite(k)&&k>0)w*=k;}catch(_){/* płynność jest dodatkiem */}}   // energia, tempo i tonacja (dj-core.js)
      const genre=fold(song.genre);
      if(genre&&ctx.genreRun>=3&&genre===ctx.lastGenre)w*=0.6;           // nie utknij w jednym gatunku
      return Math.max(w,0.01);
    }
    /**
     * candidates: [{song,hits,best,rank?}] z `merge`; ctx.history: ostatnio grane (najnowsze pierwsze);
     * ctx.queue: id utworów w kolejce; ctx.recent: Set id z pamięci; exploration 0–100.
     * flow (opcjonalnie): song → mnożnik wagi (PiterfyDjCore.flowFactor względem ostatnio granego); bez niego wybór jest taki jak dotąd.
     */
    function pick({candidates,history=[],queue=[],recent=new Set(),count=5,exploration=50,maxPerArtist=1,rng=Math.random,listens=null,now=Date.now(),flow=null}){
      const inQueue=new Set(queue),played=new Set(history.map(s=>s.id)),titles=new Set(history.map(songKey));
      const skipped=skippedIds(listens,now);
      const seen=new Set();
      const pool=candidates.filter(row=>{
        const s=row.song;
        if(!s?.id||inQueue.has(s.id)||played.has(s.id)||recent.has(s.id)||skipped.has(s.id)||ratingOf(s)===1||podcast(s))return false;
        const key=songKey(s);
        if(titles.has(key)||seen.has(key))return false;
        seen.add(key);return true;
      });
      const artists=[];for(const s of history){const a=artistKey(s);if(!artists.includes(a))artists.push(a);}
      const genres=history.map(s=>fold(s.genre)),lastGenre=genres[0]||'';
      let genreRun=0;for(const g of genres){if(g&&g===lastGenre)genreRun++;else break;}
      const ctx={size:pool.length,exploration:Math.max(0,Math.min(100,Number(exploration))),artists,lastGenre,genreRun,listens,now,flow};
      // ważone losowanie bez zwracania (Efraimidis–Spirakis): klucz = u^(1/w)
      const keyed=pool.map(row=>({row,key:Math.pow(Math.max(rng(),1e-9),1/weight(row,ctx))})).sort((a,b)=>b.key-a.key);
      const limit=Math.max(1,pool.length<count*2?maxPerArtist+1:maxPerArtist);
      const out=[],per=new Map();
      for(const {row} of keyed){
        const a=artistKey(row.song);
        if((per.get(a)||0)>=limit)continue;
        per.set(a,(per.get(a)||0)+1);out.push(row.song);
        if(out.length>=count)break;
      }
      return out;
    }
    return {artistKey,songKey,seeds,merge,remember,recentIds,pick,classify,emptyListens,normalizeListens,recordListen,dislike,skippedIds,artistFactor,nextEvery};
  })();
  if(typeof module==='object'&&module.exports){module.exports={protectedQueue,queueIndex,smart:smartCore,appearance:appearanceCore};return;}
  if (window.PiterfyLibrary) return;
  let store, dialog, account = '', preferences = {}, previous, lastSave = 0, generation = 0;
  let applyingQueue = false, seekGuard = 0, saving = false, checkedAlbum = '', coverSource = '';
  const preparedRecords=new Map();let preparedIdentity='';
  let prefixJob=null,prefixId='',prefixOwner='';
  async function prefetchNextAudio(){
    const owner=identity(),player=findStore()?.getState().player;
    if(prefixOwner!==owner||window.PiterfyPlayback?.current()?.remote||navigator.connection?.saveData){prefixJob?.abort();prefixJob=null;prefixId='';prefixOwner=owner;return;}
    const queue=player?.queue||[],index=queue.findIndex(t=>t.uuid===player.current?.uuid),track=queue[index+1];
    if(!track||track.isRadio||podcast(track.song)||track.uuid===prefixId||prefixJob||!audio()||audio().paused)return;
    prefixId=track.uuid;const controller=new AbortController();prefixJob=controller;
    const timer=setTimeout(()=>controller.abort(),7000);
    try{
      const raw=typeof track.musicSrc==='function'?await track.musicSrc():track.musicSrc;
      const url=new URL(raw,location.href);
      if(owner!==identity()||url.origin!==location.origin||!/^\/rest\/(stream|getTranscodeStream)(\.view)?$/.test(url.pathname))return;
      const response=await fetch(url,{headers:{Range:'bytes=0-524287'},signal:controller.signal,cache:'default'});
      if(!response.ok)return;
      const reader=response.body.getReader();let bytes=0;
      while(bytes<524288){const chunk=await reader.read();if(chunk.done)break;bytes+=chunk.value.byteLength;}
      await reader.cancel();
    }catch(_){}finally{clearTimeout(timer);if(prefixJob===controller)prefixJob=null;}
  }
  setInterval(prefetchNextAudio,4000);
  const audio = () => document.querySelector('audio.music-player-audio');
  const identity = () => localStorage.getItem('username') || '';
  const queueKey = kind => 'piterfy.queue.v1:' + account + ':' + kind;
  function findStore() {
    if (store) return store;
    const root = document.getElementById('root');
    if (!root) return;
    const key = Object.keys(root).find(k => k.startsWith('__reactContainer$'));
    const legacy = root._reactRootContainer;
    const stack = [legacy ? (legacy._internalRoot || legacy).current : key && root[key]];
    for (let i=0; stack.length && i<20000; i++) {
      const fiber=stack.pop(); if(!fiber) continue;
      if(fiber.memoizedProps?.store?.getState?.().player) return (store=fiber.memoizedProps.store);
      if(fiber.child) stack.push(fiber.child); if(fiber.sibling) stack.push(fiber.sibling);
    }
  }
  async function api(body) {
    const user=identity();
    if(!user || !localStorage.getItem('token')) throw Error(tr('Zaloguj się w Piterfy.', 'Sign in to Piterfy.'));
    const response=await fetch('/piterfy-api/connect/library',{method:'POST',cache:'no-store',
      headers:{'Content-Type':'application/json','X-ND-Authorization':'Bearer '+localStorage.getItem('token')},
      body:JSON.stringify(body),signal:AbortSignal.timeout(12000)});
    if(!response.ok) throw Error(tr('Nie udało się połączyć. Spróbuj ponownie.', 'Could not connect. Try again.'));
    const result=await response.json(); if(user!==identity()) throw Error(tr('Zmieniono konto.', 'The account has changed.'));
    if(result.exploration!==undefined) preferences=result;
    return result;
  }
  async function subsonic(command,extra={}) {
    const params=new URLSearchParams({u:identity(),t:localStorage.getItem('subsonic-token')||'',
      s:localStorage.getItem('subsonic-salt')||'',v:'1.16.1',c:'Piterfy',f:'json',...extra});
    const response=await fetch('/rest/'+command+'?'+params,{signal:AbortSignal.timeout(12000),cache:'no-store'});
    if(!response.ok)throw Error(tr('Nie można pobrać biblioteki.', 'Could not load the library.'));
    const result=(await response.json())['subsonic-response'];
    if(result?.status!=='ok')throw Error(tr('Nie można pobrać biblioteki.', 'Could not load the library.'));
    return result;
  }
  async function rankSongs(songs) {
    const unique=[...new Map(songs.filter(s=>s?.id&&!podcast(s)).map(s=>[s.id,s])).values()].slice(0,1000);
    const ranked=await api({action:'rank',items:unique.map(s=>({id:s.id,artist:s.artist||'',genre:s.genre||'',familiar:Number(s.playCount)>0}))});
    const byId=new Map(unique.map(s=>[s.id,s]));
    return ranked.items.map(row=>({...byId.get(row.id),piterfyReason:row.reason}));
  }

  // ── wygląd (przeglądarka): zastosowanie motywu i ikony oraz okno wyboru ──
  const APPEARANCE_KEY='pf-appearance';
  function appearancePrefs(){
    const base={auto:true,theme:'classic',icon:'classic'};
    try{return {...base,...JSON.parse(localStorage.getItem(APPEARANCE_KEY)||'{}')};}catch(_){return base;}
  }
  function saveAppearance(prefs){try{localStorage.setItem(APPEARANCE_KEY,JSON.stringify(prefs));}catch(_){/* bez zapisu działa do odświeżenia */}}
  function currentAppearance(){const d=new Date();return appearanceCore.effective(appearancePrefs(),d.getFullYear(),d.getMonth()+1,d.getDate());}
  function faviconHref(){
    const e=currentAppearance();if(e.icon==='classic')return '';
    const i=appearanceCore.icon(e.icon);return i?'data:image/svg+xml,'+encodeURIComponent(i.svg):'';
  }
  let appliedAppearance='';
  function applyAppearance(force){
    const e=currentAppearance(),key=e.theme+'|'+e.icon;
    if(!force&&key===appliedAppearance)return;
    appliedAppearance=key;
    const root=document.documentElement;
    if(e.theme==='classic')root.removeAttribute('data-pf-theme');else root.setAttribute('data-pf-theme',e.theme);
    const href=faviconHref();
    document.querySelectorAll('link[rel~="icon"]').forEach(l=>{l.setAttribute('href',href||'/piterfy-ui/logo.svg');l.setAttribute('type','image/svg+xml');});
    const meta=appearanceCore.theme(e.theme);
    document.querySelectorAll('meta[name="theme-color"]').forEach(m=>m.setAttribute('content',meta?meta.bg:'#000000'));
  }
  function occasionNote(){
    const d=new Date(),y=d.getFullYear(),m=d.getMonth()+1,day=d.getDate(),hit=appearanceCore.active(y,m,day);
    if(hit)return tr('Dziś: ', 'Today: ')+hit.occasion.name;
    const n=appearanceCore.next(y,m,day);if(!n)return '';
    const when=new Date(d.getFullYear(),d.getMonth(),day+n.inDays);
    return tr('Najbliższa okazja: '+n.occasion.name+' (od '+when.getDate()+'.'+String(when.getMonth()+1).padStart(2,'0')+')', 'Next occasion: '+n.occasion.name+' (from '+when.toLocaleDateString('en-GB',{day:'numeric',month:'short'})+')');
  }
  function openAppearance(){
    document.querySelector('.pf-ap-dialog')?.remove();
    const dlg=el('dialog','',document.body,'pf-ap-dialog');
    const render=()=>{
      dlg.replaceChildren();
      const prefs=appearancePrefs(),eff=currentAppearance();
      el('h2',tr('Wygląd Piterfy', 'Piterfy look'),dlg);
      window.PiterfyPrefs?.preview(dlg);  // podgląd na żywo (appearance.js)
      const auto=el('label','',dlg,'pf-ap-auto'),box=el('input','',auto);box.type='checkbox';box.checked=prefs.auto!==false;
      const labels=el('span','',auto);el('strong',tr('Automatycznie w dni okolicznościowe', 'Switch automatically on special days'),labels);
      el('small',tr('Od 2 dni przed do 2 dni po święcie motyw i ikona zmieniają się same', 'From 2 days before to 2 days after a holiday the theme and icon change by themselves'),labels);
      box.addEventListener('change',()=>{saveAppearance({...appearancePrefs(),auto:box.checked});applyAppearance(true);render();});
      const note=occasionNote();if(note)el('p',note,dlg,'pf-ap-note');
      window.PiterfyGlass?.section(dlg);  // Liquid Glass: włącznik i siła (glass.js)
      window.PiterfyGlass?.coverSection(dlg);  // Kolory z okładki (glass.js)
      window.PiterfyPrefs?.section(dlg);  // ruch, wibracje, czerń, rozmiar tekstu, gęstość (appearance.js)
      el('h3',tr('Motywy', 'Themes'),dlg);
      const themes=el('div','',dlg,'pf-ap-grid');
      const pick=(group,id)=>{saveAppearance({...appearancePrefs(),[group]:id});applyAppearance(true);render();};
      const classic=el('button','',themes,'pf-ap-card'+(prefs.theme==='classic'?' pf-sel':''));classic.type='button';
      classic.style.cssText='--c0:#000;--c1:#1db954;--c2:#a4edc2;--ct:#fff';
      el('span','',classic,'pf-ap-chips');el('b','Piterfy',classic);classic.addEventListener('click',()=>pick('theme','classic'));
      for(const t of appearanceCore.data.themes){
        const card=el('button','',themes,'pf-ap-card'+(prefs.theme===t.id?' pf-sel':''));card.type='button';
        card.style.cssText='--c0:'+t.bg+';--c1:'+t.accent+';--c2:'+t.accent2+';--ct:'+t.text;
        el('span','',card,'pf-ap-chips');el('b',t.name,card);card.addEventListener('click',()=>pick('theme',t.id));
      }
      el('h3',tr('Ikony (karta przeglądarki)', 'Icons (browser tab)'),dlg);
      const icons=el('div','',dlg,'pf-ap-grid pf-ap-icons');
      for(const i of appearanceCore.data.icons){
        const card=el('button','',icons,'pf-ap-icon'+(prefs.icon===i.id?' pf-sel':''));card.type='button';
        const img=el('img','',card);img.alt='';img.src='data:image/svg+xml,'+encodeURIComponent(i.svg);
        el('b',i.name,card);card.addEventListener('click',()=>pick('icon',i.id));
      }
      if(eff.occasion&&prefs.auto!==false)el('p',tr('Dziś działa motyw i ikona okolicznościowa. Twój wybór zadziała po święcie albo po wyłączeniu automatu.', 'A holiday theme and icon are active today. Your choice applies after the holiday or when you turn the automatic mode off.'),dlg,'pf-ap-note');
      const close=el('button',tr('Gotowe', 'Done'),dlg,'pf-library-button');close.type='button';close.addEventListener('click',()=>dlg.close());
    };
    dlg.addEventListener('close',()=>dlg.remove(),{once:true});
    render();dlg.showModal();
  }
  window.PiterfyAppearance={faviconHref,apply:applyAppearance,open:openAppearance,current:currentAppearance};
  applyAppearance(true);
  setInterval(()=>applyAppearance(false),60000);  // zmiana dnia o północy

  window.PiterfyLibrary={smart:smartCore, rankSongs, play, prefetch:records, queue:openQueue, downloads:openDownloads, feedback:vote, exploration:()=>preferences.exploration??50, candidates:()=>subsonic('getRandomSongs',{size:100}).then(r=>r.randomSongs?.song||[])};
  window.PiterfyLibrary.store=()=>findStore();  // feel.js: porównuje kolejkę przed/po zmianie i cofa ją (PLAYER_SYNC_QUEUE)
  const djScript=document.createElement('script');djScript.src='/piterfy-ui/dj.js?v='+encodeURIComponent(new URL(document.currentScript?.src||location.href).searchParams.get('v')||Date.now());document.head.append(djScript);
  async function records(songs) {
    const owner=identity();if(preparedIdentity!==owner){preparedRecords.clear();preparedIdentity=owner;}
    const missing=songs.filter(s=>!preparedRecords.has(s.id)||Date.now()-preparedRecords.get(s.id).at>600000);
    const byId=new Map();
    for(let offset=0;offset<missing.length;offset+=40){
      const response=await fetch('/api/song?'+missing.slice(offset,offset+40).map(s=>'id='+encodeURIComponent(s.id)).join('&'),{
        headers:{'X-ND-Authorization':'Bearer '+localStorage.getItem('token')},signal:AbortSignal.timeout(12000)});
      if(!response.ok)throw Error(tr('Nie można przygotować kolejki.', 'Could not prepare the queue.'));
      for(const song of await response.json())byId.set(song.id,song);
    }
    if(owner!==identity())return [];
    for(const [id,song] of byId)preparedRecords.set(id,{song,at:Date.now()});
    while(preparedRecords.size>120)preparedRecords.delete(preparedRecords.keys().next().value);
    return songs.map(s=>preparedRecords.get(s.id)?.song).filter(Boolean);
  }
  function saveQueue(player=findStore()?.getState().player) {
    const element=audio();if(!player?.current?.song || !element || player.current.isRadio || applyingQueue)return;
    const kind=podcast(player.current.song)?'podcasts':'music';
    const queue=player.queue.filter(s=>!s.isRadio&&podcast(s.song)===(kind==='podcasts'));
    const index=queue.findIndex(s=>s.uuid===player.current.uuid);
    if(index<0)return;
    const start=Math.max(0,index-100);
    try{localStorage.setItem(queueKey(kind),JSON.stringify({ids:queue.slice(start,start+500).map(s=>s.trackId),index:index-start,position:element.currentTime,at:Date.now()}));}catch(_){}
  }
  async function play(songs,index=0,position=0,protect=false) {
    if(window.PiterfyPlayback?.current()?.remote)throw Error(tr('Najpierw wybierz „Przenieś tutaj” w Connect.', 'Choose “Move here” in Connect first.'));
    if(protect&&songs.length){
      const wanted=songs[index]?.id,player=findStore()?.getState().player;
      songs=protectedQueue(songs,player?.queue||[],player?.queue[queueIndex(player.queue,player.current?.uuid,player.savedPlayIndex)]?.uuid,preferences.pins||[]);index=Math.max(0,songs.findIndex(s=>s.id===wanted));
    }
    saveQueue();window.PiterfyCrossfade?.cancel();
    const token=generation, s=findStore();if(!s)throw Error(tr('Odtwarzacz nie jest jeszcze gotowy.', 'The player is not ready yet.'));
    const fresh=await records(songs);if(token!==generation)return;
    if(!fresh.length)throw Error(tr('Brak dostępnych utworów.', 'No songs available.'));
    const data=Object.fromEntries(fresh.map((song,i)=>['pf_'+i,song]));
    const wanted=songs[index]?.id;
    const found=fresh.findIndex(song=>song.id===wanted);
    const target=found>=0?found:0;applyingQueue=true;
    s.dispatch({type:'PLAYER_PLAY_TRACKS',data,id:'pf_'+target});
    const expected=s.getState().player.queue[target]?.uuid;
    const deadline=performance.now()+10000;
    const wait=setInterval(()=>{
      if(token!==generation||performance.now()>deadline){clearInterval(wait);applyingQueue=false;return;}
      if(s.getState().player.current?.uuid===expected&&audio()?.readyState>=1){
        clearInterval(wait);if(position>0)audio().currentTime=position;applyingQueue=false;
      }
    },80);
  }
  async function restore(kind) {
    const saved=JSON.parse(localStorage.getItem(queueKey(kind))||'{}');
    if(!saved.ids?.length)throw Error(tr('Ta kolejka jest jeszcze pusta.', 'This queue is still empty.'));
    await play(saved.ids.map(id=>({id})),saved.index,saved.position);
  }
  function el(tag,text,parent,cls) {
    const node=document.createElement(tag);if(text)node.textContent=text;if(cls)node.className=cls;parent?.append(node);return node;
  }
  function button(parent,text,handler,cls='pf-library-button') {
    const node=el('button',text,parent,cls);node.type='button';node.addEventListener('click',handler);
    for(const kind of ['keydown','keyup'])node.addEventListener(kind,event=>{if(event.key===' '||event.key==='Enter')event.stopPropagation();});
    return node;
  }
  function mobileBar() {
    let bar=document.querySelector('.pf-mobile-bar');
    const player=findStore()?.getState().player;
    if(!matchMedia('(max-width:809px)').matches||!player?.queue?.length){bar?.remove();return;}
    if(!bar){
      bar=el('div','',document.body,'pf-mobile-bar');
      const open=button(bar,'',()=>{
        if(window.PiterfyPlayback?.current()?.remote)document.getElementById('pf-connect-button')?.click();
        else {
          const controller=document.querySelector('.music-player-controller');
          if(!controller)return;
          // The native mini controller opens on drag-stop, rather than click.
          const point=controller.getBoundingClientRect();
          const event={bubbles:true,button:0,clientX:point.x+1,clientY:point.y+1};
          controller.dispatchEvent(new MouseEvent('mousedown',event));
          document.dispatchEvent(new MouseEvent('mouseup',event));
          controller.click();
        }
      },'pf-mobile-track');
      const art=el('img','',open);art.alt='';
      const labels=el('span','',open);el('strong','',labels);el('small','',labels);
      button(bar,'',()=>{
        const state=window.PiterfyPlayback?.current();
        const playing=state?.remote?state.playing:!!audio()&&!audio().paused;
        const action=playing?'pause':'play';
        const result=window.PiterfyPlayback?window.PiterfyPlayback.control(action):(action==='play'?audio()?.play():audio()?.pause());
        Promise.resolve(result).then(mobileBar).catch(()=>{});
      },'pf-mobile-play');
      const next=button(bar,'',()=>window.PiterfyPlayback?.control('next'),'pf-mobile-next');next.setAttribute('aria-label',tr('Następny utwór', 'Next song'));next.title=tr('Następny utwór', 'Next song');
      const queue=button(bar,'☷',openQueue,'pf-mobile-next');queue.setAttribute('aria-label',tr('Edytuj kolejkę', 'Edit queue'));
      const icon=document.createElementNS('http://www.w3.org/2000/svg','svg');icon.setAttribute('viewBox','0 0 24 24');icon.setAttribute('aria-hidden','true');const path=document.createElementNS(icon.namespaceURI,'path');path.setAttribute('d','M6 18l8.5-6L6 6v12zM16 6v12h2V6h-2z');path.setAttribute('fill','currentColor');icon.append(path);next.append(icon);
    }
    const remote=window.PiterfyPlayback?.current();
    const item=player.current?.song?player.current:player.queue[player.savedPlayIndex||0];
    const song=remote?.remote?remote:item?.song;
    if(!song)return;
    bar.hidden=!!document.querySelector('.react-jinke-music-player-mobile');
    const open=bar.querySelector('.pf-mobile-track');
    open.setAttribute('aria-label',tr('Otwórz odtwarzacz: ', 'Open player: ')+(song.title||''));
    open.querySelector('strong').textContent=song.title||tr('Wybierz utwór', 'Choose a song');
    open.querySelector('small').textContent=song.artist||'';
    const cover=!remote?.remote&&item?.cover;
    const art=open.querySelector('img');
    const holder=!cover&&window.PiterfyCoverCore?window.PiterfyCoverCore.dataUri({title:song.album||song.title||'',kind:window.PiterfyMediaKinds&&window.PiterfyMediaKinds.isPodcast(song)?'podcast':'music'}):'';  // brak okładki: zamiennik zamiast pustego miejsca
    const shown=cover||holder;art.hidden=!shown;
    if(shown&&art.getAttribute('src')!==shown)art.src=shown;
    const playing=remote?.remote?remote.playing:!!audio()&&!audio().paused;
    const control=bar.querySelector('.pf-mobile-play');control.textContent=playing?'❚❚':'▶';
    control.setAttribute('aria-label',playing?tr('Wstrzymaj', 'Pause'):tr('Odtwarzaj', 'Play'));
  }
  function message(text) {const node=dialog?.querySelector('[role=status]');if(node)node.textContent=text;}
  let queueDialog,queueUndo=null;
  function openDownloads(){
    const panel=el('dialog','',document.body,'pf-library-dialog');panel.setAttribute('aria-label',tr('Pobieranie i gotowe bloki', 'Downloads and ready blocks'));
    const head=el('header','',panel,'pf-library-heading');el('h2',tr('Pobieranie i gotowe bloki', 'Downloads and ready blocks'),head);button(head,tr('Zamknij', 'Close'),()=>panel.close());
    el('p',tr('Tutaj sprawdzisz przygotowanie muzyki na serwerze. Pobrania offline telefonu znajdziesz w aplikacji: Pobrane → Centrum pobierania.', 'See how the server is preparing your music. Offline downloads on your phone are in the app: Downloads → Download centre.'),panel,'pf-library-muted');
    const rows=el('div','',panel);const notice=el('p','',panel);notice.setAttribute('role','status');let sig='';
    function render(){
      if(!panel.open)return;const states=window.PiterfyDJ?.statuses?.()||[];const next=JSON.stringify(states);if(next===sig)return;sig=next;rows.replaceChildren();
      for(const state of states){
        const card=el('section','',rows,'pf-dj-card');el('h3',state.mode==='dj'?'Piterfy DJ':tr('Odkrywaj · nowe utwory', 'Discover · new songs'),card);
        const p=state.progress||{},labels={queued:tr('W kolejce', 'Queued'),matching:tr('Dobieranie muzyki', 'Choosing music'),searching:tr('Wyszukiwanie', 'Searching'),downloading:tr('Pobieranie na serwer', 'Downloading to the server'),importing:tr('Dodawanie do biblioteki', 'Adding to the library'),voice:tr('Przygotowanie zapowiedzi', 'Preparing the introduction'),ready:tr('Gotowe', 'Ready'),unavailable:tr('Nie udało się przygotować', 'Could not prepare'),hourly_limit:tr('Osiągnięto godzinny limit pobierania', 'Hourly download limit reached')};
        el('p',tr(`Gotowe bloki: ${state.buffer?.ready||0}/2 · inne klimaty: ${state.buffer?.alternatives?.length||0}`, `Blocks ready: ${state.buffer?.ready||0}/2 · other moods: ${state.buffer?.alternatives?.length||0}`),card);
        const progress=el('progress','',card);progress.max=100;progress.value=Math.max(0,Math.min(100,Number(p.percent)||0));progress.setAttribute('aria-label',tr('Postęp przygotowania '+(state.mode==='dj'?'DJ':'Odkrywaj'), (state.mode==='dj'?'DJ':'Discover')+' preparation progress'));
        const stage=p.stage==='unavailable'&&state.buffer?.ready?tr('Zapas gotowy do odsłuchu. Nowe odkrycia chwilowo niedostępne.', 'Blocks are ready to play. New discoveries are temporarily unavailable.'):labels[p.stage]||tr('Zapas przygotowuje się w tle', 'Preparing in the background');
        el('p',stage+(p.total?tr(` · ${p.completed||0}/${p.total} plików`, ` · ${p.completed||0}/${p.total} files`):''),card,'pf-library-muted');
        if(p.failed)el('p',tr(`Nieudane pliki: ${p.failed}. Gotowy zapas nadal możesz odtworzyć.`, `Failed files: ${p.failed}. You can still play the blocks that are ready.`),card,'pf-library-muted');
        button(card,tr('Otwórz '+(state.mode==='dj'?'DJ':'Odkrywaj'), 'Open '+(state.mode==='dj'?'DJ':'Discover')),()=>{panel.close();window.PiterfyDJ.open(state.mode);});
        button(card,tr('Sprawdź ponownie', 'Check again'),async()=>{try{await window.PiterfyDJ.refreshBuffer(state.mode);notice.textContent=tr('Sprawdzono przygotowanie. Pobieranie działa w ramach limitów serwera.', 'Checked. Downloads run within the server limits.');render();}catch(e){notice.textContent=e.message;}});
      }
      if(!states.length)notice.textContent=tr('Uruchom DJ lub Odkrywaj, aby przygotować zapas muzyki.', 'Start DJ or Discover to prepare some music.');
    }
    panel.addEventListener('close',()=>{clearInterval(poll);panel.remove();},{once:true});panel.showModal();render();const poll=setInterval(render,2000);
  }
  function queueSnapshot(){
    const remote=window.PiterfyPlayback?.remoteQueue?.();
    if(remote)return {...remote,remote:true,keys:remote.items.map(s=>s.id)};
    const p=findStore()?.getState().player,items=p?.queue||[];
    return {items,index:queueIndex(items,p?.current?.uuid,p?.savedPlayIndex),keys:items.map(s=>s.uuid),remote:false};
  }
  async function editQueue(action,from,to,expected){
    const q=queueSnapshot();
    if(JSON.stringify(q.keys)!==JSON.stringify(expected.keys)||q.remote!==expected.remote||q.remote&&q.version!==expected.version)throw Error(tr('Kolejka się zmieniła. Spróbuj ponownie.', 'The queue has changed. Try again.'));
    if(q.remote){const result=await window.PiterfyPlayback.editQueue(action,{from,to,expected:q.version});if(action==='remove')queueUndo={song:q.items[from],at:from,remote:true,version:result.version,remaining:result.items.map(s=>s.id),account:identity()};return;}
    const p=findStore().getState().player,items=[...q.items];
    if(action==='remove'){
      if(from===q.index)throw Error(tr('Bieżący utwór pozostaje w kolejce. Najpierw wybierz następny.', 'The current song stays in the queue. Choose another one first.'));
      const removed=items.splice(from,1)[0];queueUndo={song:removed,at:from,remaining:items.map(s=>s.uuid),account:identity()};
    }else if(action==='move')items.splice(to,0,items.splice(from,1)[0]);
    else throw Error(tr('Nieobsługiwana zmiana kolejki.', 'This queue change is not supported.'));
    findStore().dispatch({type:'PLAYER_SYNC_QUEUE',data:{audioInfo:p.current,audioLists:items}});saveQueue();
  }
  function openQueue(){
    if(queueDialog?.open)return;queueDialog?.remove();queueUndo=null;
    queueDialog=el('dialog','',document.body,'pf-library-dialog pf-queue-dialog');queueDialog.setAttribute('aria-labelledby','pf-queue-heading');
    const head=el('header','',queueDialog,'pf-library-heading');el('h2',tr('Twoja kolejka', 'Your queue'),head).id='pf-queue-heading';button(head,tr('Zamknij', 'Close'),()=>queueDialog.close());
    el('p',tr('Przeciągnij utwór lub użyj strzałek. Przypięte utwory pozostaną po zmianie klimatu DJ-a.', 'Drag a song or use the arrows. Pinned songs stay when you change the DJ mood.'),queueDialog,'pf-library-muted');
    const notice=el('p','',queueDialog);notice.setAttribute('role','status');
    const undo=button(queueDialog,tr('Cofnij usunięcie', 'Undo removal'),async()=>{
      const q=queueSnapshot(),u=queueUndo;
      if(!u||u.account!==identity()||q.remote!==!!u.remote||JSON.stringify(q.keys)!==JSON.stringify(u.remaining)||u.remote&&u.version!==q.version){notice.textContent=tr('Kolejka się zmieniła. Nie przywrócono starego układu.', 'The queue has changed. The old order was not restored.');return;}
      if(u.remote){try{await window.PiterfyPlayback.editQueue('insert',{items:[u.song],index:u.at,expected:u.version});queueUndo=null;renderQueue(true);notice.textContent=tr('Przywrócono utwór.', 'Song restored.');}catch(e){notice.textContent=e.message;}return;}
      const items=[...q.items];items.splice(u.at,0,u.song);const p=findStore().getState().player;
      findStore().dispatch({type:'PLAYER_SYNC_QUEUE',data:{audioInfo:p.current,audioLists:items}});queueUndo=null;saveQueue();renderQueue();notice.textContent=tr('Przywrócono utwór.', 'Song restored.');
    });undo.hidden=true;
    // „Po energii” (dj-flow.js): układa NADCHODZĄCE utwory po gładkiej ścieżce energii; bieżący i przypięte zostają, a zmiana jest do cofnięcia
    let reorderUndo=null;
    const applyOrder=(uuids)=>{
      const p=findStore().getState().player,byId=new Map((p.queue||[]).map(item=>[item.uuid,item])),items=uuids.map(id=>byId.get(id)).filter(Boolean);
      if(items.length!==p.queue.length)throw Error(tr('Kolejka się zmieniła.', 'The queue has changed.'));
      findStore().dispatch({type:'PLAYER_SYNC_QUEUE',data:{audioInfo:p.current,audioLists:items}});saveQueue();
    };
    const undoOrder=()=>{
      const u=reorderUndo,q=queueSnapshot();
      if(!u||q.remote||JSON.stringify(q.keys)!==JSON.stringify(u.after)){notice.textContent=tr('Kolejka się zmieniła. Nie przywrócono starego układu.', 'The queue has changed. The old order was not restored.');reorderUndoButton.hidden=true;reorderUndo=null;return;}
      try{applyOrder(u.before);reorderUndo=null;reorderUndoButton.hidden=true;renderQueue(true);notice.textContent=tr('Przywrócono poprzednią kolejność.', 'Previous order restored.');}catch(e){notice.textContent=e.message;}
    };
    const reorderUndoButton=button(queueDialog,tr('Cofnij kolejność', 'Undo reorder'),undoOrder);reorderUndoButton.hidden=true;
    const energyButton=window.PiterfyFlow&&window.PiterfyFlow.orderQueue?button(queueDialog,tr('Po energii', 'By energy'),async()=>{
      const q=queueSnapshot();
      if(q.remote){notice.textContent=tr('Układanie po energii działa na kolejce w tej przeglądarce.', 'Arranging by energy works on the queue in this browser.');return;}
      energyButton.disabled=true;notice.textContent=tr('Sprawdzam energię nadchodzących utworów…', 'Checking the energy of upcoming songs…');
      try{
        const result=await window.PiterfyFlow.orderQueue({items:q.items,index:q.index,pins:preferences.pins||[]});
        const now=queueSnapshot();
        if(JSON.stringify(now.keys)!==JSON.stringify(q.keys)){notice.textContent=tr('Kolejka się zmieniła. Spróbuj ponownie.', 'The queue has changed. Try again.');return;}
        if(!result.changed){notice.textContent=result.known<3?tr('Za mało utworów z policzoną energią ('+result.known+' z '+result.total+'). Serwer liczy ją w tle.', 'Not enough songs with a known energy level ('+result.known+' of '+result.total+'). The server is analysing them in the background.'):tr('Kolejka jest już ułożona gładko.', 'The queue already flows smoothly.');return;}
        applyOrder(result.order);reorderUndo={before:q.keys,after:result.order};reorderUndoButton.hidden=false;renderQueue(true);
        const said=tr('Ułożono po energii ('+result.known+' z '+result.total+' utworów). Bieżący i przypięte zostały na miejscu.', 'Arranged by energy ('+result.known+' of '+result.total+' songs). The current and pinned songs stayed in place.');
        notice.textContent=said;window.PiterfyFeel?.success?.();window.PiterfyFeel?.toast?.({text:said,action:tr('Cofnij', 'Undo'),onAction:undoOrder,ms:9000});
      }catch(e){notice.textContent=window.PiterfyStatus?window.PiterfyStatus.failLine(e,tr('Nie udało się ułożyć kolejki', 'Could not arrange the queue')):(e.message||tr('Nie udało się ułożyć kolejki.', 'Could not arrange the queue.'));}
      finally{energyButton.disabled=false;}
    }):null;
    const rows=el('div','',queueDialog);let signature='',drag=null;
    const fail=e=>{notice.textContent=e.message;renderQueue(true);};
    // Dotyk: uchwyt „⋮⋮” przenosi utwór (reszta wierszy rozsuwa się pod palcem), przesunięcie wiersza w lewo go usuwa (z „Cofnij”).
    function queueTouch(row,i,q,remove,onError){
      const handle=row.querySelector('.pf-queue-handle'),feel=()=>window.PiterfyFeel;
      handle?.addEventListener('pointerdown',e=>{
        if(e.pointerType==='mouse')return;e.preventDefault();
        const list=[...rows.children].filter(n=>n.classList.contains('pf-queue-row')),boxes=list.map(n=>n.getBoundingClientRect()),h=boxes[i]?.height||0,y0=e.clientY;let target=i;
        handle.setPointerCapture(e.pointerId);row.classList.add('pf-queue-lifted');feel()?.tap?.();
        const move=ev=>{
          const dy=ev.clientY-y0,mid=boxes[i].top+h/2+dy;row.style.translate='0 '+dy+'px';
          const found=boxes.findIndex(b=>mid<b.top+b.height);const next=found<0?list.length-1:found;
          if(next!==target){target=next;feel()?.tick?.();}
          list.forEach((n,k)=>{if(n!==row)n.style.translate=target>i&&k>i&&k<=target?'0 '+-h+'px':target<i&&k>=target&&k<i?'0 '+h+'px':'';});
        };
        const end=ev=>{
          for(const [t,f] of [['pointermove',move],['pointerup',end],['pointercancel',end]])handle.removeEventListener(t,f);
          list.forEach(n=>{n.style.translate='';});row.classList.remove('pf-queue-lifted');
          if(ev.type==='pointerup'&&target!==i)editQueue('move',i,target,q).then(()=>{renderQueue(true);feel()?.success?.();}).catch(onError);
        };
        handle.addEventListener('pointermove',move);handle.addEventListener('pointerup',end);handle.addEventListener('pointercancel',end);
      });
      row.addEventListener('pointerdown',e=>{
        if(e.pointerType!=='touch'||e.target.closest('button,.pf-queue-handle')||remove.disabled)return;
        const x0=e.clientX,y0=e.clientY;let dx=0,locked=false;
        const move=ev=>{
          dx=ev.clientX-x0;
          if(!locked&&Math.abs(dx)>10&&Math.abs(dx)>Math.abs(ev.clientY-y0)*1.4){locked=true;row.setPointerCapture(ev.pointerId);}
          if(locked){const x=Math.min(0,dx);row.style.translate=x+'px 0';row.style.opacity=String(1-Math.min(.8,Math.abs(x)/260));}
        };
        const end=()=>{
          for(const [t,f] of [['pointermove',move],['pointerup',end],['pointercancel',end]])row.removeEventListener(t,f);
          row.style.translate='';row.style.opacity='';
          if(locked&&dx<-Math.max(90,row.offsetWidth*.32))remove.click();
        };
        row.addEventListener('pointermove',move);row.addEventListener('pointerup',end);row.addEventListener('pointercancel',end);
      });
    }
    function renderQueue(force=false){
      if(!queueDialog.open)return;
      const q=queueSnapshot(),sig=JSON.stringify([q.keys,q.index,q.remote,q.version,preferences.pins]);
      if(!force&&sig===signature)return;
      if(!force&&rows.contains(document.activeElement))return;
      signature=sig;rows.replaceChildren();undo.hidden=!queueUndo;
      if(!q.items.length)el('p',tr('Kolejka jest pusta.', 'The queue is empty.'),rows,'pf-library-muted');
      q.items.forEach((item,i)=>{
        const song=q.remote?item:{...item.song,id:item.trackId||item.song?.mediaFileId||item.song?.id},row=el('article','',rows,'pf-queue-row');row.draggable=true;el('span','⋮⋮',row,'pf-queue-handle').setAttribute('aria-hidden','true');
        const pin=preferences.pins?.includes(song.id);
        el('small',i===q.index?tr('TERAZ GRA', 'NOW PLAYING'):String(i+1).padStart(2,'0'),row,'pf-dj-eyebrow');
        el('strong',(pin?'📌 ':'')+(song.title||item.name||tr('Utwór', 'Song')),row);el('span',song.artist||item.singer||'',row,'pf-library-muted');
        row.addEventListener('dragstart',e=>{drag={i,q};e.dataTransfer.effectAllowed='move';e.dataTransfer.setData('text/plain',String(i));});
        row.addEventListener('dragover',e=>e.preventDefault());row.addEventListener('drop',e=>{e.preventDefault();if(drag)editQueue('move',drag.i,i,drag.q).then(()=>renderQueue(true)).catch(fail);drag=null;});
        const controls=el('div','',row,'pf-library-actions');
        const move=(to,said)=>editQueue('move',i,to,q).then(()=>{renderQueue(true);if(said){notice.textContent=said;window.PiterfyFeel?.success?.();window.PiterfyFeel?.toast?.({text:said});}}).catch(fail);
        const up=button(controls,'↑',()=>move(i-1));up.disabled=i===0;up.setAttribute('aria-label',tr('Przesuń wyżej: ', 'Move up: ')+song.title);
        const down=button(controls,'↓',()=>move(i+1));down.disabled=i===q.items.length-1;down.setAttribute('aria-label',tr('Przesuń niżej: ', 'Move down: ')+song.title);
        const next=button(controls,tr('Zagraj następne', 'Play next'),()=>move(i<q.index?q.index:q.index+1,tr('Zagrane jako następne: „'+song.title+'”', 'Playing next: “'+song.title+'”')));next.disabled=i===q.index||q.index<0;
        const last=button(controls,tr('Na koniec', 'To the end'),()=>move(q.items.length-1,tr('Przeniesiono na koniec kolejki: „'+song.title+'”', 'Moved to the end of the queue: “'+song.title+'”')));last.disabled=i===q.items.length-1;
        button(controls,pin?tr('Odepnij', 'Unpin'):tr('Przypnij', 'Pin'),()=>api({action:'pin',id:song.id,enabled:!pin}).then(()=>{renderQueue(true);notice.textContent=pin?tr('Odpięto.', 'Unpinned.'):tr('Ten utwór zostanie zachowany przy zmianie klimatu.', 'This song will stay when you change the mood.');}).catch(fail));
        const remove=button(controls,tr('Usuń', 'Remove'),()=>editQueue('remove',i,i+1,q).then(()=>{renderQueue(true);notice.textContent=tr('Usunięto utwór. Możesz cofnąć tę zmianę.', 'Song removed. You can undo this.');window.PiterfyFeel?.warn?.();window.PiterfyFeel?.toast?.({text:tr('Usunięto z kolejki: „'+song.title+'”', 'Removed from the queue: “'+song.title+'”'),action:tr('Cofnij', 'Undo'),onAction:()=>undo.click()});}).catch(fail));remove.disabled=i===q.index;
        queueTouch(row,i,q,remove,fail);
      });
    }
    queueDialog.showModal();renderQueue(true);api({action:'get'}).then(()=>renderQueue(true)).catch(fail);
    const poll=setInterval(renderQueue,1500);queueDialog.addEventListener('close',()=>clearInterval(poll),{once:true});
  }
  async function vote(song,value,reason='') {
    if(value===-1&&!reason)return new Promise((resolve,reject)=>{
      const choice=el('dialog','',document.body,'pf-library-dialog');choice.setAttribute('aria-label',tr('Co nie pasuje?', "What's wrong with it?"));el('h2',tr('Co nie pasuje?', "What's wrong with it?"),choice);el('p',tr('Powód pomoże dokładniej dobierać muzykę. Możesz go pominąć.', 'A reason helps choose better music. You can skip it.'),choice,'pf-library-muted');
      for(const [key,title] of [['track',tr('Ten utwór', 'This song')],['artist',tr('Wykonawca', 'Artist')],['genre',tr('Gatunek', 'Genre')],['energy',tr('Energia utworu', 'Energy of the song')],['repetition',tr('Zbyt częste powtórki', 'Repeated too often')]]){const b=button(choice,title,()=>{b.disabled=true;vote(song,value,key).then(()=>{choice.close();resolve();}).catch(e=>{b.disabled=false;reject(e);choice.close();});});}
      button(choice,tr('Bez podawania powodu', 'No reason'),()=>vote(song,value,'track').then(()=>{choice.close();resolve();}).catch(reject));
      button(choice,tr('Anuluj', 'Cancel'),()=>{resolve(false);choice.close();});choice.addEventListener('close',()=>{choice.remove();resolve(false);},{once:true});choice.showModal();
    });
    await api({action:'feedback',id:song.id,artist:song.artist||'',genre:song.genre||'',reason,vote:value,event:crypto.randomUUID()});
    message(tr('Zapisano — kolejne propozycje uwzględnią Twoją reakcję.', 'Saved. The next suggestions will use your reaction.'));return true;
  }
  function open() {
    if(dialog?.open)return;
    dialog?.remove();dialog=el('dialog','',document.body,'pf-library-dialog');dialog.setAttribute('aria-labelledby','pf-library-heading');
    const head=el('header','',dialog,'pf-library-heading');el('h2',tr('Odkrywaj', 'Discover'),head).id='pf-library-heading';
    button(head,tr('Zamknij', 'Close'),()=>dialog.close());
    el('p',tr('Więcej muzyki dopasowanej do Ciebie — z miejscem na nowe brzmienia.', 'More music that suits you, with room for new sounds.'),dialog,'pf-library-muted');
    const label=el('label',tr('Poziom eksperymentowania', 'Exploration level'),dialog);label.htmlFor='pf-exploration';const value=el('output','50%',label);
    const slider=el('input','',dialog);slider.type='range';slider.id='pf-exploration';slider.min='0';slider.max='100';slider.step='5';slider.value=preferences.exploration??50;
    const update=()=>{value.textContent=slider.value+'%';slider.setAttribute('aria-valuetext',slider.value+tr(' procent', ' percent'));};update();
    slider.oninput=update;slider.onchange=()=>api({action:'settings',exploration:Number(slider.value)}).then(()=>message(tr('Zapisane na Twoim koncie.', 'Saved to your account.'))).catch(e=>message(e.message));
    el('p',tr('Znajome brzmienia ← → Nowi wykonawcy', 'Familiar sounds ← → New artists'),dialog,'pf-library-muted');
    const actions=el('div','',dialog,'pf-library-actions');
    button(actions,tr('Edytuj kolejkę', 'Edit queue'),()=>{dialog.close();openQueue();});
    button(actions,tr('Pobieranie i gotowe bloki', 'Downloads and ready blocks'),()=>{dialog.close();openDownloads();});
    button(actions,'Piterfy DJ',()=>{dialog.close();window.PiterfyDJ?.open('dj');});
    button(actions,tr('Nowe utwory · pobieranie', 'New songs · downloads'),()=>{dialog.close();window.PiterfyDJ?.open('discover');});
    const status=el('p','',dialog,'pf-library-muted');status.setAttribute('role','status');
    const current=window.PiterfyPlayback?.current()?.remote?null:findStore()?.getState().player.current?.song;
    if(current&&!podcast(current)){
      const row=el('section','',dialog,'pf-library-current');el('strong',current.title+' · '+current.artist,row);
      button(row,tr('Więcej takich', 'More like this'),()=>vote(current,1).catch(e=>message(e.message)));
      button(row,tr('Mniej takich', 'Less like this'),()=>vote(current,-1).catch(e=>message(e.message)));
    }
    const results=el('div','',dialog,'pf-library-results');
    const refresh=button(actions,tr('Odkryj muzykę', 'Discover music'),async()=>{
      refresh.disabled=true;results.replaceChildren();message(tr('Dobieram propozycje…', 'Choosing suggestions…'));const token=generation;
      try{
        const random=(await subsonic('getRandomSongs',{size:150})).randomSongs?.song||[];
        const similar=current?.artistId?(await subsonic('getSimilarSongs2',{id:current.artistId,count:40}).catch(()=>({}))).similarSongs2?.song||[]:[];
        const songs=(await rankSongs([...similar,...random])).slice(0,20);if(token!==generation||!dialog.open)return;
        window.PiterfyDJ?.prepare('discover',songs.slice(0,5)).catch(()=>{});
        if(songs.length)button(results,tr('Odtwórz propozycje', 'Play suggestions'),()=>{window.PiterfyDJ?.markDiscovery(songs);return play(songs).then(()=>dialog.close()).catch(e=>message(e.message));});
        for(const song of songs){
          const row=el('article','',results,'pf-library-song');el('strong',song.title,row);el('span',song.artist,row,'pf-library-muted');el('small',song.piterfyReason,row,'pf-library-muted');
          const controls=el('div','',row,'pf-library-actions');
          button(controls,tr('Więcej takich', 'More like this'),()=>vote(song,1).catch(e=>message(e.message)));
          button(controls,tr('Mniej takich', 'Less like this'),()=>vote(song,-1).then(saved=>{if(saved)row.remove();}).catch(e=>message(e.message)));
        }
        message(songs.length?tr('Propozycje uwzględniają reakcje i wczesne pominięcia.', 'Suggestions take your reactions and early skips into account.'):tr('Brak propozycji. Zmień ustawienie i spróbuj ponownie.', 'No suggestions. Change the setting and try again.'));
      }catch(e){message(e.message);}finally{refresh.disabled=false;}
    });
    button(actions,tr('Kolejka muzyki', 'Music queue'),()=>restore('music').then(()=>dialog.close()).catch(e=>message(e.message)));
    button(actions,tr('Kolejka podcastów', 'Podcast queue'),()=>restore('podcasts').then(()=>dialog.close()).catch(e=>message(e.message)));
    api({action:'get'}).then(state=>{if(dialog.open){slider.value=state.exploration;update();}}).catch(e=>message(e.message));
    dialog.showModal();
  }
  async function saveProgress(item,position,duration) {
    if(saving||window.PiterfyPlayback?.current()?.remote||!podcast(item)||position<3||!Number.isFinite(duration)||duration<=0)return;
    saving=true;
    try{
      const result=await api({action:'progress',id:item.id,position:Math.min(duration,position)*1000,duration:duration*1000,
        revision:preferences.episodes?.[item.id]?.revision||0});
      if(result.conflict)await api({action:'get'});
    }catch(_){}finally{saving=false;}
  }
  async function loadProgress(item,element) {
    if(!podcast(item))return;
    const token=generation, guard=++seekGuard;
    try{
      const state=await api({action:'get'});const episode=state.episodes?.[item.id];
      if(token===generation&&guard===seekGuard&&findStore()?.getState().player.current?.trackId===item.id&&element.currentTime<5&&episode&&!episode.completed&&episode.position>5000)
        element.currentTime=episode.position/1000;
    }catch(_){}
  }
  function attachAudio(element) {
    if(!element||element.dataset.piterfyLibrary)return;
    element.dataset.piterfyLibrary='1';
    element.addEventListener('seeking',()=>{seekGuard++;});
    element.addEventListener('pause',()=>{const song=findStore()?.getState().player.current?.song;saveProgress(song,element.currentTime,element.duration);saveQueue();});
  }
  async function subscribe(id,button) {
    try{
      await api({action:'get'});const enabled=!(preferences.subscriptions||[]).includes(id);
      await api({action:'subscribe',id,enabled});button.textContent=enabled?tr('Subskrybujesz · auto offline na telefonie', 'Subscribed · auto offline on your phone'):tr('Subskrybuj · auto offline na telefonie', 'Subscribe · auto offline on your phone');
    }catch(e){button.textContent=e.message;}
  }
  async function podcastTools(main) {
    if(main.querySelector('.pf-podcast-tools'))return;
    const section=el('section','',null,'pf-podcast-tools');
    const heading=main.querySelector('.pf-home-head');
    if(heading)heading.after(section);else main.prepend(section);
    const nav=el('nav','',section,'pf-library-actions');nav.setAttribute('aria-label',tr('Muzyka, podcasty i radio', 'Music, podcasts and radio'));
    for(const [label,href] of [[tr('Muzyka', 'Music'),'#/start'],[tr('Podcasty', 'Podcasts'),'#/podcasty'],[tr('Radia', 'Radio'),'#/radio']]){
      const link=el('a',label,nav,'pf-library-button');link.href=href;
      if(href==='#/podcasty')link.setAttribute('aria-current','page');
    }
    const actions=el('div','',section,'pf-library-actions');
    const status=el('p','',section,'pf-library-muted');status.setAttribute('role','status');
    button(actions,tr('Wróć do kolejki podcastów', 'Back to the podcast queue'),()=>restore('podcasts').catch(e=>status.textContent=e.message));
    button(actions,tr('Wróć do muzyki', 'Back to music'),()=>restore('music').catch(e=>status.textContent=e.message));
    el('p',tr('Subskrypcje są wspólne z Androidem. Nowe odcinki pobiera automatycznie telefon przez Wi-Fi.', 'Subscriptions are shared with Android. Your phone downloads new episodes automatically over Wi-Fi.'),section,'pf-library-muted');
    const token=generation;
    try{
      const state=await api({action:'get'});if(token!==generation||!section.isConnected)return;
      const episodes=Object.values(state.episodes||{}).filter(e=>!e.completed&&e.position>5000).sort((a,b)=>b.updatedAt-a.updatedAt).slice(0,8);
      if(episodes.length){
        const songs=await records(episodes.map(e=>({id:e.id})));
        if(token!==generation||!section.isConnected)return;
        el('h3',tr('Kontynuuj słuchanie', 'Continue listening'),section);
        const cards=el('div','',section,'pf-library-actions');
        for(const song of songs){const episode=state.episodes[song.id];
          button(cards,song.title+' · '+Math.floor(episode.position/60000)+':'+String(Math.floor(episode.position/1000)%60).padStart(2,'0'),
            ()=>play([song],0,episode.position/1000).catch(e=>status.textContent=e.message));
        }
      }
    }catch(e){status.textContent=e.message;}
  }
  function mount() {
    if(account!==identity()) {generation++;account=identity();preferences={};previous=null;store=null;checkedAlbum='';applyingQueue=false;dialog?.close();}
    if(!account||location.hash.startsWith('#/login')){document.querySelector('.pf-mobile-bar')?.remove();return;}
    const categories=document.querySelector('.pf-home .pf-chips');
    if(categories){categories.setAttribute('role','navigation');categories.setAttribute('aria-label',tr('Biblioteka Piterfy', 'Piterfy library'));for(const link of categories.querySelectorAll('a')){if(link.hash===(location.hash||'#/start'))link.setAttribute('aria-current','page');else link.removeAttribute('aria-current');}}
    for(const [selector,label] of [['.react-jinke-music-player-mobile-header-right',tr('Zamknij odtwarzacz', 'Close player')],['.react-jinke-music-player-mobile .prev-audio',tr('Poprzedni utwór', 'Previous song')],['.react-jinke-music-player-mobile .next-audio',tr('Następny utwór', 'Next song')],['.react-jinke-music-player-mobile .play-btn',audio()?.paused?tr('Odtwórz', 'Play'):tr('Wstrzymaj', 'Pause')],['.music-player-panel .play-btn',audio()?.paused?tr('Odtwórz', 'Play'):tr('Wstrzymaj', 'Pause')]]){
      for(const node of document.querySelectorAll(selector)){
        if(node.matches('button,input,a'))continue;
        node.setAttribute('role','button');node.setAttribute('aria-label',label);node.tabIndex=0;
        if(!node.dataset.pfKeyboard){node.dataset.pfKeyboard='true';node.addEventListener('keydown',event=>{if(event.key==='Enter'||event.key===' '){event.preventDefault();event.stopPropagation();if(!event.repeat)node.click();}});node.addEventListener('keyup',event=>{if(event.key==='Enter'||event.key===' '){event.preventDefault();event.stopPropagation();}});}
      }
    }
    attachAudio(audio());
    const toolbar=document.querySelector('#react-admin-title')?.parentElement;
    if(toolbar&&!document.querySelector('.pf-discovery-launch'))button(toolbar,tr('Odkrywaj', 'Discover'),open,'pf-library-button pf-discovery-launch');
    const panel=document.querySelector('.music-player-panel .player-content, .react-jinke-music-player-mobile-operation');
    if(panel&&!panel.querySelector('.pf-discovery-feedback'))button(panel,tr('Polecenia', 'Suggestions'),open,'group pf-library-button pf-discovery-feedback');
    const match=location.hash.match(/^#\/album\/([^/]+)\/show/);
    const title=document.querySelector('#react-admin-title');
    if(match&&title&&checkedAlbum!==match[1]){
      checkedAlbum=match[1];document.querySelector('.pf-subscribe-launch')?.remove();
      const id=decodeURIComponent(match[1]);
      subsonic('getAlbum',{id}).then(result=>{
        if(location.hash.includes(id)&&result.album?.song?.some(podcast)&&!document.querySelector('.pf-subscribe-launch'))
          button(title.parentElement,tr('Subskrybuj · auto offline na telefonie', 'Subscribe · auto offline on your phone'),event=>subscribe(id,event.currentTarget),'pf-library-button pf-subscribe-launch');
      }).catch(()=>{});
    }
    if(!match){checkedAlbum='';document.querySelector('.pf-subscribe-launch')?.remove();}
    const main=document.querySelector('#main-content .pf-home');
    if(location.hash.startsWith('#/podcasty')&&main)podcastTools(main);
    else document.querySelector('.pf-podcast-tools')?.remove();
    const art=document.querySelector('.music-player-panel .img-content');
    const background=art&&getComputedStyle(art).backgroundImage;
    const raw=background?.match(/^url\(["']?(.*?)["']?\)$/)?.[1];
    if(raw&&raw!==coverSource){
      coverSource=raw;const token=generation;const url=new URL(raw,location.href);
      if(url.origin===location.origin){
        const image=new Image();image.crossOrigin='anonymous';
        image.onload=()=>{try{
          if(token!==generation||coverSource!==raw)return;
          const canvas=document.createElement('canvas');canvas.width=canvas.height=24;
          const context=canvas.getContext('2d',{willReadFrequently:true});context.drawImage(image,0,0,24,24);
          const pixels=context.getImageData(0,0,24,24).data;const sum=[0,0,0];let total=0;
          for(let i=0;i<pixels.length;i+=4){const rgb=[pixels[i],pixels[i+1],pixels[i+2]],weight=(Math.max(...rgb)-Math.min(...rgb))/255;if(weight<.12)continue;total+=weight;rgb.forEach((v,j)=>sum[j]+=v*weight);}
          const color=total?sum.map(v=>Math.round(v/total*.28)):[18,18,18];
          document.documentElement.style.setProperty('--pf-cover-accent','rgb('+color.join(',')+')');
          document.documentElement.style.setProperty('--pf-now-accent',vividCover(total?sum.map(v=>v/total):[29,185,84]));  // żywa wersja koloru okładki dla całego interfejsu
        }catch(_){}};
        image.src=url.href;
      }
    }
  }
  /** Kolor okładki jako żywy akcent interfejsu: nasycenie ≥ 45%, jasność 42–60% (czytelny na ciemnym tle, nie wypłowiały). */
  function vividCover(rgb){
    const [r,g,b]=rgb.map(v=>v/255),max=Math.max(r,g,b),min=Math.min(r,g,b),d=max-min;
    let h=0;if(d){h=max===r?((g-b)/d)%6:max===g?(b-r)/d+2:(r-g)/d+4;h=Math.round(h*60);if(h<0)h+=360;}
    const l=(max+min)/2,sat=d?d/(1-Math.abs(2*l-1)):0;
    const S=Math.round(Math.min(.85,Math.max(.45,sat))*100),L=Math.round(Math.min(.6,Math.max(.42,l))*100);
    return 'hsl('+h+' '+S+'% '+L+'%)';
  }
  function observe() {
    const player=findStore()?.getState().player,element=audio();if(!player||!element||!account)return;
    mobileBar();
    const song=player.current?.song;
    if(song&&!element.paused&&!applyingQueue&&!window.PiterfyPlayback?.current()?.remote&&
      !player.queue.some(item=>item.isRadio)&&player.queue.some(item=>podcast(item.song)!==podcast(song))){
      const selected=player.queue.filter(item=>podcast(item.song)===podcast(song));
      const other=player.queue.filter(item=>podcast(item.song)!==podcast(song));
      const kind=podcast(song)?'music':'podcasts';
      try{
        const old=JSON.parse(localStorage.getItem(queueKey(kind))||'{}');const wanted=old.ids?.[old.index];
        const ids=other.slice(0,500).map(item=>item.trackId);const index=Math.max(0,ids.indexOf(wanted));
        localStorage.setItem(queueKey(kind),JSON.stringify({ids,index,position:old.position||0,at:Date.now()}));
      }catch(_){}
      applyingQueue=true;
      const index=selected.findIndex(item=>item.uuid===player.current.uuid);
      play(selected.map(item=>({id:item.trackId})),Math.max(0,index),element.currentTime)
        .catch(()=>{applyingQueue=false;});
      return;
    }
    if(previous?.uuid!==player.current?.uuid){
      if(previous)saveProgress(previous.song,previous.position,previous.duration);
      if(song)loadProgress(song,element);
    }
    previous={uuid:player.current?.uuid,song,position:element.currentTime,duration:element.duration};
    if(Date.now()-lastSave>15000){lastSave=Date.now();saveQueue();if(!element.paused)saveProgress(song,element.currentTime,element.duration);}
  }
  document.addEventListener('click',event=>{
    if(!event.target.closest?.('.next-audio, .pf-mobile-next, .audio-lists-panel li')||window.PiterfyPlayback?.current()?.remote)return;
    const player=findStore()?.getState().player,song=player?.current?.song,element=audio();
    if(!song||podcast(song)||!element)return;
    const before={id:song.id,artist:song.artist||'',position:element.currentTime*1000,duration:element.duration*1000,event:crypto.randomUUID()};
    setTimeout(()=>{if(findStore()?.getState().player.current?.song?.id!==before.id&&before.position>=3000&&before.position<Math.min(30000,before.duration*.3))api({action:'skip',...before}).catch(()=>{});},1000);
  },true);
  window.addEventListener('pagehide',()=>saveQueue());
  const css=el('link','',document.head);css.rel='stylesheet';css.href='/piterfy-ui/library.css?v='+encodeURIComponent(new URL(document.currentScript?.src||location.href).searchParams.get('v')||Date.now());
  const experience=el('link','',document.head);experience.rel='stylesheet';experience.href=css.href.replace('/library.css?','/experience.css?');
  mount();setInterval(mount,2000);setInterval(observe,500);
})();
