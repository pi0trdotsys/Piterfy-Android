/* Piterfy — okładki bez pustych, szarych kafli (cover-core.js: czysta logika; cover.css: wygląd).
 *   • Gdy kafelek, karta albo miniatura w wierszu nie ma okładki albo obrazek się nie załadował, dostaje estetyczny zamiennik: gradient
 *     z wyselekcjonowanej palety, wzór, monogram i ikonę (nuta / mikrofon / osoba), zawsze taki sam dla tego samego tytułu.
 *     W wierszach list (utwory, popularne) zamiennik zastępuje obrazek w tym samym rozmiarze, więc tekst nie „skacze” w lewo.
 *   • Podczas ładowania kafelki bez znanego koloru okładki też pokazują zamiennik, a obrazek wjeżdża na niego (speed.js ma pierwszeństwo:
 *     gdy zna kolor okładki, jego przyciemniony odcień jest tłem zamiast gradientu). W trybie Lite zamiennik jest płaski (jeden kolor
 *     i monogram), a pokazujemy go tylko tam, gdzie okładki naprawdę brak.
 *   • Wyłączenie: localStorage pf-cover-ph=0. Interfejs: window.PiterfyCover.{scan, paint, uri}. */
(() => {
  "use strict";
  if (window.__pfCover) return;
  const core = window.PiterfyCoverCore;
  if (!core) return;
  try { if (localStorage.getItem("pf-cover-ph") === "0") return; } catch (e) { /* bez dostępu do pamięci: zamiennik działa */ }
  window.__pfCover = true;

  const root = document.documentElement;
  const lite = () => root.hasAttribute("data-pf-lite");

  // pojemniki z okładką (ich tło to zamiennik) i wiersze, w których zamiennik zastępuje sam obrazek
  const BOX = ".pf-card-art:not([data-pf-art]), .pf-tile-art, .pf-tl-art";
  const BOX_SKIP = ".pf-skeleton, .pf-tile-daily, .pf-tile-mix, .pf-tile-liked, .pf-tl-new .pf-tl-art, .pf-liked-art";
  const ROW_IMG = ".pf-song-main > img, .pf-ap-row > img";
  const TITLE = [".pf-card-title", ".pf-tile-name", ".pf-tl-title"];

  const text = (scope, selector) => { const n = scope && scope.querySelector(selector); return n ? (n.textContent || "").trim() : ""; };

  /** Tytuł, rodzaj i ziarno koloru dla pojemnika albo obrazka w wierszu. */
  function describe(node) {
    let title = "", seed = "";
    const row = node.closest(".pf-song, .pf-ap-row");
    if (row) {
      // miniatura w wierszu ma kolor albumu (jak karta albumu), a napis z tytułu utworu
      title = text(row, ".pf-song-title") || text(row, ".pf-ap-title");
      seed = text(row, ".pf-song-album") || text(row, ".pf-ap-album") || title;
    } else {
      const card = node.closest(".pf-card, .pf-tile, .pf-tl-card");
      for (let i = 0; card && i < TITLE.length && !title; i++) title = text(card, TITLE[i]);
      seed = title;
    }
    const tagged = node.closest("[data-pf-kind]");
    let kind = tagged ? tagged.getAttribute("data-pf-kind") : "";
    if (!kind) {
      if (root.dataset && root.dataset.pfRoute === "podcasty") kind = "podcast";
      else if (node.closest(".pf-round")) kind = "artist";
      else kind = "music";
    }
    return { title, seed: seed || title, kind };
  }

  const style = (host, info, compact) => {
    const uri = core.dataUri({ title: info.title, seed: info.seed, kind: info.kind, flat: lite(), compact: !!compact });
    host.style.setProperty("--pf-cv", 'url("' + uri + '")');
  };

  /** Zamiennik jako tło pojemnika. `force`: obrazek zawiódł, więc przebija nawet znany kolor okładki. */
  function paint(host, force) {
    if (!host || host.nodeType !== 1) return;
    if (force) host.classList.remove("pf-ph");
    if (host.getAttribute("data-pf-cv") === "1" && !force) return;
    host.setAttribute("data-pf-cv", "1");
    style(host, describe(host));
    host.classList.add("pf-cv");
  }

  /** Zamiennik zamiast obrazka w wierszu: ten sam rozmiar (klasa pf-cv-fill), żeby tekst się nie przesuwał. */
  function insertFill(parent, before, node) {
    if (!parent || parent.querySelector(":scope > .pf-cv-fill")) return;
    const fill = document.createElement("span");
    fill.className = "pf-cv-fill";
    fill.setAttribute("aria-hidden", "true");
    style(fill, describe(node), true);
    parent.insertBefore(fill, before);
  }
  const replaceRowImage = (img) => insertFill(img.parentNode, img, img);

  function failed(img) {
    if (!img || img.tagName !== "IMG") return;
    if (img.matches && img.matches(ROW_IMG)) { replaceRowImage(img); img.remove(); return; }
    const host = img.closest && img.closest(BOX);
    if (host && !(host.matches && host.matches(BOX_SKIP))) { paint(host, true); img.remove(); }   // uszkodzony obrazek znika: ikona „zepsutego obrazka” nie przykrywa zamiennika
  }

  // błąd ładowania obrazka nie bąbelkuje, ale da się go złapać w fazie przechwytywania (inline onerror usuwa obrazek dopiero po nas)
  document.addEventListener("error", (e) => { try { failed(e.target); } catch (err) { /* zamiennik jest dodatkiem */ } }, true);

  // ── skan: kafelki bez okładki albo jeszcze się ładujące ──
  function scanHost(host) {
    if (host.getAttribute("data-pf-cv") === "1" || (host.matches && host.matches(BOX_SKIP))) return;
    const img = host.querySelector("img");
    if (!img) { paint(host, false); return; }                                   // brak okładki (albo obrazek już usunięty po błędzie): od razu zamiennik
    if (img.complete) return;                                                   // załadowany (uszkodzony obrazek łapie zdarzenie error)
    if (lite() || host.classList.contains("pf-ph")) return;                      // Lite: bez zamiennika na czas ładowania; znany kolor okładki ma pierwszeństwo
    paint(host, false);
  }

  /** Wiersz, któremu inline onerror zdążył usunąć obrazek, zanim cover.js się załadował: zamiennik w tym samym miejscu (nowe wiersze sprawdzamy raz). */
  function scanRow(row) {
    row.setAttribute("data-pf-cvr", "1");
    if (row.querySelector(":scope > img")) return;
    insertFill(row, row.querySelector(":scope > .pf-song-text, :scope > .pf-ap-text"), row);
  }

  function scan() {
    const main = document.getElementById("main-content") || document.body;
    if (!main) return;
    main.querySelectorAll(BOX).forEach(scanHost);
    main.querySelectorAll(".pf-song-main:not([data-pf-cvr]), .pf-ap-row:not([data-pf-cvr])").forEach(scanRow);
  }

  let timer = 0;
  const schedule = () => {
    if (timer) return;
    timer = setTimeout(() => { timer = 0; try { scan(); } catch (e) { /* kolejny skan spróbuje jeszcze raz */ } }, 160);   // po speed.js, który zna kolory okładek
  };
  // tylko zmiany w obszarze strony (pasek odtwarzacza zmienia się co chwilę i nie ma tu okładek do poprawiania)
  new MutationObserver((records) => {
    const main = document.getElementById("main-content");
    if (!records || !records.length || !main || records.some((r) => main.contains(r.target))) schedule();
  }).observe(document.body || root, { childList: true, subtree: true });
  schedule();

  window.PiterfyCover = { scan, paint, uri: (o) => core.dataUri(o) };
})();
