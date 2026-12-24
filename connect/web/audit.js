/* Piterfy — „Audyt biblioteki” (#/audyt): duplikaty, brakujące okładki i błędy tagów z poprawkami w dwóch krokach.
 * Dane i poprawki obsługuje serwer (audit.py w discoverze): GET /piterfy-api/audit, POST …/audit/preview, …/audit/fix (tylko
 * administrator), …/audit/undo. Cała logika (model, automat stanów, cofnięcia ważne 7 dni w localStorage `pf-audit-undo`)
 * jest w audit-core.js (testy: audit-core.test.cjs); tu jest tylko rysowanie i podłączenie do routera piterfy.js
 * (PAGES.audyt → PiterfyAudit.load / render) oraz do menu użytkownika. Nic nie stosuje się samo: najpierw „Podgląd”,
 * potem osobne „Zastosuj poprawkę”, a „Cofnij” jest pod ręką także po przeładowaniu strony. */
(function () {
  'use strict';
  const tr = globalThis.PiterfyI18n ? globalThis.PiterfyI18n.tr : (pl) => pl;
  const core = window.PiterfyAuditCore;
  if (!core || window.PiterfyAudit) return;
  const UI = '/piterfy-ui/';
  const VERSION = ((document.currentScript && document.currentScript.src.match(/[?&]v=([^&]+)/)) || [])[1];
  const PAGE = 100;       // tyle kart naraz (reszta po „Pokaż więcej”), żeby długa lista nie obciążała słabych urządzeń
  const esc = (s) => String(s == null ? '' : s).replace(/[&<>"']/g, (c) => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
  const read = (key) => { try { return localStorage.getItem(key) || ''; } catch (e) { return ''; } };
  const write = (key, value) => { try { localStorage.setItem(key, value); } catch (e) { /* bez zapisu: cofnięcie działa do przeładowania */ } };
  const token = () => read('token');

  const ui = { tab: 'duplicates', query: '', type: 'all', limit: PAGE, open: new Set(), items: {}, model: null, denied: false, loading: false, error: '', box: null };

  function addStyles() {
    if (document.getElementById('pf-audit-css')) return;
    const link = document.createElement('link');
    link.id = 'pf-audit-css';
    link.rel = 'stylesheet';
    link.href = UI + 'audit.css' + (VERSION ? '?v=' + VERSION : '');
    document.head.appendChild(link);
  }

  // ── sieć ───────────────────────────────────────────────────────────────────
  function api(path, body) {
    const headers = { 'X-ND-Authorization': 'Bearer ' + token() };
    const opts = { cache: 'no-store', headers };
    if (body) { opts.method = 'POST'; headers['Content-Type'] = 'application/json'; opts.body = JSON.stringify(body); }
    if (typeof AbortSignal !== 'undefined' && AbortSignal.timeout) opts.signal = AbortSignal.timeout(body ? 60000 : 30000);
    return fetch('/piterfy-api/audit' + path, opts).then(
      (r) => r.json().then((j) => j, () => ({})).then((j) => ({ status: r.status, ok: r.ok, json: j && typeof j === 'object' ? j : {} })),
      () => ({ status: 0, ok: false, json: {} }));
  }

  // Błędy po ludzku: PiterfyStatus.describe (status.js) daje tytuł i podpowiedź; bez modułu zostają krótkie napisy.
  const status = () => window.PiterfyStatus || null;
  function failure(input, fallback) {
    const info = status() ? status().describe(input) : null;
    return info ? { error: info.title, info } : { error: fallback };
  }

  function load() {
    addStyles();
    return api('').then((r) => {
      if (r.ok) {
        const model = core.parse(r.json);
        return model ? { generated: model.generated, model } : failure({ kind: 'format' }, tr('Serwer odpowiedział w nieznanym formacie.', 'The server replied in an unknown format.'));
      }
      if (r.status === 401) return failure({ status: 401 }, tr('Zaloguj się ponownie w Piterfy.', 'Sign in to Piterfy again.'));
      if (r.status === 404) return failure({ status: 404, source: 'piterfy-api' }, tr('Audyt jeszcze się nie policzył — wróć za kilka minut albo uruchom go na serwerze (--audit).', 'The audit is not ready yet. Come back in a few minutes or run it on the server (--audit).'));
      if (r.status === 0) return failure({ kind: 'network' }, tr('Brak połączenia z serwerem.', 'No connection to the server.'));
      return failure({ status: r.status, source: 'piterfy-api' }, tr('Serwer nie odpowiada (', 'The server is not responding (') + r.status + ').');
    });
  }

  // ── pomocnicze ─────────────────────────────────────────────────────────────
  const readUndo = () => core.undoParse(read(core.UNDO_KEY), Date.now());
  const writeUndo = (rows) => write(core.UNDO_KEY, core.undoSerialize(rows));
  const canFix = () => !ui.denied && core.adminHint(read('role')) !== 'regular';
  const stateOf = (id) => ui.items[id] || core.reduce(null, { type: 'reset' });
  const tabOf = (id) => (ui.model ? core.TABS.map((t) => t[0]).find((tab) => ui.model[tab].some((it) => it.id === id)) : '') || '';
  const itemOf = (id) => { const tab = tabOf(id); return tab ? ui.model[tab].find((it) => it.id === id) : null; };

  function toast(message) {   // jedno wspólne miejsce komunikatów: status.js → PiterfyStatus.toast
    const s = window.PiterfyStatus;
    return s && typeof s.toast === 'function' ? s.toast(message) : null;
  }

  // ── rysowanie ──────────────────────────────────────────────────────────────
  function skeleton() {
    const line = '<div class="pf-au-card pf-skeleton pf-au-skel"></div>';
    return '<header class="pf-home-head"><h1 class="pf-hello">' + tr('Audyt biblioteki', 'Library audit') + '</h1></header>' + line + line + line;
  }

  const badge = (text, cls) => '<span class="pf-au-badge' + (cls ? ' ' + cls : '') + '">' + esc(text) + '</span>';

  function trackRow(group, t, chosen, st) {
    const recommended = t.id === group.keep;
    const checked = t.id === chosen;
    const locked = st.status !== 'idle' && st.status !== 'error' && st.status !== 'previewed';
    return '<li class="pf-au-track' + (checked ? ' pf-au-keepit' : '') + '">' +
      '<label><input type="radio" name="keep-' + esc(group.id) + '" value="' + esc(t.id) + '" data-keep="' + esc(group.id) + '"' + (checked ? ' checked' : '') + (locked ? ' disabled' : '') + '>' +
      '<span class="pf-au-path">' + esc(t.path) + '</span></label>' +
      '<span class="pf-au-meta">' + badge((t.format || '?').toUpperCase()) + badge(core.formatBitrate(t.bitrate, t.format)) + badge(core.formatSize(t.size)) +
      (t.plays ? badge(t.plays + tr(' odtw.', ' plays')) : '') + (t.starred ? badge('★', 'pf-au-star') : '') + (t.rating ? badge(t.rating + '/5') : '') +
      (recommended ? badge(tr('Polecane', 'Recommended'), 'pf-au-rec') : '') + '</span></li>';
  }

  function cardBody(tab, item, st) {
    if (tab === 'duplicates') {
      const chosen = st.keep || item.keep;   // st.keep: tylko nadpisanie (inny plik niż polecany), inaczej polecany
      return '<p class="pf-au-hint">' + tr('Zaznacz plik, który ma zostać. Pozostałe trafią do kosza (można je stamtąd odzyskać).', 'Select the file to keep. The others go to the bin (you can restore them from there).') + '</p>' +
        '<ul class="pf-au-tracks" role="list">' + item.tracks.map((t) => trackRow(item, t, chosen, st)).join('') + '</ul>';
    }
    if (tab === 'no_cover') {
      return '<p class="pf-au-hint">' + tr('Serwer spróbuje pobrać okładkę (beets fetchart) albo wyciągnąć ją z pliku. Brak okładki w ' + esc(core.plural(item.tracks, 'utworze', 'utworach', 'utworach')) + '.', 'The server will try to download the cover (beets fetchart) or take it from the file. The cover is missing in ' + esc(item.tracks + (item.tracks === 1 ? ' song' : ' songs')) + '.') + '</p>';
    }
    return '<p class="pf-au-hint">' + esc(item.detail) + '</p>' +
      (item.suggest ? '<p class="pf-au-suggest">' + tr('Poprawka: pole <b>' + esc(item.suggest.field) + '</b>: „' + esc(item.suggest.from) + '” → „' + esc(item.suggest.to) + '”', 'Fix: field <b>' + esc(item.suggest.field) + '</b>: “' + esc(item.suggest.from) + '” → “' + esc(item.suggest.to) + '”') + '</p>'
        : '<p class="pf-au-hint">' + tr('Tylko informacja — serwer nie zna bezpiecznej poprawki, popraw ten tag ręcznie.', 'For information only: the server knows no safe fix, so correct this tag by hand.') + '</p>') +
      (item.items.length ? '<p class="pf-au-hint">' + tr('Dotyczy ' + esc(core.plural(item.items.length, 'utworu', 'utworów', 'utworów')) + '.', 'Affects ' + item.items.length + (item.items.length === 1 ? ' song.' : ' songs.')) + '</p>' : '');
  }

  function actions(tab, item, st) {
    if (!core.fixable(tab, item)) return '';
    const id = esc(item.id);
    const btn = (act, label, cls, extra) => '<button type="button" class="pf-au-btn' + (cls ? ' ' + cls : '') + '" data-act="' + act + '" data-id="' + id + '"' + (extra || '') + '>' + esc(label) + '</button>';
    const lock = canFix() ? '' : ' disabled title="' + tr('Tylko administrator może stosować poprawki', 'Only an administrator can apply fixes') + '"';
    let html = '';
    if (st.status === 'previewed') {
      html += '<div class="pf-au-preview" role="region" aria-label="' + tr('Podgląd poprawki', 'Fix preview') + '"><b>' + tr('Co się stanie:', 'What will happen:') + '</b><ul>' + st.actions.map((a) => '<li>' + esc(a) + '</li>').join('') + '</ul></div>' +
        '<div class="pf-au-row">' + btn('apply', tr('Zastosuj poprawkę', 'Apply the fix'), 'pf-au-go', lock) + btn('cancel', tr('Anuluj', 'Cancel'), 'pf-au-ghost') + '</div>';
    } else if (st.status === 'previewing') {
      html += '<div class="pf-au-row">' + btn('noop', tr('Sprawdzam…', 'Checking…'), '', ' disabled aria-busy="true"') + '</div>';
    } else if (st.status === 'applying') {
      html += '<div class="pf-au-row">' + btn('noop', tr('Stosuję…', 'Applying…'), '', ' disabled aria-busy="true"') + '</div>';
    } else if (st.status === 'done') {
      html += '<div class="pf-au-ok" role="status"><b>' + tr('Zrobione.', 'Done.') + '</b>' + (st.done.length ? '<ul>' + st.done.map((a) => '<li>' + esc(a) + '</li>').join('') + '</ul>' : '') +
        '<span class="pf-au-hint">' + tr('Odśwież audyt, żeby zobaczyć aktualną listę.', 'Refresh the audit to see the current list.') + '</span></div>' +
        '<div class="pf-au-row">' + (st.undo ? btn('undo', tr('Cofnij', 'Undo'), 'pf-au-ghost') : '') + '</div>';
    } else if (st.status === 'undoing') {
      html += '<div class="pf-au-row">' + btn('noop', tr('Cofam…', 'Undoing…'), '', ' disabled aria-busy="true"') + '</div>';
    } else {
      if (st.undone) html += '<div class="pf-au-ok" role="status">' + tr('Cofnięto.', 'Undone.') + '</div>';
      html += '<div class="pf-au-row">' + btn('preview', st.status === 'error' ? tr('Spróbuj ponownie', 'Try again') : tr('Podgląd', 'Preview'), '') + '</div>';
    }
    if (st.error) html = '<div class="pf-au-err" role="alert">' + esc(st.error) + '</div>' + html;
    return html;
  }

  function cardTitle(tab, item) {
    if (tab === 'duplicates') {
      const keep = item.tracks.find((t) => t.id === item.keep) || item.tracks[0];
      return ['<b>' + esc(core.baseName(keep.path)) + '</b>', tr(core.plural(item.tracks.length, 'kopia', 'kopie', 'kopii'), item.tracks.length + (item.tracks.length === 1 ? ' copy' : ' copies')) + tr(' · do odzyskania ', ' · can free up ') + core.formatSize(item.wasted)];
    }
    if (tab === 'no_cover') return ['<b>' + esc(item.album || tr('Bez nazwy albumu', 'Untitled album')) + '</b>', esc(item.artist) + (item.artist ? ' · ' : '') + tr(core.plural(item.tracks, 'utwór', 'utwory', 'utworów'), item.tracks + (item.tracks === 1 ? ' song' : ' songs'))];
    return ['<b>' + esc(core.TYPE_LABELS[item.type] || 'Tag') + '</b>', esc(item.suggest ? item.suggest.from + ' → ' + item.suggest.to : item.detail)];
  }

  function card(tab, item) {
    const st = stateOf(item.id);
    const open = ui.open.has(item.id);
    const t = cardTitle(tab, item);
    return '<article class="pf-au-card' + (open ? ' pf-au-open' : '') + (st.status === 'done' ? ' pf-au-fixed' : '') + '" data-card="' + esc(item.id) + '" role="listitem">' +
      '<button type="button" class="pf-au-head" data-act="toggle" data-id="' + esc(item.id) + '" aria-expanded="' + (open ? 'true' : 'false') + '">' +
      '<span class="pf-au-title">' + t[0] + '<small>' + (tab === 'duplicates' ? esc(t[1]) : t[1]) + '</small></span><span class="pf-au-chev" aria-hidden="true"></span></button>' +
      (open ? '<div class="pf-au-body">' + cardBody(tab, item, st) + '<div class="pf-au-actions">' + actions(tab, item, st) + '</div></div>' : '') + '</article>';
  }

  function undoSection() {
    const rows = readUndo();
    if (!rows.length) return '';
    return '<section class="pf-au-undo" aria-label="' + tr('Ostatnie poprawki', 'Recent fixes') + '"><h2>' + tr('Ostatnie poprawki', 'Recent fixes') + '</h2><ul>' + rows.map((r) =>
      '<li><span>' + esc(r.label || tr('Poprawka', 'Fix')) + '<small>' + tr(' · można cofnąć jeszcze ' + esc(core.plural(core.undoDaysLeft(r), 'dzień', 'dni', 'dni')), ' · can be undone for ' + core.undoDaysLeft(r) + (core.undoDaysLeft(r) === 1 ? ' more day' : ' more days')) + '</small></span>' +
      '<button type="button" class="pf-au-btn pf-au-ghost" data-act="undo-token" data-token="' + esc(r.token) + '">' + tr('Cofnij', 'Undo') + '</button></li>').join('') + '</ul></section>';
  }

  function listHtml() {
    const items = core.view(ui.model, ui.tab, ui.query, ui.tab === 'tag_issues' ? ui.type : 'all');
    if (!items.length) {
      const empty = ui.query || ui.type !== 'all' ? tr('Nic nie pasuje do filtra.', 'Nothing matches the filter.') : tr('Nic do poprawienia w tej kategorii. 🎉', 'Nothing to fix in this category. 🎉');
      return '<p class="pf-au-empty">' + empty + '</p>';
    }
    const shown = items.slice(0, ui.limit);
    return '<div class="pf-au-list" role="list">' + shown.map((it) => card(ui.tab, it)).join('') + '</div>' +
      (items.length > shown.length ? '<div class="pf-au-row"><button type="button" class="pf-au-btn pf-au-ghost" data-act="more">' + tr('Pokaż więcej (', 'Show more (') + (items.length - shown.length) + ')</button></div>' : '');
  }

  function tabsHtml() {
    const c = core.counts(ui.model);
    return '<div class="pf-au-tabs" role="tablist" aria-label="' + tr('Kategorie audytu', 'Audit categories') + '">' + core.TABS.map((t) =>
      '<button type="button" role="tab" class="pf-au-tab" data-act="tab" data-tab="' + t[0] + '" aria-selected="' + (ui.tab === t[0] ? 'true' : 'false') + '">' +
      esc(t[1]) + ' <span class="pf-au-count">' + (c[t[0]] || 0) + '</span></button>').join('') + '</div>';
  }

  function toolsHtml() {
    const types = ui.tab === 'tag_issues' ? core.issueTypes(ui.model) : [];
    return '<div class="pf-au-tools"><label class="pf-au-search"><span class="pf-au-sr">' + tr('Szukaj', 'Search') + '</span><input type="search" data-q placeholder="' + tr('Szukaj w tej kategorii', 'Search in this category') + '" value="' + esc(ui.query) + '" autocomplete="off"></label>' +
      (types.length > 1 ? '<label class="pf-au-type"><span class="pf-au-sr">' + tr('Rodzaj błędu', 'Type of error') + '</span><select data-type><option value="all">' + tr('Wszystkie rodzaje', 'All types') + '</option>' +
        types.map((t) => '<option value="' + esc(t) + '"' + (ui.type === t ? ' selected' : '') + '>' + esc(core.TYPE_LABELS[t] || t) + '</option>').join('') + '</select></label>' : '') + '</div>';
  }

  function page() {
    const m = ui.model;
    const ago = core.formatAgo(m.generated);
    const note = canFix() ? '' : '<p class="pf-au-note" role="note">' + tr('Poprawki może stosować tylko administrator Navidrome. Widzisz dane tylko do odczytu (podgląd działa).', 'Only a Navidrome administrator can apply fixes. You see read-only data (the preview works).') + '</p>';
    return '<header class="pf-home-head"><h1 class="pf-hello">' + tr('Audyt biblioteki', 'Library audit') + '</h1><span class="pf-page-meta">' +
      (ago ? tr('Ostatnio sprawdzono ', 'Last checked ') + esc(ago) : tr('Audyt biblioteki', 'Library audit')) + '</span>' +
      '<button type="button" class="pf-au-btn pf-au-ghost pf-au-refresh" data-act="refresh"' + (ui.loading ? ' disabled aria-busy="true"' : '') + '>' + (ui.loading ? tr('Odświeżam…', 'Refreshing…') : tr('Odśwież audyt', 'Refresh the audit')) + '</button></header>' +
      note + tabsHtml() + toolsHtml() + '<div class="pf-au-panel" role="tabpanel">' + listHtml() + '</div>' + undoSection();
  }

  function draw() {
    const box = ui.box;
    if (!box || !box.isConnected) return;
    const focus = document.activeElement;
    const keep = focus && box.contains(focus) ? { act: focus.getAttribute('data-act'), id: focus.getAttribute('data-id'), tab: focus.getAttribute('data-tab'), q: focus.hasAttribute('data-q'), start: focus.selectionStart } : null;
    box.innerHTML = ui.error && !ui.model
      ? '<header class="pf-home-head"><h1 class="pf-hello">' + tr('Audyt biblioteki', 'Library audit') + '</h1></header><p class="pf-au-err" role="alert">' + esc(ui.error) + '</p>' +
        '<div class="pf-au-row"><button type="button" class="pf-au-btn" data-act="refresh">' + tr('Spróbuj ponownie', 'Try again') + '</button></div>'
      : page();
    if (!keep) return;
    let target = null;
    if (keep.q) target = box.querySelector('[data-q]');
    else if (keep.tab) target = box.querySelector('[data-tab="' + keep.tab + '"]');
    else if (keep.act && keep.id) target = box.querySelector('[data-act="' + keep.act + '"][data-id="' + keep.id + '"]') || box.querySelector('[data-act="toggle"][data-id="' + keep.id + '"]');
    else if (keep.act) target = box.querySelector('[data-act="' + keep.act + '"]');
    if (target && target.focus) { target.focus(); if (keep.q && keep.start != null) { try { target.setSelectionRange(keep.start, keep.start); } catch (e) { /* pole bez zaznaczenia */ } } }
  }

  // ── akcje ──────────────────────────────────────────────────────────────────
  function dispatch(id, event) {
    ui.items[id] = core.reduce(stateOf(id), event);
    draw();
  }

  function preview(id) {
    const item = itemOf(id);
    if (!item) return;
    const st = stateOf(id);
    const before = st.status;
    dispatch(id, { type: 'preview' });
    if (stateOf(id).status !== 'previewing' || before === 'previewing') return;
    api('/preview', core.previewBody(item, st.keep)).then((r) => {
      if (r.status === 403) ui.denied = true;
      if (r.ok && Array.isArray(r.json.actions)) dispatch(id, { type: 'preview_ok', actions: r.json.actions, keep: r.json.keep });
      else dispatch(id, { type: 'preview_fail', status: r.status, message: r.json && (r.json.error || r.json.detail) });
    });
  }

  function apply(id) {
    const item = itemOf(id);
    if (!item || !canFix()) return;
    const st = stateOf(id);
    dispatch(id, { type: 'apply', confirmed: true });
    if (stateOf(id).status !== 'applying') return;
    api('/fix', core.fixBody(item, st.keep)).then((r) => {
      if (r.status === 403) ui.denied = true;
      if (r.ok && r.json.ok === true) {
        const undo = r.json.undo ? String(r.json.undo) : '';
        if (undo) writeUndo(core.undoAdd(readUndo(), { token: undo, id, label: core.labelFor(tabOf(id), item) }, Date.now()));
        dispatch(id, { type: 'apply_ok', undo, done: r.json.done });
        toast(tr('Poprawka zastosowana' + (undo ? ' — można ją cofnąć.' : '.'), 'Fix applied.' + (undo ? ' You can undo it.' : '')));
      } else {
        dispatch(id, { type: 'apply_fail', status: r.status, message: r.json && (r.json.error || r.json.detail) });
      }
    });
  }

  function undo(token, id) {
    if (!token) return;
    if (id) dispatch(id, { type: 'undo' });
    api('/undo', core.undoBody(token)).then((r) => {
      if (r.status === 403) ui.denied = true;
      if (r.ok && r.json.ok !== false) {
        writeUndo(core.undoRemove(readUndo(), token));
        if (id) dispatch(id, { type: 'undo_ok' }); else draw();
        toast(tr('Cofnięto.', 'Undone.'));
      } else if (r.status === 404 || r.status === 410) {   // token wygasł albo już użyty: zdejmujemy go z listy
        writeUndo(core.undoRemove(readUndo(), token));
        if (id) dispatch(id, { type: 'undo_fail', status: 404 }); else draw();
        toast(tr('Tego nie da się już cofnąć.', 'This can no longer be undone.'));
      } else if (id) dispatch(id, { type: 'undo_fail', status: r.status, message: r.json && (r.json.error || r.json.detail) });
      else { draw(); toast(core.failText(r.status, r.json && r.json.error, tr('cofnięcia', 'undo'))); }
    });
  }

  function reload() {
    if (ui.loading) return;
    ui.loading = true;
    draw();
    load().then((d) => {
      ui.loading = false;
      if (d.model) { ui.model = d.model; ui.error = ''; ui.items = {}; ui.open = new Set(); ui.limit = PAGE; } else if (!ui.model) ui.error = d.error || '';
      else toast(d.info ? d.info.title + '.' : (d.error || tr('Nie udało się odświeżyć audytu.', 'Could not refresh the audit.')));
      draw();
    });
  }

  function onClick(e) {
    const el = e.target.closest ? e.target.closest('[data-act]') : null;
    if (!el || !ui.box || !ui.box.contains(el)) return;
    const act = el.getAttribute('data-act'), id = el.getAttribute('data-id');
    if (act === 'toggle') { if (ui.open.has(id)) ui.open.delete(id); else ui.open.add(id); draw(); }
    else if (act === 'tab') { ui.tab = el.getAttribute('data-tab'); ui.query = ''; ui.type = 'all'; ui.limit = PAGE; draw(); }
    else if (act === 'more') { ui.limit += PAGE; draw(); }
    else if (act === 'refresh') reload();
    else if (act === 'preview') preview(id);
    else if (act === 'apply') apply(id);
    else if (act === 'cancel') dispatch(id, { type: 'cancel' });
    else if (act === 'undo') undo(stateOf(id).undo, id);
    else if (act === 'undo-token') { const token2 = el.getAttribute('data-token'); const row = readUndo().find((r) => r.token === token2); undo(token2, row && itemOf(row.id) && stateOf(row.id).status === 'done' ? row.id : ''); }
  }

  function onInput(e) {
    const t = e.target;
    if (t.hasAttribute && t.hasAttribute('data-q')) { ui.query = t.value; ui.limit = PAGE; draw(); }
  }

  function onChange(e) {
    const t = e.target;
    if (!t || !t.getAttribute) return;
    if (t.hasAttribute('data-type')) { ui.type = t.value; ui.limit = PAGE; draw(); }
    else if (t.hasAttribute('data-keep')) { const id = t.getAttribute('data-keep'); dispatch(id, { type: 'choose_keep', keep: core.chooseKeep(itemOf(id), t.value) }); }
  }

  /** Wołane przez router (piterfy.js): rysuje stronę w `box` z danych z load(). */
  function render(box, d) {
    addStyles();
    ui.box = box;
    // dane z routera (zapamiętane do 60 s) nie nadpisują świeższego audytu pobranego przyciskiem „Odśwież audyt”
    const newer = d && d.model && (!ui.model || (Date.parse(d.model.generated) || 0) > (Date.parse(ui.model.generated) || 0));
    if (newer) { ui.model = d.model; ui.error = ''; ui.items = {}; } else if (!ui.model) ui.error = (d && d.error) || tr('Brak danych audytu.', 'No audit data.');
    if (!box.getAttribute('data-au-bound')) {
      box.setAttribute('data-au-bound', '1');
      box.addEventListener('click', onClick);
      box.addEventListener('input', onInput);
      box.addEventListener('change', onChange);
    }
    draw();
  }

  window.PiterfyAudit = { load, render, skeleton, reload, ui, core };
})();
