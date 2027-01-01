/* Piterfy — „Import ze Spotify” (#/import): plik z Exportify, dane konta Spotify albo wklejona lista → playlista z tego, co jest w bibliotece,
 * i lista braków. Całą pracę robi serwer (song_import.py: GET/POST /piterfy-api/import, …/check, …/remove); tu jest formularz i rysowanie.
 * Stronę rysuje router piterfy.js (PAGES.import → PiterfySongImport.load / render). */
(function () {
  "use strict";
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  const core = window.PiterfySongImportCore;
  if (!core || window.PiterfySongImport) return;
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1];
  const PAGE = 100;
  const esc = (s) => String(s == null ? "" : s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const ui = { imports: [], busy: "", note: "", error: "", text: "", name: "", open: {}, box: null };

  function addStyles() {
    if (document.getElementById("pf-import-css")) return;
    const link = document.createElement("link");
    link.id = "pf-import-css"; link.rel = "stylesheet";
    link.href = "/piterfy-ui/song-import.css" + (VERSION ? "?v=" + VERSION : "");
    document.head.appendChild(link);
  }

  function api(path, body) {
    let token = "";
    try { token = localStorage.getItem("token") || ""; } catch (e) { /* bez zapisu: serwer odpowie 401 */ }
    const opts = { cache: "no-store", headers: { "X-ND-Authorization": "Bearer " + token } };
    if (body) { opts.method = "POST"; opts.headers["Content-Type"] = "application/json"; opts.body = JSON.stringify(body); }
    if (typeof AbortSignal !== "undefined" && AbortSignal.timeout) opts.signal = AbortSignal.timeout(body ? 180000 : 30000);
    return fetch("/piterfy-api/import" + path, opts).then(
      (r) => r.json().then((j) => j, () => ({})).then((j) => ({ status: r.status, ok: r.ok, json: j || {} })),
      () => ({ status: 0, ok: false, json: {} }));
  }

  function problem(r) {
    if (r.json.error && r.status < 500) return r.json.error;
    if (r.status === 401) return tr("Zaloguj się ponownie w Piterfy.", "Sign in to Piterfy again.");
    if (r.status === 0) return tr("Brak połączenia z serwerem. Jeśli lista była długa, odśwież stronę za minutę: import mógł się udać.", "No connection to the server. If the list was long, refresh the page in a minute: the import may have worked.");
    return tr("Serwer nie poradził sobie z importem. Spróbuj ponownie.", "The server could not finish the import. Try again.");
  }

  function load() {
    addStyles();
    return api("").then((r) => {
      if (!r.ok) return { error: problem(r), info: window.PiterfyStatus ? window.PiterfyStatus.describe(r.status ? { status: r.status, source: "piterfy-api" } : { kind: "network" }) : null };
      ui.imports = Array.isArray(r.json.imports) ? r.json.imports : [];
      return { imports: ui.imports, sig: core.signature(ui.imports) };
    });
  }

  const songs = (n) => tr(n + (n === 1 ? " utwór" : n % 10 > 1 && n % 10 < 5 && (n % 100 < 12 || n % 100 > 14) ? " utwory" : " utworów"), n + (n === 1 ? " song" : " songs"));
  const button = (act, label, cls, id) => '<button type="button" class="pf-im-btn ' + (cls || "") + '" data-im="' + act + '"' + (id ? ' data-id="' + esc(id) + '"' : "") + (ui.busy ? " disabled" : "") + ">" + esc(label) + "</button>";

  function formHtml() {
    return '<section class="pf-im-card"><h2>' + tr("Nowa lista", "New list") + "</h2>" +
      "<ol><li>" + tr("Otwórz <a href=\"https://exportify.net/\" target=\"_blank\" rel=\"noopener noreferrer\">Exportify</a>, zaloguj się do Spotify i wyeksportuj polubione albo playlistę do pliku CSV.",
        "Open <a href=\"https://exportify.net/\" target=\"_blank\" rel=\"noopener noreferrer\">Exportify</a>, sign in to Spotify and export your liked songs or a playlist to a CSV file.") + "</li><li>" +
      tr("Wgraj plik tutaj. Możesz wybrać kilka naraz. Działają też pliki YourLibrary.json i Playlist1.json z danych konta Spotify.", "Upload the file here. You can pick several at once. YourLibrary.json and Playlist1.json from your Spotify account data work too.") + "</li></ol>" +
      '<input type="file" id="pf-im-file" accept=".csv,.json,.txt,.tsv,text/csv,application/json,text/plain" multiple hidden>' +
      button("pick", tr("Wybierz pliki", "Choose files"), "pf-im-main") +
      '<details' + (ui.text ? " open" : "") + "><summary>" + tr("Albo wklej listę", "Or paste a list") + "</summary>" +
      '<label>' + tr("Nazwa playlisty", "Playlist name") + '<input type="text" id="pf-im-name" maxlength="120" value="' + esc(ui.name) + '"></label>' +
      '<label>' + tr("Utwory: w każdym wierszu Wykonawca - Tytuł", "Songs: Artist - Title on each line") + '<textarea id="pf-im-text" rows="6">' + esc(ui.text) + "</textarea></label>" +
      button("paste", tr("Importuj listę", "Import the list")) + "</details></section>";
  }

  function missingHtml(item) {
    const limit = ui.open[item.id];
    if (!item.missing.length) return "";
    if (!limit) return "";
    return '<p class="pf-im-hint">' + tr("Kupione pliki wrzuć do folderu incoming na serwerze. Piterfy je opisze i doda do biblioteki, a playlista uzupełni się sama.", "Put the files you buy into the incoming folder on the server. Piterfy will tag them and add them to the library, and the playlist will fill itself.") + "</p>" +
      '<ul class="pf-im-missing">' + item.missing.slice(0, limit).map((t) => "<li><span><b>" + esc(t.title) + "</b><small>" + esc(t.artist) + "</small></span><span>" +
        core.shops(t).map((s) => '<a href="' + esc(s.url) + '" target="_blank" rel="noopener noreferrer" aria-label="' + esc(s.name + ": " + core.query(t)) + '">' + esc(s.name) + "</a>").join("") + "</span></li>").join("") + "</ul>" +
      (item.missing.length > limit ? button("more", tr("Pokaż więcej", "Show more"), "", item.id) : "");
  }

  function importHtml(item) {
    const done = item.have >= item.total, pct = core.percent(item);
    return '<section class="pf-im-card"><h2>' + esc(item.name) + "</h2>" +
      "<p>" + tr("W bibliotece ", "In your library: ") + "<b>" + item.have + tr(" z ", " of ") + item.total + "</b> (" + pct + "%)</p>" +
      '<progress max="' + item.total + '" value="' + item.have + '">' + pct + "%</progress>" +
      '<p class="pf-im-hint">' + (item.removed ? tr("Playlista została usunięta, więc import już jej nie uzupełnia.", "The playlist was deleted, so this import no longer fills it.")
        : done ? tr("Masz wszystko z tej listy.", "You have everything on this list.")
          : tr("Gdy brakujące utwory pojawią się w bibliotece, playlista uzupełni się sama (do pół godziny).", "When missing songs appear in your library, the playlist fills itself (within half an hour).")) +
      (item.skipped ? " " + tr("Nieczytelne wiersze: ", "Unreadable lines: ") + item.skipped + "." : "") + "</p>" +
      '<div class="pf-im-row">' + (item.removed ? "" : '<a class="pf-im-btn pf-im-main" href="#/playlist/' + encodeURIComponent(item.playlist) + '/show">' + tr("Otwórz playlistę", "Open the playlist") + "</a>") +
      (item.missing.length ? button("toggle", ui.open[item.id] ? tr("Ukryj braki", "Hide missing") : tr("Braki: ", "Missing: ") + songs(item.missing.length), "", item.id) +
        button("csv", tr("Pobierz braki (CSV)", "Download missing (CSV)"), "", item.id) + (item.removed ? "" : button("check", tr("Sprawdź teraz", "Check now"), "", item.id)) : "") +
      button("remove", tr("Usuń z listy", "Remove from list"), "", item.id) + "</div>" + missingHtml(item) + "</section>";
  }

  function draw() {
    const box = ui.box;
    if (!box || !box.isConnected) return;
    box.innerHTML = '<div class="pf-im"><header class="pf-home-head"><h1 class="pf-hello">' + tr("Import ze Spotify", "Import from Spotify") + "</h1></header>" +
      '<p class="pf-im-status" role="status">' + esc(ui.busy || ui.note) + "</p>" + (ui.error ? '<p class="pf-im-error" role="alert">' + esc(ui.error) + "</p>" : "") +
      formHtml() + ui.imports.map(importHtml).join("") + "</div>";
  }

  function render(box) {
    ui.box = box;
    if (!box.__pfImport) {
      box.__pfImport = true;
      box.addEventListener("click", onClick);
      box.addEventListener("input", (e) => { if (e.target.id === "pf-im-text") ui.text = e.target.value; if (e.target.id === "pf-im-name") ui.name = e.target.value; });
      box.addEventListener("change", (e) => { if (e.target.id === "pf-im-file") uploadFiles(Array.from(e.target.files || [])); });
    }
    draw();
  }

  async function send(text, name) {
    const r = await api("", { text, name });
    if (!r.ok) throw new Error(problem(r));
    ui.imports = r.json.imports.slice().reverse().concat(ui.imports);
    return r.json.imports;
  }

  async function run(label, work) {
    if (ui.busy) return;
    Object.assign(ui, { busy: label, note: "", error: "" });
    draw();
    try { await work(); } catch (e) { ui.error = (ui.error ? ui.error + " " : "") + e.message; }
    ui.busy = "";
    draw();
  }

  const report = (made) => tr("Zaimportowano. W bibliotece ", "Imported. In your library: ") + made.reduce((n, i) => n + i.have, 0) + tr(" z ", " of ") + made.reduce((n, i) => n + i.total, 0) + ".";

  function uploadFiles(files) {
    if (!files.length) return;
    run(tr("Dopasowuję utwory do biblioteki…", "Matching songs to your library…"), async () => {
      const made = [], errors = [];
      for (const file of files) {   // po kolei: serwer robi jeden import naraz, a błąd jednego pliku nie zatrzymuje reszty
        try {
          if (file.size > core.MAX_BYTES) throw new Error(tr("plik jest za duży (najwyżej 8 MB).", "the file is too large (8 MB at most)."));
          made.push(...await send(await file.text(), core.nameFromFile(file.name)));
        } catch (e) { errors.push(file.name + ": " + e.message); }
      }
      if (made.length) ui.note = report(made);
      if (errors.length) throw new Error(errors.join(" "));
    });
  }

  function onClick(event) {
    const el = event.target.closest && event.target.closest("[data-im]");
    if (!el || el.disabled) return;
    const act = el.getAttribute("data-im"), id = el.getAttribute("data-id"), item = ui.imports.find((i) => i.id === id);
    if (act === "pick") return ui.box.querySelector("#pf-im-file").click();
    if (act === "paste") return run(tr("Dopasowuję utwory do biblioteki…", "Matching songs to your library…"), async () => { ui.note = report(await send(ui.text, ui.name)); ui.text = ui.name = ""; });
    if (!item) return;
    if (act === "toggle") { ui.open[id] = ui.open[id] ? 0 : PAGE; return draw(); }
    if (act === "more") { ui.open[id] += PAGE; return draw(); }
    if (act === "csv") {
      const url = URL.createObjectURL(new Blob([core.missingCsv(item.missing)], { type: "text/csv" }));
      const a = document.createElement("a");
      a.href = url; a.download = item.name.replace(/[\\/:*?"<>|]+/g, " ") + tr(" - braki.csv", " - missing.csv");
      document.body.appendChild(a); a.click(); a.remove();
      return void setTimeout(() => URL.revokeObjectURL(url), 10000);
    }
    if (act === "check") return run(tr("Sprawdzam bibliotekę…", "Checking your library…"), async () => {
      const r = await api("/check", { id });
      if (!r.ok) throw new Error(problem(r));
      const before = item.have;
      Object.assign(item, r.json.import);
      ui.note = item.have > before ? tr("Doszło: ", "Added: ") + songs(item.have - before) + "." : tr("Nic nowego na razie.", "Nothing new yet.");
    });
    if (act === "remove") return run(tr("Usuwam…", "Removing…"), async () => {
      const r = await api("/remove", { id });
      if (!r.ok && r.status !== 404) throw new Error(problem(r));
      ui.imports = ui.imports.filter((i) => i.id !== id);
      ui.note = tr("Usunięto z listy importów. Playlista została.", "Removed from the import list. The playlist is still there.");
    });
  }

  window.PiterfySongImport = { load, render, ui, core };
})();
