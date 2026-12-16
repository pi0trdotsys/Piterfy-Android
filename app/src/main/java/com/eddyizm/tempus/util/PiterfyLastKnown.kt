package com.eddyizm.tempus.util

import com.eddyizm.tempus.App
import com.eddyizm.tempus.subsonic.models.AlbumID3
import com.eddyizm.tempus.subsonic.models.Genre
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import java.io.File

/**
 * Piterfy: „ostatnio znane” listy albumów strony głównej. Zapisywane na dysku po każdym udanym pobraniu, żeby przy
 * następnym wejściu półki pokazały się od razu (zamiast pustej strony i kręcącego się kółka), a odświeżenie z serwera
 * podmieniło je po chwili. Klucz zawiera serwer i wybraną bibliotekę, więc po przełączeniu biblioteki nie pokaże się cudza lista.
 * Odczyty i zapisy plików idą przez [PiterfyBackground] (wątek tła): główny wątek nie dotyka dysku ani nie parsuje JSON-a.
 */
object PiterfyLastKnown {
    private const val DIR = "piterfy_last_known"
    private const val MAX_ITEMS = 40
    private val type = object : TypeToken<List<AlbumID3>>() {}.type
    private val genreType = object : TypeToken<List<Genre>>() {}.type

    /** Nazwa pliku dla listy [key] z danego serwera i biblioteki (znaki spoza liter, cyfr i „-_” zamieniane na „_”). */
    @JvmStatic
    fun fileName(server: String?, folder: String?, key: String): String =
        listOf(server ?: "", folder ?: "", key).joinToString("__") { it.replace(Regex("[^A-Za-z0-9_-]"), "_") } + ".json"

    private fun file(key: String): File? = try {
        File(File(App.getContext().filesDir, DIR), fileName(Preferences.getServerId(), Preferences.getActiveMusicFolderId(), key))
    } catch (e: RuntimeException) { null }

    private fun <T> read(f: File?, listType: java.lang.reflect.Type): List<T>? {
        if (f == null || !f.isFile) return null
        return try {
            f.readText().let { Gson().fromJson<List<T>>(it, listType) }?.takeIf { it.isNotEmpty() }
        } catch (e: Exception) { null }   // uszkodzony JSON to po prostu brak pamięci podręcznej
    }

    /** Ostatnio zapisana lista albumów albo null (brak pliku, uszkodzony plik, brak aplikacji). Czyta dysk: nie wołać z głównego wątku. */
    @JvmStatic
    fun albums(key: String): List<AlbumID3>? = read(file(key), type)

    /**
     * Jak [albums], ale bez blokowania głównego wątku: plik (serwer i biblioteka z chwili wywołania) czyta i parsuje wątek tła,
     * a [done] dostaje wynik na głównym wątku (null, gdy nic nie ma). Wołający sam pilnuje, czy wynik nadal jest aktualny.
     */
    @JvmStatic
    fun albumsAsync(key: String, done: java.util.function.Consumer<List<AlbumID3>?>) {
        val f = file(key)
        PiterfyBackground.load({ read<AlbumID3>(f, type) }, done)
    }

    /**
     * Zapisuje świeżą, PRAWDZIWĄ odpowiedź serwera: niepusta zastępuje zapamiętaną listę, pusta ją usuwa (serwer powiedział, że
     * nic nie ma, więc następnym razem nie pokazujemy nieaktualnych okładek). Odpowiedzi z błędu tu nie trafiają: te w ogóle nie
     * zmieniają zapamiętanej listy ([PiterfyLastKnown.saveAlbums] ignoruje puste).
     */
    @JvmStatic
    fun rememberAlbums(key: String, albums: List<AlbumID3>?) {
        if (albums == null) return
        if (albums.isEmpty()) clear(key) else saveAlbums(key, albums)
    }

    /** Usuwa zapamiętaną listę [key] (np. po tym, jak serwer zwrócił pustą). */
    @JvmStatic
    fun clear(key: String) {
        val f = file(key) ?: return
        PiterfyBackground.run { try { f.delete() } catch (e: Exception) { /* nic do usunięcia albo brak praw */ } }   // dysk poza głównym wątkiem
    }

    /** Zapisuje listę (pusta nie nadpisuje poprzedniej). Błędy zapisu są ignorowane: to tylko przyspieszenie. */
    @JvmStatic
    fun saveAlbums(key: String, albums: List<AlbumID3>?) {
        if (albums.isNullOrEmpty()) return
        val f = file(key) ?: return
        write(f, albums.take(MAX_ITEMS), type)   // kopia tu, na wątku wywołującym: lista z LiveData może się zmienić, zanim zapis ruszy
    }

    /** Zapis pliku w tle: najpierw plik tymczasowy, potem podmiana (przerwany zapis nie psuje poprzedniej listy). */
    private fun write(f: File, items: List<Any?>, listType: java.lang.reflect.Type) = PiterfyBackground.run {
        try {
            f.parentFile?.mkdirs()
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(Gson().toJson(items, listType))
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (e: Exception) { /* brak miejsca albo praw: bez pamięci podręcznej */ }
    }

    /** Ostatnio zapisana lista gatunków (próbka z Biblioteki) albo null. Czyta dysk: nie wołać z głównego wątku. */
    @JvmStatic
    fun genres(key: String): List<Genre>? = read(file("genres__$key"), genreType)

    /** Jak [genres], ale bez blokowania głównego wątku (zob. [albumsAsync]). */
    @JvmStatic
    fun genresAsync(key: String, done: java.util.function.Consumer<List<Genre>?>) {
        val f = file("genres__$key")
        PiterfyBackground.load({ read<Genre>(f, genreType) }, done)
    }

    /** Zapisuje próbkę gatunków (pusta nie nadpisuje poprzedniej). */
    @JvmStatic
    fun saveGenres(key: String, genres: List<Genre>?) {
        if (genres.isNullOrEmpty()) return
        val f = file("genres__$key") ?: return
        write(f, genres.take(MAX_ITEMS), genreType)
    }
}
