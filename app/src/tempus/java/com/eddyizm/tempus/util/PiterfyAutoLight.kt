package com.eddyizm.tempus.util

/**
 * Piterfy: lekki tryb Android Auto na małe i słabe ekrany (np. przenośny wyświetlacz 7 cali). Aplikacja działa na telefonie, a ekran pokazuje
 * tylko przesłany obraz, więc „lekko” znaczy: cztery stałe zakładki, same listy, małe okładki, mało danych na wiersz i odpowiedzi z pamięci.
 * Czysta logika bez Androida (testy jednostkowe).
 */
object PiterfyAutoLight {
    /** Zakładki od lewej; Start działa bez sieci, więc jest pierwszy. */
    @JvmField
    val TABS = listOf(ConstantsAA.HOME_ID, ConstantsAA.MUSIC_ID, ConstantsAA.PODCAST_ID, ConstantsAA.RADIO_ID)

    const val DEFAULT_TABS = 4
    const val CONTINUE_LIMIT = 5

    data class Tabs(val root: List<String>, val moved: List<String>)

    /** [limit] zakładek zgłoszony przez samochód (0 = nie podał). Zakładki, które się nie mieszczą, przechodzą na koniec Startu. */
    @JvmStatic
    fun tabs(limit: Int): Tabs {
        val count = (if (limit <= 0) DEFAULT_TABS else limit).coerceIn(1, TABS.size)
        return Tabs(TABS.take(count), TABS.drop(count))
    }

    /** Zakładka Muzyka: od rzeczy wybieranych w trasie do przeglądania całej biblioteki. */
    @JvmField
    val MUSIC = listOf(
        ConstantsAA.PLAYLIST_ID,
        ConstantsAA.PITERFY_FOR_YOU_ID,
        ConstantsAA.STARRED_BUNDLE_ID,
        ConstantsAA.LAST_PLAYED_ID,
        ConstantsAA.RECENTLY_ADDED_ID,
        ConstantsAA.ARTISTS_ID,
        ConstantsAA.ALBUMS_ID,
        ConstantsAA.GENRES_ID,
        ConstantsAA.MYMIX_ID,
        ConstantsAA.DISCOVERYMIX_ID,
        ConstantsAA.RANDOM_ID,
        ConstantsAA.MOST_PLAYED_ID,
        ConstantsAA.FOLDER_ID,
    )

    // ── jak długo lista jest świeża ──

    private const val SHORT_MS = 20_000L
    private const val LONG_MS = 5L * 60_000L

    /** Tyle najwyżej czekamy na serwer, gdy mamy starszą listę do pokazania, i gdy nie mamy żadnej. */
    const val WAIT_WITH_STALE_MS = 4_000L
    const val WAIT_MS = 15_000L

    /** Starszą listę pokazujemy przy braku sieci najwyżej przez dobę. */
    const val STALE_MS = 24L * 3_600_000L

    private val changing = setOf(
        ConstantsAA.HOME_ID, ConstantsAA.CONTINUE_ID, ConstantsAA.LISTEN_LATER_ID, ConstantsAA.DOWNLOADED_ID,
        ConstantsAA.RANDOM_ID, ConstantsAA.RECENT_TRACKS_ID, ConstantsAA.LAST_PLAYED_ID, ConstantsAA.PODCAST_ID,
    )

    /**
     * Listy, które zmieniają się od słuchania albo są losowe, trzymamy krótko (wystarczy na kolejne strony tej samej listy, które inaczej
     * losowałyby się od nowa); resztę pięć minut.
     */
    @JvmStatic
    fun freshMs(parentId: String): Long = if (parentId in changing) SHORT_MS else LONG_MS

    /** Klucz listy w pamięci: inne konto albo inne ustawienia widoku to inna lista. */
    @JvmStatic
    fun cacheKey(account: String, settings: String, parentId: String): String = "$account|$settings|$parentId"

    // ── podcasty ──

    const val SHOWS_FOR_NEWEST = 6
    const val NEWEST_EPISODES = 30
    const val EPISODES = 100

    /** Audycje od ostatnio uaktualnionej ([latestOf] = czas najnowszego odcinka, 0 = nieznany); nieznane na końcu, po nazwie. */
    @JvmStatic
    fun <T> orderShows(shows: List<T>, nameOf: (T) -> String, latestOf: (T) -> Long): List<T> =
        shows.map { Triple(it, latestOf(it), nameOf(it).lowercase()) }
            .sortedWith(compareByDescending<Triple<T, Long, String>> { it.second }.thenBy { it.third })
            .map { it.first }

    /** Najnowsze nieodsłuchane odcinki z kilku audycji, bez powtórzeń. */
    @JvmStatic
    fun <T> newest(lists: List<List<T>>, idOf: (T) -> String, createdOf: (T) -> Long, completed: (T) -> Boolean): List<T> =
        lists.flatten().distinctBy(idOf).filterNot(completed).sortedByDescending(createdOf).take(NEWEST_EPISODES)

    // ── dodatkowe pola wiersza ──

    private val keep = setOf("id", "parent_id", "type", "duration")

    /**
     * Czy pole `extras` ma iść do samochodu. Zostaje to, z czego korzysta Auto (style, nagłówki grup, postęp) i nasze rozpoznanie elementu;
     * odpada kilkadziesiąt pól utworu, w tym adres strumienia z danymi logowania. Cały utwór pamiętamy w aplikacji ([PiterfyAutoLists]).
     */
    @JvmStatic
    fun keepsExtra(key: String): Boolean = key in keep || key.startsWith("android.") || key.startsWith("androidx.")
}
