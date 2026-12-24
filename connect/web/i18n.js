/* Piterfy — język strony: polski albo angielski (testy: i18n.test.cjs). Ładowany przed resztą: boot.js (aplikacja), offline.html i
 * cast-receiver.html (telewizor). Każdy tekst widoczny dla użytkownika to tr("polski", "angielski") w miejscu użycia, bez pliku z kluczami.
 *
 * Wybór: localStorage pf-language = "pl" | "en"; brak wpisu = jak w przeglądarce (polski dla pl, angielski dla każdego innego języka).
 * Moduły biorą tr z window.PiterfyI18n, a gdy tego pliku nie ma (stara kopia w pamięci podręcznej, testy w node), zostają przy polskim.
 * Teksty czyta się raz, przy ładowaniu, więc zmiana języka odświeża stronę. Navidrome ma własny wybór języka (localStorage „locale”):
 * nie zmieniamy go, gdy użytkownik już go ma, a przełącznik w „Wygląd Piterfy” ustawia oba naraz (align). */
(function (root, factory) {
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  else {
    root.PiterfyI18n = api.create(api.storage(root), root.navigator);
    root.PiterfyI18n.start(root.document);
  }
})(typeof window !== "undefined" ? window : globalThis, () => {
  "use strict";
  const KEY = "pf-language", CHOICES = ["system", "pl", "en"], ATTRIBUTES = ["aria-label", "title", "placeholder", "alt"];

  /** localStorage albo null, gdy przeglądarka go blokuje (sam odczyt właściwości potrafi rzucić wyjątek). */
  const storage = (win) => { try { return win.localStorage || null; } catch (e) { return null; } };
  const normalize = (value) => (CHOICES.includes(value) ? value : "system");

  /** Język strony dla wyboru użytkownika i języka przeglądarki. */
  function resolve(choice, browser) {
    const picked = normalize(choice);
    if (picked !== "system") return picked;
    return /^pl\b/i.test(String(browser || "")) ? "pl" : "en";
  }

  function create(store, nav) {
    const get = (key) => { try { return store ? store.getItem(key) : null; } catch (e) { return null; } };
    const put = (key, value) => { try { if (value == null) store.removeItem(key); else store.setItem(key, value); } catch (e) { /* bez zapisu: tylko ta wizyta */ } };
    const browser = nav && nav.language;
    const lang = resolve(get(KEY), browser);
    const english = lang === "en";

    /** Strony statyczne (offline.html, cast-receiver.html): polski jest w HTML, angielski w data-en i data-en-<atrybut>. */
    function translate(doc) {
      doc.documentElement.lang = lang;
      if (!english) return;
      doc.querySelectorAll("[data-en]").forEach((el) => { el.textContent = el.getAttribute("data-en"); });
      ATTRIBUTES.forEach((name) => doc.querySelectorAll("[data-en-" + name + "]").forEach((el) => el.setAttribute(name, el.getAttribute("data-en-" + name))));
    }

    return {
      lang, locale: english ? "en-GB" : "pl-PL",
      tr: (pl, en) => (english ? en : pl),
      choice: () => normalize(get(KEY)),
      choose(value) { const next = normalize(value); put(KEY, next === "system" ? null : next); return resolve(next, browser); },
      /** Menu i tabele Navidrome w tym samym języku. Angielski jest w nim wbudowany, polski trzeba pobrać tak, jak robi to samo Navidrome. */
      async align(target, fetcher) {
        if (target === "en") { put("locale", "en"); return true; }
        try {
          let saved = null;
          try { saved = JSON.parse(get("translation")); } catch (e) { /* uszkodzony zapis: pobieramy od nowa */ }
          if (!saved || saved.id !== target) {
            const response = await fetcher("/api/translation/" + target, { headers: { "X-ND-Authorization": "Bearer " + get("token") } });
            if (!response.ok) return false;
            const body = await response.json();
            if (!body || body.id !== target || !body.data) return false;
            put("translation", JSON.stringify(body));
          }
          put("locale", target);
          return true;
        } catch (e) { return false; }
      },
      translate,
      start(doc) {
        // Pierwsza wizyta: Navidrome wziąłby język domyślny serwera (u nas polski) także w angielskiej przeglądarce.
        if (english && doc && !get("locale")) put("locale", "en");
        if (!doc || !doc.documentElement || !doc.documentElement.hasAttribute("data-pf-static")) return;
        // „interactive” przychodzi przed skryptami defer, a DOMContentLoaded po nich: później nadpisalibyśmy tytuł utworu i stan, które już wpisały.
        if (doc.readyState === "loading") doc.addEventListener("readystatechange", () => translate(doc), { once: true }); else translate(doc);
      },
    };
  }

  return { KEY, CHOICES, storage, normalize, resolve, create };
});
