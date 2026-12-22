package eu.prosinski.piterfy.wear.update

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.app.NotificationCompat
import eu.prosinski.piterfy.wear.MainActivity
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.graph
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.Executors

/**
 * Aktualizacja aplikacji na zegarku przesłana z telefonu. Plik czeka w `files/update`, aż użytkownik dotknie
 * „Zainstaluj aktualizację”; system i tak prosi o potwierdzenie. Nic nie instaluje się samo.
 */
class WatchUpdater(private val context: Context) {
    private val dir = File(context.filesDir, "update")
    private val ready = File(dir, "ready.apk")
    private val io = Executors.newSingleThreadExecutor()

    /** Tu usługa Data Layer (albo kompilacja debug) zapisuje odbierany plik przed sprawdzeniem. */
    val incoming = File(dir, "incoming.apk")

    private val pendingState = MutableStateFlow<String?>(null)
    /** Numer wersji czekającej na instalację albo null. */
    val pending: StateFlow<String?> get() = pendingState

    private val messageState = MutableStateFlow<Int?>(null)
    /** Komunikat o ostatniej instalacji (zasób tekstu) albo null. */
    val message: StateFlow<Int?> get() = messageState

    fun clearMessage() { messageState.value = null }

    /** Sprawdza odebrany plik; dobry staje się propozycją (i powiadomieniem), zły jest kasowany. */
    fun accept(file: File = incoming): UpdateCheck.Problem? {
        val archive = archiveInfo(file)
        val problem = UpdateCheck.problem(archive, installedInfo())
        if (problem != null) { file.delete(); return problem }
        if (file != ready) { ready.delete(); if (!file.renameTo(ready)) { file.copyTo(ready, overwrite = true); file.delete() } }
        pendingState.value = archive!!.versionName
        notifyReady(archive.versionName)
        return null
    }

    /** Stan po starcie aplikacji: plik, który nie jest już nowszy (np. po udanej aktualizacji), znika. */
    fun refresh() = io.execute {
        val archive = if (ready.exists()) archiveInfo(ready) else null
        if (UpdateCheck.problem(archive, installedInfo()) != null) { ready.delete(); pendingState.value = null }
        else pendingState.value = archive!!.versionName
    }

    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Ekran systemowy „Instaluj nieznane aplikacje”; false, gdy zegarek go nie ma. */
    fun openInstallPermission(): Boolean = runCatching {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.isSuccess

    /** Oddaje plik instalatorowi systemowemu; wynik wraca do [UpdateInstallReceiver]. */
    fun install() = io.execute {
        if (!ready.exists()) { pendingState.value = null; return@execute }
        messageState.value = null
        runCatching {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(context.packageName)
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("piterfy.apk", 0, ready.length()).use { out ->
                    ready.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val result = PendingIntent.getBroadcast(
                    context, id, Intent(context, UpdateInstallReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or if (android.os.Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
                )
                session.commit(result.intentSender)
            }
        }.onFailure { messageState.value = R.string.update_failed }
    }

    internal fun installFailed(status: Int) {
        messageState.value = if (status == PackageInstaller.STATUS_FAILURE_ABORTED) R.string.update_cancelled else R.string.update_failed
    }

    private fun notifyReady(version: String) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.update_channel), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 1, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(context.getString(R.string.update_ready_title))
            .setContentText(context.getString(R.string.update_ready_text, version))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { manager.notify(NOTIFICATION_ID, notification) }
    }

    private fun installedInfo(): ApkInfo = info(context.packageManager.getPackageInfo(context.packageName, flags()))!!

    private fun archiveInfo(file: File): ApkInfo? =
        runCatching { context.packageManager.getPackageArchiveInfo(file.absolutePath, flags())?.let(::info) }.getOrNull()

    private fun flags() = PackageManager.GET_SIGNING_CERTIFICATES

    private fun info(pi: PackageInfo): ApkInfo? {
        val signing = pi.signingInfo
        val signatures = signing?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
        return ApkInfo(
            pi.packageName,
            pi.longVersionCode,
            pi.versionName.orEmpty(),
            signatures?.map { it.toByteArray().contentToString() }?.toSet().orEmpty(),
        )
    }

    private companion object {
        const val CHANNEL = "piterfy_wear_update"
        const val NOTIFICATION_ID = 4712
    }
}

/** Wynik instalacji: system prosi o potwierdzenie (pokazujemy jego okno) albo zwraca błąd. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { context.graph.updater.installFailed(PackageInstaller.STATUS_FAILURE) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> context.graph.updater.installFailed(status)
        }
    }
}
