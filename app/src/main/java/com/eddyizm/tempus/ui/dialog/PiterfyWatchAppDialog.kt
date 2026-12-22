package com.eddyizm.tempus.ui.dialog

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import androidx.appcompat.app.AlertDialog
import com.eddyizm.tempus.BuildConfig
import com.eddyizm.tempus.R
import com.eddyizm.tempus.github.utils.PiterfyUpdateLogic
import com.eddyizm.tempus.util.PiterfyFeedback
import com.eddyizm.tempus.util.PiterfyWatchUpdate
import com.eddyizm.tempus.util.PiterfyWatchUpdateState
import com.eddyizm.tempus.util.PiterfyWatchUpdateState.Kind
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Piterfy: „Piterfy na zegarku”. Aktualizacja zainstalowanej aplikacji na zegarku (tylko `tempus`) i instrukcja pierwszej
 * instalacji przez adb: telefon nie może sam zainstalować aplikacji na zegarku po raz pierwszy.
 */
object PiterfyWatchAppDialog {
    const val RELEASES_URL = "https://github.com/${PiterfyUpdateLogic.REPO}/releases/latest"

    /** Polecenia na komputerze z adb (adres i porty z zegarka: Opcje programisty → Debugowanie bezprzewodowe). */
    fun commands(flavor: String = BuildConfig.FLAVOR): String = listOf(
        "adb pair WATCH_IP:PAIRING_PORT",
        "adb connect WATCH_IP:PORT",
        "adb -s WATCH_IP:PORT install -r ${PiterfyUpdateLogic.watchAssetName(flavor)}",
    ).joinToString("\n")

    @JvmStatic
    fun show(context: Context) {
        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.watch_app_title)
            .setMessage(context.getString(if (PiterfyWatchUpdate.isAvailable()) R.string.watch_app_intro else R.string.watch_app_intro_no_update))
            .setNeutralButton(R.string.watch_app_first_install, null)
            .setNegativeButton(R.string.watch_app_close, null)
        if (PiterfyWatchUpdate.isAvailable()) builder.setPositiveButton(R.string.watch_app_update, null)
        val dialog = builder.create()
        val listener: (PiterfyWatchUpdateState) -> Unit = { render(context, dialog, it) }
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener { showFirstInstall(context) }
            // przycisk aktualizacji nie zamyka okna, żeby pokazać postęp
            dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.setOnClickListener { PiterfyWatchUpdate.start(context) }
            PiterfyWatchUpdate.addListener(listener)
            if (PiterfyWatchUpdate.state.kind != Kind.IDLE) render(context, dialog, PiterfyWatchUpdate.state)
        }
        dialog.show()
        // odpięcie widoku łapie i zamknięcie okna, i zniszczenie ekranu (np. obrót)
        dialog.window?.decorView?.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = PiterfyWatchUpdate.removeListener(listener)
        })
    }

    private fun render(context: Context, dialog: AlertDialog, state: PiterfyWatchUpdateState) {
        dialog.setMessage(
            when (state.kind) {
                Kind.IDLE -> context.getString(R.string.watch_app_intro)
                Kind.SEARCHING -> context.getString(R.string.watch_app_searching)
                Kind.NO_WATCH -> context.getString(R.string.watch_app_no_watch)
                Kind.WATCH_TOO_OLD -> context.getString(R.string.watch_app_too_old)
                Kind.UP_TO_DATE -> context.getString(R.string.watch_app_up_to_date, state.version)
                Kind.DOWNLOADING -> context.getString(R.string.watch_app_downloading, state.version, state.percent)
                Kind.SENDING -> context.getString(R.string.watch_app_sending, state.version)
                Kind.SENT -> context.getString(R.string.watch_app_sent, state.version)
                Kind.ERROR -> context.getString(R.string.watch_app_error, state.message)
            },
        )
        dialog.getButton(AlertDialog.BUTTON_POSITIVE)?.isEnabled = !state.busy
    }

    private fun showFirstInstall(context: Context) {
        val commands = commands()
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.watch_app_first_install)
            .setMessage(context.getString(R.string.watch_app_first_install_message, PiterfyUpdateLogic.watchAssetName(BuildConfig.FLAVOR), commands))
            .setPositiveButton(R.string.watch_app_copy) { _, _ ->
                context.getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("adb", commands))
                PiterfyFeedback.success(context, R.string.watch_app_copied)
            }
            .setNeutralButton(R.string.watch_app_open_releases) { _, _ ->
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            .setNegativeButton(R.string.watch_app_close, null)
            .show()
    }
}
