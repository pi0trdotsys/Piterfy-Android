package eu.prosinski.piterfy.wear.update

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.io.IOException
import java.io.InputStream

/** Umowa aktualizacji z telefonu (`PiterfyWatchContract` po stronie telefonu; zgodność pilnuje `WearPhoneSetupGuardTest`). */
object PhoneUpdate {
    const val PATH_STATUS = "/piterfy/watch/status/v1"
    const val PATH_APK = "/piterfy/watch/apk/v1"
    const val VERSION = 1

    /** APK zegarka ma kilka MB; większy plik to nie nasza aktualizacja. */
    const val MAX_BYTES = 100L * 1024 * 1024

    fun status(versionCode: Long, versionName: String): ByteArray = JsonObject(
        mapOf("v" to JsonPrimitive(VERSION), "versionCode" to JsonPrimitive(versionCode), "versionName" to JsonPrimitive(versionName)),
    ).toString().toByteArray(Charsets.UTF_8)

    /** Kopiuje odebrany strumień do pliku; przekroczenie [limit] przerywa i kasuje plik. */
    @Throws(IOException::class)
    fun copy(input: InputStream, out: File, limit: Long = MAX_BYTES) {
        out.parentFile?.mkdirs()
        try {
            out.outputStream().use { os ->
                val buffer = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > limit) throw IOException("file too large")
                    os.write(buffer, 0, n)
                }
                if (total == 0L) throw IOException("empty file")
            }
        } catch (e: IOException) {
            out.delete()
            throw e
        }
    }
}

/** To, co z APK i z zainstalowanej aplikacji jest potrzebne do decyzji (bez klas Androida, żeby testować na JVM). */
data class ApkInfo(val packageName: String, val versionCode: Long, val versionName: String, val signers: Set<String>)

/** Czy odebrany plik wolno zaproponować do instalacji: ta sama aplikacja, ten sam podpis, nowszy numer. */
object UpdateCheck {
    enum class Problem { NOT_APP, OTHER_APP, OLD_VERSION, OTHER_KEY }

    fun problem(archive: ApkInfo?, installed: ApkInfo): Problem? = when {
        archive == null -> Problem.NOT_APP
        archive.packageName != installed.packageName -> Problem.OTHER_APP
        archive.versionCode <= installed.versionCode -> Problem.OLD_VERSION
        archive.signers.isEmpty() || archive.signers != installed.signers -> Problem.OTHER_KEY
        else -> null
    }
}
