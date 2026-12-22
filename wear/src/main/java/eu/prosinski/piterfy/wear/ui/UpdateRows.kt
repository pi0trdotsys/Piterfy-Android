package eu.prosinski.piterfy.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.material3.lazy.TransformationSpec
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.graph

/**
 * Pozycja „Zainstaluj aktualizację”, gdy telefon przesłał nowszą wersję; komunikaty przez [rememberFeedback].
 * Zwraca funkcję dodającą pozycję do [ScreenList] (nic nie dodaje, gdy nie ma czego instalować).
 */
@Composable
fun rememberUpdateRow(): TransformingLazyColumnScope.(TransformationSpec) -> Unit {
    val context = LocalContext.current
    val updater = context.graph.updater
    val pending by updater.pending.collectAsState()
    val message by updater.message.collectAsState()
    val feedback = rememberFeedback()
    LaunchedEffect(Unit) { updater.refresh() }
    val messageText = message?.let { stringResource(it) }
    LaunchedEffect(messageText) { if (messageText != null) { feedback(messageText); updater.clearMessage() } }

    val title = stringResource(R.string.update_install)
    val allow = stringResource(R.string.update_allow)
    val noSettings = stringResource(R.string.update_allow_manually)
    return { spec ->
        pending?.let { version ->
            listRow(spec, title, secondary = version, icon = R.drawable.ic_download) {
                if (!updater.canInstall()) {
                    feedback(if (updater.openInstallPermission()) allow else noSettings)
                } else updater.install()
            }
        }
    }
}
