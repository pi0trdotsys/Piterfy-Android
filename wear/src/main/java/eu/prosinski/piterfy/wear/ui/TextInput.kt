package eu.prosinski.piterfy.wear.ui

import android.app.RemoteInput
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberUpdatedState
import androidx.wear.input.RemoteInputIntentHelper

/**
 * Wpisywanie tekstu na zegarku przez systemowy ekran Wear OS (klawiatura, głos, pisanie ręczne).
 * Zwraca funkcję otwierającą ekran; wynik trafia do [onResult].
 */
@Composable
fun rememberTextInput(label: String, onResult: (String) -> Unit): () -> Unit {
    val latest = rememberUpdatedState(onResult)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data ?: return@rememberLauncherForActivityResult
        RemoteInput.getResultsFromIntent(data)?.getCharSequence(KEY)?.toString()?.let { latest.value(it) }
    }
    return {
        val intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
        RemoteInputIntentHelper.putRemoteInputsExtra(intent, listOf(RemoteInput.Builder(KEY).setLabel(label).build()))
        launcher.launch(intent)
    }
}

private const val KEY = "piterfy_text"
