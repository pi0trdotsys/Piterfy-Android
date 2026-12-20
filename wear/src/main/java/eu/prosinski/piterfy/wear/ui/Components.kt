package eu.prosinski.piterfy.wear.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnScope
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import androidx.wear.compose.material3.SurfaceTransformation
import coil3.compose.AsyncImage
import eu.prosinski.piterfy.wear.R

/**
 * Wspólna lista ekranu: nagłówek, przewijanie obrotową koronką/ramką i przekształcenia dla okrągłych i kwadratowych
 * ekranów (TransformingLazyColumn). Wszystkie ekrany biblioteki przechodzą przez to jedno miejsce.
 */
@Composable
fun ScreenList(title: String?, content: TransformingLazyColumnScope.(spec: androidx.wear.compose.material3.lazy.TransformationSpec) -> Unit) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding) {
            if (title != null) {
                item { ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) } }
            }
            content(spec)
        }
    }
}

/** Jeden wiersz listy: tytuł, opcjonalny opis, ikona albo okładka. */
fun TransformingLazyColumnScope.listRow(
    spec: androidx.wear.compose.material3.lazy.TransformationSpec,
    label: String,
    secondary: String? = null,
    icon: Int? = null,
    coverUrl: String? = null,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    item {
        FilledTonalButton(
            onClick = onClick,
            onLongClick = onLongClick,
            modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
            transformation = SurfaceTransformation(spec),
            icon = when {
                coverUrl != null -> ({ Cover(coverUrl, 32) })
                icon != null -> ({ Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp)) })
                else -> null
            },
            secondaryLabel = secondary?.takeIf { it.isNotBlank() }?.let { text -> ({ Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis) }) },
        ) { Text(label, maxLines = 2, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
fun Cover(url: String?, sizeDp: Int, modifier: Modifier = Modifier) {
    if (url == null) {
        Box(modifier.size(sizeDp.dp).clip(RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_album), contentDescription = null)
        }
    } else {
        AsyncImage(
            model = url, contentDescription = null, contentScale = ContentScale.Crop,
            modifier = modifier.size(sizeDp.dp).clip(RoundedCornerShape(6.dp)),
        )
    }
}

fun TransformingLazyColumnScope.loadingRow() {
    item { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(modifier = Modifier.size(32.dp)) } }
}

fun TransformingLazyColumnScope.messageRow(text: String) {
    item { Text(text, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium) }
}

/** Stan wczytywania jako wiersze listy: kółko, błąd z przyciskiem „Ponów” albo dane. */
fun <T> TransformingLazyColumnScope.loadRows(
    spec: androidx.wear.compose.material3.lazy.TransformationSpec,
    state: LoadState<T>,
    retryLabel: String,
    errorText: (ErrorKind) -> String,
    onRetry: () -> Unit,
    emptyText: String? = null,
    isEmpty: (T) -> Boolean = { false },
    ready: TransformingLazyColumnScope.(T) -> Unit,
) {
    when (state) {
        LoadState.Loading -> loadingRow()
        is LoadState.Failed -> {
            messageRow(errorText(state.error))
            listRow(spec, retryLabel, onClick = onRetry)
        }
        is LoadState.Ready -> if (emptyText != null && isEmpty(state.data)) messageRow(emptyText) else ready(state.data)
    }
}

/** Teksty błędów wyliczone w kompozycji, żeby dało się ich użyć wewnątrz niekomponowalnych lambd listy. */
@Composable
fun rememberErrorTexts(): (ErrorKind) -> String {
    val auth = stringResource(ErrorKind.Auth.message)
    val offline = stringResource(ErrorKind.Offline.message)
    val server = stringResource(ErrorKind.Server.message)
    return { kind -> when (kind) { ErrorKind.Auth -> auth; ErrorKind.Offline -> offline; ErrorKind.Server -> server } }
}
