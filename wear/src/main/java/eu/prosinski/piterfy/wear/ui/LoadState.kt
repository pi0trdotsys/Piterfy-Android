package eu.prosinski.piterfy.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.data.SubsonicException
import kotlinx.coroutines.CancellationException
import java.io.IOException

/** Stan wczytywania listy z serwera. */
sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data class Ready<T>(val data: T) : LoadState<T>
    data class Failed(val error: ErrorKind) : LoadState<Nothing>
}

/** Rodzaj błędu pokazywany użytkownikowi (nigdy surowy komunikat wyjątku). */
enum class ErrorKind(val message: Int) {
    Auth(R.string.error_auth), Offline(R.string.error_offline), Server(R.string.error_server);

    companion object {
        fun of(t: Throwable): ErrorKind = when {
            t is SubsonicException && t.isAuth -> Auth
            t is SubsonicException && t.code == 0 -> Server
            t is SubsonicException -> Server
            t is IOException -> Offline
            else -> Server
        }
    }
}

class Loader<T>(val state: State<LoadState<T>>, val reload: () -> Unit)

/** Wczytuje dane w korutynie powiązanej z ekranem; [reload] ponawia po błędzie. [key] zmienia się = wczytaj od nowa. */
@Composable
fun <T> rememberLoader(key: Any? = Unit, block: suspend () -> T): Loader<T> {
    var attempt by remember { mutableIntStateOf(0) }
    val state = produceState<LoadState<T>>(LoadState.Loading, key, attempt) {
        value = LoadState.Loading
        value = try {
            LoadState.Ready(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LoadState.Failed(ErrorKind.of(e))
        }
    }
    return remember(state) { Loader(state) { attempt++ } }
}
