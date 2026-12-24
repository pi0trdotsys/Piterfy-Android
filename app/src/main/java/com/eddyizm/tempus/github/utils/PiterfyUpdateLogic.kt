package com.eddyizm.tempus.github.utils

import com.eddyizm.tempus.github.models.LatestRelease
import java.util.Locale

/**
 * Piterfy: czysta logika aktualizacji z GitHuba (bez Androida, testowana na JVM), ta sama zasada co w Szpili i Kropi:
 * kanałem jest ostatnie wydanie (nie szkic, nie pre-release), pobieramy wyłącznie APK z wydań tego repozytorium,
 * a wariant (tempus / degoogled) dobiera plik `app-<wariant>-release.apk`. Wersje mają postać `4.29.0-piterfy.14`.
 */
object PiterfyUpdateLogic {
    const val REPO = "pi0trdotsys/piterfy-android"
    const val ALLOWED_PREFIX = "https://github.com/$REPO/releases/download/"

    data class Update(
        /** „4.29.0-piterfy.14”: tag bez początkowego „v”. */
        val version: String,
        val title: String,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val size: Long,
        /** Mała litera hex SHA-256, który GitHub podaje dla pliku, albo „”. */
        val sha256: String,
        val htmlUrl: String,
    )

    fun assetName(flavor: String) = "app-$flavor-release.apk"

    /** APK aplikacji na zegarek (Wear OS) z tego samego wydania. */
    fun watchAssetName(flavor: String) = "piterfy-wear-$flavor-release.apk"

    /** Tylko pliki z wydań tego repozytorium (bez wielkości liter, bez „..”). */
    fun allowedUrl(url: String?): Boolean {
        if (url == null) return false
        val u = url.lowercase(Locale.ROOT)
        return u.startsWith(ALLOWED_PREFIX.lowercase(Locale.ROOT)) && u.endsWith(".apk") && !url.contains("..")
    }

    /** „sha256:abc…” albo „abc…” → hex małymi literami, albo „” gdy brak lub to nie SHA-256. */
    fun normalizeSha(digest: String?): String {
        var d = digest?.trim()?.lowercase(Locale.ROOT) ?: return ""
        if (d.startsWith("sha256:")) d = d.removePrefix("sha256:")
        return if (Regex("[0-9a-f]{64}").matches(d)) d else ""
    }

    /** Czy tag wydania jest nowszy od zainstalowanej wersji (obie w postaci `x.y.z-piterfy.n`). */
    fun isNewer(current: String?, remote: String?): Boolean = UpdateUtil.isNewer(current, remote)

    /** Wydanie jako aktualizacja dla danego wariantu albo null (szkic, pre-release, obcy tag, brak dozwolonego APK). */
    fun pick(release: LatestRelease?, flavor: String): Update? = pickAsset(release, assetName(flavor))

    /** Jak [pick], tylko dla APK zegarka. */
    fun pickWatch(release: LatestRelease?, flavor: String): Update? = pickAsset(release, watchAssetName(flavor))

    private fun pickAsset(release: LatestRelease?, wanted: String): Update? {
        if (release == null || release.draft == true || release.prerelease == true) return null
        val tag = release.tagName ?: return null
        val version = tag.removePrefix("v").removePrefix("V")
        if (!VERSION.matches(version)) return null
        val asset = release.assets.firstOrNull { it.name.equals(wanted, ignoreCase = true) && allowedUrl(it.browserDownloadUrl) }
            ?: return null
        return Update(
            version = version,
            title = release.name?.takeIf { it.isNotBlank() } ?: "Piterfy $version",
            notes = release.body.orEmpty(),
            apkUrl = asset.browserDownloadUrl!!,
            apkName = asset.name ?: wanted,
            size = (asset.size ?: 0).toLong(),
            sha256 = normalizeSha(asset.digest),
            htmlUrl = release.htmlUrl.orEmpty(),
        )
    }

    /** Punkty z opisu wydania (linie zaczynające się od „- ”), bez znaczników Markdown, najwyżej [max]. */
    fun notes(body: String?, max: Int = 8): List<String> =
        body.orEmpty().lines().map { it.trim() }.filter { it.startsWith("- ") }
            .map { it.removePrefix("- ").replace("**", "").replace("`", "").trim() }
            .filter { it.isNotEmpty() }.take(max)

    /** Zmiany z jednego wydania. */
    data class Changes(val version: String, val items: List<String>)

    private val VERSION = Regex("\\d+\\.\\d+\\.\\d+-piterfy\\.\\d+")

    /**
     * Opisy wszystkich wydań nowszych od [installed], aż do [latest], od najnowszego: każdy pod nagłówkiem „## wersja”.
     * Gdy na liście [releases] ich nie ma, zostaje opis samego [latest].
     */
    fun notesSince(releases: List<LatestRelease>, installed: String?, latest: Update): String {
        val sections = releases.filter { it.draft != true && it.prerelease != true }
            .map { it.tagName.orEmpty().removePrefix("v").removePrefix("V") to it.body.orEmpty() }
            .filter { (version, _) -> VERSION.matches(version) && isNewer(installed, version) && !isNewer(latest.version, version) }
            .sortedWith { a, b -> if (isNewer(a.first, b.first)) 1 else if (isNewer(b.first, a.first)) -1 else 0 }
        return if (sections.isEmpty()) latest.notes else sections.joinToString("\n\n") { (version, body) -> "## $version\n$body" }
    }

    /** Zmiany z [update] po wydaniach, bez tych, które [installed] już ma. */
    fun changes(update: Update, installed: String?): List<Changes> {
        val found = mutableListOf(update.version to StringBuilder())
        update.notes.lines().forEach { line ->
            val version = line.trim().removePrefix("## ").takeIf { line.startsWith("## ") && VERSION.matches(it) }
            if (version != null) found += version to StringBuilder() else found.last().second.appendLine(line)
        }
        return found.filter { isNewer(installed, it.first) }.map { (version, body) ->
            // Wydanie opisane jednym zdaniem, bez punktów, też ma być na liście.
            Changes(version, notes(body.toString(), Int.MAX_VALUE).ifEmpty { listOfNotNull(body.lines().firstOrNull { it.isNotBlank() }?.trim()) })
        }.filter { it.items.isNotEmpty() }
    }

    /** „Później” ukrywa propozycję tej wersji na tyle czasu (ręczne sprawdzenie pokazuje ją zawsze). */
    const val LATER_MS = 24L * 60 * 60 * 1000

    /** Automatyczne pytanie GitHuba nie częściej niż co tyle (przy starcie i powrocie do aplikacji). */
    const val CHECK_EVERY_MS = 3L * 60 * 60 * 1000

    /** Zadanie w tle pyta najwyżej tak często. */
    const val BACKGROUND_EVERY_MS = 6L * 60 * 60 * 1000

    fun checkDue(now: Long, last: Long, every: Long = CHECK_EVERY_MS): Boolean = last <= 0 || now < last || now - last >= every

    fun laterActive(now: Long, laterAt: Long, version: String, laterVersion: String?): Boolean =
        laterVersion == version && laterAt > 0 && now >= laterAt && now - laterAt < LATER_MS
}
