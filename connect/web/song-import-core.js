/* Piterfy — import listy utworów (#/import), czysta logika bez DOM (testy: song-import-core.test.cjs). */
(function (root, factory) {
  const api = factory();
  if (typeof module === "object" && module.exports) module.exports = api;
  else root.PiterfySongImportCore = api;
})(typeof window !== "undefined" ? window : globalThis, () => {
  "use strict";
  const MAX_BYTES = 8 * 1024 * 1024;

  /** Nazwa playlisty z nazwy pliku: „Liked_Songs (1).csv” → „Liked Songs”. Pliki danych Spotify mają nazwy list w środku → "". */
  function nameFromFile(file) {
    const base = String(file || "").split(/[\\/]/).pop().replace(/\.(csv|json|txt|tsv)$/i, "");
    if (/^(YourLibrary|Playlist\d*)$/i.test(base)) return "";
    return base.replace(/_+/g, " ").replace(/\s*\(\d+\)$/, "").trim().slice(0, 120);
  }

  const query = (track) => [String(track.artist || "").split(/[;,]/)[0], track.title].map((s) => String(s || "").trim()).filter(Boolean).join(" ");

  /** Sklepy z plikami bez zabezpieczeń: wyszukiwanie utworu w nowej karcie. */
  function shops(track) {
    const q = encodeURIComponent(query(track));
    return [
      { name: "Bandcamp", url: "https://bandcamp.com/search?item_type=t&q=" + q },
      { name: "Qobuz", url: "https://www.qobuz.com/pl-pl/search/tracks/" + q },
    ];
  }

  /** Lista braków jako CSV, którą można z powrotem wczytać. Wartość zaczynająca się od = + - @ dostaje apostrof, by arkusz nie uruchomił formuły. */
  function missingCsv(tracks) {
    const cell = (v) => '"' + String(v || "").replace(/^([=+\-@])/, "'$1").replace(/"/g, '""') + '"';
    return "\ufeff" + [["Artist", "Title", "Album"]].concat(tracks.map((t) => [t.artist, t.title, t.album])).map((row) => row.map(cell).join(",")).join("\r\n") + "\r\n";
  }

  /** Procent utworów w bibliotece; 100 tylko, gdy naprawdę jest wszystko. */
  function percent(item) {
    if (!item.total) return 0;
    return item.have >= item.total ? 100 : Math.min(99, Math.round(item.have / item.total * 100));
  }

  const signature = (imports) => "i" + (imports || []).map((i) => [i.id, i.have, i.checked, i.removed].join(":")).join("|");

  return { MAX_BYTES, nameFromFile, query, shops, missingCsv, percent, signature };
});
