package eu.prosinski.piterfy.wear.remote

import kotlin.math.abs

/** To, co gra na zegarku, w postaci czystych danych. */
data class LocalPlayback(
    val ids: List<String> = emptyList(),
    val index: Int = 0,
    val positionMs: Long = 0,
    /** Czy odtwarzacz ma grać (także podczas buforowania). */
    val playing: Boolean = false,
    val shuffle: Boolean = false,
    val repeat: Int = 0,
    val volume: Double = 1.0,
    /** Kolejka z biblioteki (bez radia i mieszania rodzajów), do 500 pozycji. */
    val shareable: Boolean = false,
)

/** Co zegarek ma zrobić po odczycie stanu z serwera. */
data class Plan(
    val pause: Boolean = false,
    /** Ustaw lokalny odtwarzacz tak jak [ConnectState]. */
    val apply: Boolean = false,
    /** Sesja przyszła z innego urządzenia: przejmij także pozycję. */
    val moved: Boolean = false,
    /** Po ponownym uruchomieniu aplikacji nie zaczynaj grać sam z siebie. */
    val startPaused: Boolean = false,
    /** Poproś o przeniesienie sesji na zegarek (użytkownik włączył tu odtwarzanie). */
    val takeOver: Boolean = false,
    /** Nikt nie jest aktywny, a zegarek gra: zostań aktywnym urządzeniem. */
    val adopt: Boolean = false,
    /** Ustaw odtwarzacz i graj, choć sesja stała na pauzie (▶ przejęło ją na zegarek). */
    val play: Boolean = false,
    /** Zegarek zaczął grać coś, czego nie da się współdzielić (radio): uciszyć aktywne urządzenie. */
    val pauseOther: Boolean = false,
)

/** Czy wybór muzyki na zegarku ma trafić na inne, grające właśnie urządzenie. */
fun playsElsewhere(state: ConnectState?, me: String): Boolean =
    state != null && state.hasOwner && state.owner != me && state.playing && !state.pending

/** Sesja mieści 500 pozycji: z dłuższej listy bierzemy okno zaczynające się od wybranej. */
fun <T> remoteQueue(items: List<T>, index: Int, limit: Int = 500): Pair<List<T>, Int> {
    val at = index.coerceIn(0, (items.size - 1).coerceAtLeast(0))
    return if (items.size <= limit) items to at else items.drop(at).take(limit) to 0
}

/**
 * Zasady wspólnego odtwarzania na zegarku, jak w Spotify: gra jedno urządzenie, włączenie muzyki na zegarku przejmuje
 * sesję, a przejęcie przez inne urządzenie go wycisza. Bez Androida i sieci (testy jednostkowe).
 */
class ConnectPlanner(private val me: String) {
    /** Wersja stanu, którą odtwarzacz już odzwierciedla; serwer przyjmuje raport tylko dla bieżącej. */
    var applied = ""
        private set
    var stopAck = ""
        private set
    private var wasPlaying = false
    private var takingOver = false
    private var resumeShared = false
    private var passive: Pair<List<String>, Int>? = null
    private var previousOwner = ""
    private var previousPlaying = false
    private var first = true

    /** Przerwa w odpytywaniu (zegarek nic nie gra i jest wygaszony): następne włączenie to nowy start. */
    fun idle() { wasPlaying = false }

    /** Użytkownik wybrał muzykę na zegarku: ma zagrać ona, a nie wspólna kolejka. */
    fun chosen() { passive = null }

    /** [reported] to raport wysłany w zapytaniu, na które przyszło [state] (albo null). */
    fun plan(state: ConnectState, local: LocalPlayback, reported: LocalPlayback?): Plan {
        val started = local.playing && !wasPlaying
        wasPlaying = local.playing
        val restarted = first
        first = false
        val before = previousOwner
        previousOwner = state.owner
        val otherStarted = !restarted && state.playing && (before != state.owner || !previousPlaying)
        previousPlaying = state.playing
        val unshareable = local.ids.isNotEmpty() && !local.shareable

        if (state.pendingFrom == me) {
            stopAck = state.pendingId
            applied = state.version
            takingOver = false
            return Plan(pause = true)
        }
        stopAck = ""

        if (state.owner == me) {
            if (takingOver) {
                takingOver = false
                // samo ▶: wznawiamy wspólne miejsce, jak w Spotify
                if (resumeShared && state.items.isNotEmpty()) return Plan(apply = true, moved = true, play = true)
                // wybrano coś nowego: następny raport zastąpi tym sesję
                applied = state.version
                return Plan()
            }
            if (applied == state.version) return Plan()
            if (unshareable && local.playing && before == me) {
                // gra radio: sesji nie nadpisujemy nim, ale pauza z innego urządzenia działa
                applied = state.version
                return Plan(pause = !state.playing)
            }
            if (reported != null && matches(state, reported)) {
                applied = state.version
                return Plan()
            }
            return Plan(apply = true, moved = before.isNotEmpty() && before != me, startPaused = restarted)
        }

        applied = state.version
        if (!local.playing && !takingOver) passive = local.ids to local.index
        if (takingOver) {
            if (!local.playing || (state.pending && state.pendingTo != me)) takingOver = false
            else return if (state.pending) Plan() else Plan(takeOver = true)
        }
        if (!local.playing || local.ids.isEmpty()) return Plan()
        if (unshareable) {
            if (state.owner.isEmpty()) return Plan()
            if (started) return Plan(pauseOther = state.playing)
            return Plan(pause = otherStarted)
        }
        if (state.owner.isEmpty()) return Plan(adopt = !state.pending)
        if (started) {
            resumeShared = passive == (local.ids to local.index)
            takingOver = true
            return Plan(takeOver = true)
        }
        return Plan(pause = true)
    }

    /** Odtwarzacz przyjął stan w tej wersji. */
    fun confirm(version: String) { applied = version }

    private fun matches(state: ConnectState, local: LocalPlayback): Boolean =
        state.items.map { it.id } == local.ids && state.index == local.index && state.playing == local.playing &&
            state.repeat == local.repeat && state.shuffle == local.shuffle && abs(state.volume - local.volume) < 0.01 &&
            abs(state.positionMs - local.positionMs) < 3500
}
