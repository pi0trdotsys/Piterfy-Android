package eu.prosinski.piterfy.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import eu.prosinski.piterfy.wear.R
import eu.prosinski.piterfy.wear.data.Account
import eu.prosinski.piterfy.wear.graph
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Logowanie wpisywane na zegarku: adres serwera, użytkownik, hasło (system podaje klawiaturę, głos lub pismo ręczne). */
@Composable
fun LoginScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<ErrorKind?>(null) }
    var invalid by remember { mutableStateOf(false) }

    val askServer = rememberTextInput(stringResource(R.string.login_server)) { server = it; invalid = false }
    val askUser = rememberTextInput(stringResource(R.string.login_user)) { user = it }
    val askPassword = rememberTextInput(stringResource(R.string.login_password)) { password = it }
    val errors = rememberErrorTexts()
    val invalidText = stringResource(R.string.login_invalid_server)
    val serverLabel = stringResource(R.string.login_server)
    val userLabel = stringResource(R.string.login_user)
    val passwordLabel = stringResource(R.string.login_password)
    val notSet = stringResource(R.string.login_not_set)
    val signIn = stringResource(R.string.login_sign_in)
    val signingIn = stringResource(R.string.login_signing_in)

    val offer by context.graph.offer.collectAsState()
    LaunchedEffect(Unit) { context.graph.refreshOffer() }
    val offerTitle = stringResource(R.string.offer_title)
    val offerNeedsPassword = stringResource(R.string.offer_needs_password)
    val offerDismiss = stringResource(R.string.offer_dismiss)

    val updateRow = rememberUpdateRow()

    ScreenList(stringResource(R.string.login_title)) { spec ->
        updateRow(spec)
        offer?.let { o ->
            val label = "${o.user} · ${o.server.substringAfter("://")}"
            listRow(spec, offerTitle, secondary = if (o.needsPassword) "$label · $offerNeedsPassword" else label, icon = R.drawable.ic_cast) {
                if (busy) return@listRow
                if (o.needsPassword) {
                    // telefon nie przekazał hasła: wypełniamy adres i użytkownika, hasło wpisuje się na zegarku
                    server = o.server; user = o.user; invalid = false
                    context.graph.dismissOffer()
                    return@listRow
                }
                busy = true; error = null
                scope.launch {
                    try {
                        context.graph.acceptOffer(o)
                        onDone()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = ErrorKind.of(e)
                    }
                    busy = false
                }
            }
            listRow(spec, offerDismiss, icon = R.drawable.ic_delete) { context.graph.dismissOffer() }
        }
        listRow(spec, serverLabel, secondary = server.ifEmpty { notSet }, icon = R.drawable.ic_home, onClick = askServer)
        listRow(spec, userLabel, secondary = user.ifEmpty { notSet }, icon = R.drawable.ic_person, onClick = askUser)
        listRow(spec, passwordLabel, secondary = if (password.isEmpty()) notSet else "••••••••", icon = R.drawable.ic_settings, onClick = askPassword)
        error?.let { messageRow(errors(it)) }
        if (invalid) messageRow(invalidText)
        listRow(spec, if (busy) signingIn else signIn, icon = R.drawable.ic_check) {
            if (busy) return@listRow
            val normalized = Account.normalizeServer(server)
            if (normalized == null || user.isBlank() || password.isEmpty()) { invalid = true; return@listRow }
            invalid = false; busy = true; error = null
            scope.launch {
                try {
                    context.graph.signIn(normalized, user, password)
                    onDone()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = ErrorKind.of(e)
                }
                busy = false
            }
        }
    }
}
