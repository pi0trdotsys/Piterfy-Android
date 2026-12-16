package com.eddyizm.tempus.util

/**
 * Piterfy: czy dla danego miejsca w ogóle pytać serwer o okładkę (`getCoverArt`).
 *
 * Foldery muzyczne (`getMusicFolders`) nie mają okładek, a lista folderów podawała do Glide… nazwę folderu („Music Library”)
 * jako identyfikator okładki, więc każde wejście w Bibliotekę kończyło się błędem Subsonica 70 „Artwork not found” po stronie serwera.
 * Bez identyfikatora Glide od razu pokazuje zamiennik (ikonę folderu), czyli to samo, co użytkownik widział po nieudanym żądaniu.
 */
object PiterfyCoverRequestPlan {
    @JvmStatic
    fun fetchesFromServer(isMusicFolder: Boolean, coverId: String?): Boolean = !isMusicFolder && !coverId.isNullOrBlank()
}
