/* Piterfy — podpowiedź trybu Lite w pełnej wersji: na urządzeniu, które wygląda na słabe (np. iPad mini 4), i dopóki nikt nie wybrał trybu,
 * pokazuje JEDNĄ podpowiedź „włączyć tryb Lite?” (nigdy nie włącza go sam). Cały odtwarzacz Lite siedzi w lite.js, który ładuje się tylko w trybie
 * Lite, więc pełna wersja pobiera tylko ten mały plik. Logika bez DOM: lite-core.js (testy: lite-core.test.cjs). */
(() => {
  "use strict";
  if (window.PiterfyLite) return;
  const core = window.PiterfyLiteCore;
  if (!core) return;

  const read = (key) => { try { return localStorage.getItem(key); } catch (e) { return null; } };
  const write = (key, value) => { try { localStorage.setItem(key, value); } catch (e) { /* bez zapisu działa do odświeżenia */ } };
  const environment = () => ({
    ua: navigator.userAgent, touchPoints: navigator.maxTouchPoints, deviceMemory: navigator.deviceMemory, cores: navigator.hardwareConcurrency,
  });
  const reload = () => { try { location.reload(); } catch (e) { /* ręczne odświeżenie */ } };

  function setLite(on) {
    write(core.KEY, on ? "1" : "0");
    reload();
  }

  const el = (tag, cls, parent, text) => {
    const node = document.createElement(tag);
    if (cls) node.className = cls;
    if (text != null) node.textContent = text;
    if (parent) parent.appendChild(node);
    return node;
  };

  function hint() {
    if (document.getElementById("pf-lite-hint")) return;
    const style = el("style", "", document.head);
    style.id = "pf-lite-hint-css";
    style.textContent = "#pf-lite-hint{position:fixed;left:12px;right:12px;bottom:12px;z-index:2147483000;max-width:560px;margin:0 auto;padding:16px;border-radius:14px;" +
      "background:#1f1f1f;color:#fff;font:15px/1.45 -apple-system,system-ui,sans-serif;border:1px solid rgba(255,255,255,.18)}" +
      "#pf-lite-hint p{margin:0 0 12px}#pf-lite-hint small{display:block;margin-top:4px;color:#b3b3b3}" +
      "#pf-lite-hint button{min-height:48px;padding:0 20px;margin-right:10px;border:0;border-radius:24px;font:700 16px -apple-system,system-ui,sans-serif;background:#2a2a2a;color:#fff}" +
      "#pf-lite-hint button.pf-lite-yes{background:#1db954;color:#000}";
    const box = el("div", "", document.body);
    box.id = "pf-lite-hint";
    box.setAttribute("role", "dialog");
    box.setAttribute("aria-label", "Tryb Lite");
    const p = el("p", "", box, "Wygląda na to, że to wolne urządzenie — włączyć tryb Lite?");
    el("small", "", p, "Prostszy wygląd, duże przyciski sterowania muzyką, głośność i napisy dotykiem, bez rozmyć i animacji. Zmienisz to w „Wygląd Piterfy”.");
    const yes = el("button", "pf-lite-yes", box, "Włącz Lite");
    yes.type = "button";
    const no = el("button", "", box, "Nie, dziękuję");
    no.type = "button";
    const done = () => { write(core.HINT_KEY, "1"); box.remove(); style.remove(); };
    yes.addEventListener("click", () => { write(core.HINT_KEY, "1"); setLite(true); });
    no.addEventListener("click", done);
    yes.focus();
  }

  const run = () => {
    try {
      if (core.shouldSuggest(read(core.KEY), read(core.HINT_KEY), environment())) setTimeout(hint, 2500);
    } catch (e) { /* podpowiedź jest dodatkiem */ }
  };
  if (document.body) run(); else document.addEventListener("DOMContentLoaded", run);
  window.PiterfyLite = { on: false, setLite, hint };
})();
