/* Piterfy — filmowy Canvas: dobór ujęć do tekstu utworu (czysta logika, bez DOM; testy: canvas-clips-core.test.cjs).
 * Słownik motywów i lista klipów są w canvas-clips.json (wspólne dla strony i aplikacji). Ten sam utwór, tekst i wybory dają zawsze ten sam plan;
 * port Kotlin ma dawać identyczne wyniki na wzorcach z tools/canvas_clips_vectors.cjs. Czasy w milisekundach. */
(function (root, factory) {
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  else root.PiterfyCanvasClips = api;
})(typeof window !== "undefined" ? window : globalThis, () => {
  const CALM = "spokoj";          // wstęp, przerwy i utwory bez rozpoznanych obrazów
  const HOLD_MS = 8000;           // najkrótsze ujęcie: ma być spokojnie, jak w Canvasie
  const INTRO_HOLD_MS = 4000;     // spokojne ujęcie może ustąpić wcześniej
  const LEAD_MS = 350;            // obraz wchodzi odrobinę przed wersem
  const GAP_MS = 8000;            // dłuższa przerwa bez słów wraca do spokojnego ujęcia
  const TAIL_MS = 4000;           // pod sam koniec już nie zmieniamy
  const CAPTION_MS = 10000;       // tyle najdłużej stoi jedna linijka tekstu na filmie
  const MAX_PICKS = 300;

  /** FNV-1a 32 bit po jednostkach UTF-16, jak w canvas-core.js. */
  function hash32(text) {
    const s = String(text == null ? "" : text);
    let h = 0x811c9dc5;
    for (let i = 0; i < s.length; i++) { h ^= s.charCodeAt(i); h = Math.imul(h, 0x01000193) >>> 0; }
    return h >>> 0;
  }

  const words = (text) => String(text == null ? "" : text).toLowerCase().match(/[\p{L}']+/gu) || [];

  function create(data) {
    const themes = data.themes, order = Object.keys(themes);
    const has = (clip) => Object.prototype.hasOwnProperty.call(data.clips, clip);
    const clipsOf = (theme) => (theme === CALM ? data.calm : themes[theme]).clips;
    const starts = (list, word) => (list || []).some((s) => word.startsWith(s));

    const langs = data.langs || {};

    /**
     * Język tekstu, gdy jest inny niż polski i angielski: najpierw po piśmie (co piąta litera z zakresu „chars”), potem po częstych
     * słowach („detect”, co najmniej co dziesiąte słowo). "" = zwykły słownik.
     */
    function langOf(lines) {
      const all = words(lines.map((l) => l.value).join("\n")), letters = all.join("");
      for (const [id, l] of Object.entries(langs)) {
        if (!l.chars || !letters) continue;
        let n = 0;
        for (let i = 0; i < letters.length; i++) if (letters[i] >= l.chars[0] && letters[i] <= l.chars[1]) n++;
        if (n * 5 >= letters.length) return id;
      }
      let best = "", most = 0;
      for (const [id, l] of Object.entries(langs)) {
        if (!l.detect) continue;
        const n = all.filter((w) => l.detect.includes(w)).length;
        if (n * 10 >= all.length && n > most) { best = id; most = n; }
      }
      return best;
    }

    /** Słowo z listy danego języka; „l'amour” liczy się jak „amour”, a w japońskim (bez odstępów) rdzeń może być w środku. */
    function foreign(theme, lang, word) {
      const d = (themes[theme].more || {})[lang];
      if (!d) return false;
      const w = word.slice(word.lastIndexOf("'") + 1);
      return (d.words || []).includes(w) || (langs[lang].anywhere ? (d.stems || []).some((s) => w.includes(s)) : starts(d.stems, w));
    }

    /** Motywy wersu w kolejności słów: [{theme, word}]; lang z langOf dokłada słownik tego języka i pomija mylące słowa („las”). */
    function themesOf(text, lang) {
      const found = [], skip = (lang && langs[lang].skip) || [];
      for (const word of words(text)) {
        for (const theme of order) {
          const d = themes[theme];
          const usual = !skip.includes(word) && !starts(d.not, word) && !(d.notWords || []).includes(word) && ((d.words || []).includes(word) || starts(d.stems, word));
          if ((usual || (lang && foreign(theme, lang, word))) && !found.some((f) => f.theme === theme)) found.push({ theme, word });
        }
      }
      return found;
    }

    /** Najczęstszy motyw tekstu (remis: ten, który pada wcześniej). */
    function dominant(lines) {
      const count = new Map(), lang = langOf(lines);
      for (const l of lines) for (const f of themesOf(l.value, lang)) count.set(f.theme, (count.get(f.theme) || 0) + 1);
      let best = "", most = 0;
      for (const [theme, n] of count) if (n > most) { best = theme; most = n; }
      return best || CALM;
    }

    /**
     * lines: [{start, value}] (ms; tekst bez czasów daje jedną pętlę), duration: ms,
     * opts: { seed: id utworu (każdy zaczyna od innych ujęć), single: jedna pętla na cały utwór, picks: {"motyw#n": klip wybrany ręcznie} }.
     * Wynik: [{start, end, clip, id, theme, word}], ciągły od 0 do końca utworu.
     */
    function plan(lines, duration, opts) {
      const o = opts || {}, picks = o.picks || {}, seed = hash32(o.seed), all = lines || [];
      const timed = all.filter((l) => Number.isFinite(l.start)), lang = langOf(all);
      const total = duration > 0 ? Math.round(duration) : (timed.length ? timed[timed.length - 1].start + 15000 : 180000);
      const times = {}, shown = {};
      // najrzadziej pokazane dotąd ujęcie motywu; przy remisie kolejność przesunięta zależnie od utworu
      const choose = (theme, avoid) => {
        const list = clipsOf(theme), id = theme + "#" + (times[theme] || 0);
        if (typeof picks[id] === "string" && has(picks[id])) return { clip: picks[id], id, picked: true };
        let clip = null;
        for (let i = 0; i < list.length; i++) {
          const c = list[(i + seed) % list.length];
          if (c === avoid && list.length > 1) continue;
          if (clip === null || (shown[c] || 0) < (shown[clip] || 0)) clip = c;
        }
        return { clip, id, picked: false };
      };
      const shots = [];
      const add = (start, theme, word, c) => {
        times[theme] = (times[theme] || 0) + 1; shown[c.clip] = (shown[c.clip] || 0) + 1;
        shots.push({ start, end: total, clip: c.clip, id: c.id, theme, word });
      };
      if (o.single || !timed.length) {
        const theme = dominant(all);
        add(0, theme, "", choose(theme, null));
        return shots;
      }
      add(0, CALM, "", choose(CALM, null));
      const change = (at, theme, word) => {
        const last = shots[shots.length - 1];
        if (last.theme === theme || at - last.start < (last.theme === CALM ? INTRO_HOLD_MS : HOLD_MS) || total - at < TAIL_MS) return;
        const c = choose(theme, last.clip);
        if (c.clip === last.clip && !c.picked) return;
        last.end = at;
        add(at, theme, word, c);
      };
      timed.forEach((l, i) => {
        if (l.start >= total) return;
        if (!words(l.value).length) {
          if ((timed[i + 1] ? timed[i + 1].start : total) - l.start > GAP_MS) change(Math.max(0, l.start), CALM, "");
          return;
        }
        const found = themesOf(l.value, lang), now = shots[shots.length - 1].theme;
        const next = found.find((f) => f.theme !== now);
        if (next) change(Math.max(0, l.start - LEAD_MS), next.theme, next.word);
      });
      return shots;
    }

    /** Następne ujęcie tego samego motywu (przycisk „Zmień ujęcie”). */
    function nextClip(shot) {
      const list = clipsOf(shot.theme);
      return list[(list.indexOf(shot.clip) + 1) % list.length];
    }

    return { themesOf, langOf, dominant, plan, clipsOf, nextClip, has };
  }

  const shotAt = (shots, ms) => { let k = 0; for (let i = 0; i < shots.length; i++) if (shots[i].start <= ms) k = i; return k; };

  /**
   * Linijka tekstu na filmie: {text, until}, until = kiedy sprawdzić ponownie (null: już się nie zmieni). Znika w przerwie instrumentalnej
   * (pusty wers, same nutki albo CAPTION_MS bez następnego). Tekst bez czasów nie daje linijki. Port: PiterfyCanvasPlan.caption.
   */
  function caption(lines, ms) {
    const timed = (lines || []).filter((l) => Number.isFinite(l.start));
    let at = -1;
    for (let i = 0; i < timed.length; i++) if (timed[i].start <= ms) at = i;
    const line = timed[at], next = timed[at + 1] ? timed[at + 1].start : null;
    if (!line) return { text: "", until: next };
    const end = line.start + CAPTION_MS;
    if (!words(line.value).length || ms >= end) return { text: "", until: next };
    return { text: String(line.value).trim(), until: next === null ? end : Math.min(next, end) };
  }

  /** Zapis ręcznych wyborów {utwór: {"motyw#n": klip}}; clip=null czyści utwór. Najdawniej zmieniane utwory odpadają. */
  function withPick(saved, song, id, clip) {
    const out = Object.assign({}, saved), mine = Object.assign({}, out[song]);
    delete out[song];
    if (clip === null) return out;
    mine[id] = clip; out[song] = mine;
    for (const k of Object.keys(out).slice(0, Math.max(0, Object.keys(out).length - MAX_PICKS))) delete out[k];
    return out;
  }

  /** Tło odtwarzacza: "film" | "anim" | "off". Filmy są na razie do włączenia ręcznie; dawne wyłączenie animacji (pf-canvas=0) zostaje w mocy. */
  const background = (value, legacy) => (value === "film" || value === "anim" || value === "off" ? value : legacy === "0" ? "off" : "anim");

  /** Oszczędna transmisja: przy danych komórkowych i „oszczędzaniu danych” jedna pętla. Safari nie mówi, jaka to sieć, więc tam decyduje ustawienie. */
  const metered = (c) => !!c && (c.saveData === true || c.type === "cellular");

  return { CALM, HOLD_MS, INTRO_HOLD_MS, LEAD_MS, create, shotAt, caption, withPick, background, metered, hash32 };
});
