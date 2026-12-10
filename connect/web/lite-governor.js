/* Piterfy — „regulator” timerów trybu Lite. Ładuje go boot.js (synchronicznie, przed resztą skryptów) tylko w trybie Lite.
 *
 * Aplikacja Navidrome i dodatki Piterfy mają razem kilkanaście `setInterval` (co 0,5–2,5 s: odświeżanie przycisków w odtwarzaczu, okładek,
 * plakietek, podpisów). Każdy takie tyknięcie to `querySelector` po stronie zbudowanej przez React; na iPhonie SE (A9) i iPadzie mini 4 to
 * ciągła, drobna praca w głównym wątku, przez którą przewijanie i dotyk zacinają. Regulator, bez zmiany kodu poszczególnych modułów:
 *   • nie pozwala tykać częściej niż co 1 s (okresy od 250 do 999 ms są podnoszone do 1 s);
 *   • karta w tle bez muzyki: tyknięcia są pomijane (nic nie jest widoczne, więc nic nie trzeba odświeżać);
 *   • karta w tle, gdy gra muzyka (zablokowany ekran): tyknięcia najwyżej co 5 s, żeby zapis postępu i dokładanie utworów dalej działały,
 *     a odświeżanie interfejsu, którego nikt nie widzi, nie budziło procesora;
 *   • okresy od 5 s w górę (zapisy, odpytywanie serwera, powiadomienia) zostają nietknięte; krótsze niż 250 ms też: to zwykle krótkie „poczekaj aż
 *     moduł się załaduje” (hub.js, stats.js, library.js), które same się kończą, a spowolnienie opóźniłoby pokazanie strony.
 * Nie dotyka `setTimeout`, `requestAnimationFrame` ani zdarzeń (timeupdate itd.), więc odtwarzanie i sterowanie działają jak dotąd.
 * Logika bez DOM, testy: lite-governor.test.cjs. Safari 15: bez składni nowszej niż ES2019, bez API poza `performance.now`. */
(function (root, factory) {
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  else {
    root.PiterfyLiteGovernor = api;
    // w przeglądarce włącza się sam, ale tylko w trybie Lite (boot.js dopisuje ten plik wyłącznie wtedy; ta kontrola chroni przed pomyłką)
    try { if (root.document && root.document.documentElement.hasAttribute("data-pf-lite")) api.install(root); } catch (e) { /* bez regulatora */ }
  }
})(typeof window !== "undefined" ? window : globalThis, () => {
  "use strict";

  const POLL_MS = 250;          // krótsze okresy to krótkie odpytywanie „aż coś się załaduje”: bez zmian
  const FLOOR_MS = 1000;        // najkrótszy okres tyknięcia timera cyklicznego
  const LONG_MS = 5000;         // od tylu milisekund w górę okres zostaje bez zmian
  const BACKGROUND_MS = 5000;   // najrzadziej wołany krótki timer w tle przy grającej muzyce

  /** Czy timer o żądanym okresie podlega regulatorowi (250–4999 ms); krótsze, długie i śmieciowe okresy przechodzą bez zmian. */
  const governed = (delay) => { const d = Number(delay); return d >= POLL_MS && d < LONG_MS; };

  /** Okres, z jakim naprawdę tyka timer o żądanym okresie (czysta funkcja: dla testów i dokumentacji). */
  function effectiveDelay(delay) {
    return governed(delay) ? Math.max(Number(delay), FLOOR_MS) : Number(delay);
  }

  /** Czy dane tyknięcie ma się wykonać: `hidden` – karta w tle, `playing` – gra muzyka, `sinceLast` – ms od ostatniego wykonania. */
  function shouldRun(hidden, playing, sinceLast) {
    if (!hidden) return true;
    if (!playing) return false;
    return sinceLast >= BACKGROUND_MS;
  }

  /**
   * Podmienia `win.setInterval`. Zwraca uchwyt `{ uninstall, playing }` albo null, gdy nie ma czego podmieniać.
   * Wywołanie z napisem zamiast funkcji (stary styl) przechodzi do natywnego `setInterval` bez zmian.
   */
  function install(win) {
    if (!win || typeof win.setInterval !== "function" || !win.document) return null;
    if (win.__pfGovernor) return win.__pfGovernor;
    const doc = win.document, nativeSet = win.setInterval;
    const now = () => (win.performance && typeof win.performance.now === "function" ? win.performance.now() : Date.now());
    let playing = false;
    const mark = (value) => (event) => { if (event && event.target && event.target.tagName === "AUDIO") playing = value; };
    const listeners = [["play", mark(true)], ["playing", mark(true)], ["pause", mark(false)], ["ended", mark(false)], ["emptied", mark(false)]];
    if (typeof doc.addEventListener === "function") listeners.forEach((pair) => doc.addEventListener(pair[0], pair[1], true));

    win.setInterval = function (handler, delay) {
      if (typeof handler !== "function") return nativeSet.apply(win, arguments);
      if (!governed(delay)) return nativeSet.apply(win, arguments);
      const wanted = Number(delay);
      const extra = Array.prototype.slice.call(arguments, 2);
      let last = now();
      return nativeSet.call(win, function () {
        const t = now();
        if (!shouldRun(!!doc.hidden, playing, t - last)) return undefined;
        last = t;
        return handler.apply(this, extra);
      }, effectiveDelay(wanted));
    };

    const handle = {
      playing: () => playing,
      uninstall() {
        win.setInterval = nativeSet;
        if (typeof doc.removeEventListener === "function") listeners.forEach((pair) => doc.removeEventListener(pair[0], pair[1], true));
        delete win.__pfGovernor;
      },
    };
    win.__pfGovernor = handle;
    return handle;
  }

  return { POLL_MS, FLOOR_MS, LONG_MS, BACKGROUND_MS, governed, effectiveDelay, shouldRun, install };
});
