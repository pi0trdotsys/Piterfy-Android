package com.eddyizm.tempus.util

/**
 * Piterfy: stały napis „Odtwarzane na: …” (mini odtwarzacz, pełny odtwarzacz, okno urządzeń). Czysta logika bez Androida: co napisać
 * i jaką ikonę dać, gdy gra ten telefon, słuchawki, Chromecast, inne urządzenie Connect albo gdy odtwarzanie właśnie się przenosi.
 * Zasada: napis jest ZAWSZE (nigdy pusty) i mówi, skąd leci dźwięk, a nie czym się steruje. Teksty: `PiterfyOutputUi`.
 */
object PiterfyOutputLine {
    enum class State { LOCAL, CAST, REMOTE_PLAYING, REMOTE_PAUSED, CONNECTING, MOVING }
    enum class Device { PHONE, HEADPHONES, SPEAKER, COMPUTER, WATCH }

    data class Line(val state: State, val device: Device, val name: String) {
        /** Dźwięk leci poza telefonem i jego słuchawkami (albo zaraz tam będzie): przycisk urządzeń ma wyglądać na włączony. */
        val elsewhere: Boolean get() = state != State.LOCAL
    }

    /** Inne urządzenie: [kind] ze stanu Connect (`web`, `wear`, `android`) albo pusty dla urządzenia w sieci LAN. */
    data class Remote(val name: String, val kind: String, val playing: Boolean, val connected: Boolean)

    /** Przedrostek z PiterfyOutputMonitor: w krótkim napisie ważna jest nazwa słuchawek, a nie to, że są na Bluetooth. */
    private const val BLUETOOTH = "Bluetooth · "

    /** Pierwszeństwo: przenoszenie → inne urządzenie → Chromecast → ten telefon i jego wyjście ([local], np. „Bluetooth · WH-1000XM4”). */
    @JvmStatic
    fun plan(moving: Remote?, remote: Remote?, cast: String?, local: String, phone: String): Line = when {
        moving != null -> Line(State.MOVING, device(moving.kind, moving.name, phone), moving.name.ifBlank { phone })
        remote != null -> Line(
            when { !remote.connected -> State.CONNECTING; remote.playing -> State.REMOTE_PLAYING; else -> State.REMOTE_PAUSED },
            device(remote.kind, remote.name, phone), remote.name.ifBlank { "Piterfy" },
        )
        !cast.isNullOrBlank() -> Line(State.CAST, Device.SPEAKER, cast)
        else -> {
            val name = local.removePrefix(BLUETOOTH).trim().ifEmpty { phone }
            Line(State.LOCAL, if (name == phone) Device.PHONE else Device.HEADPHONES, name)
        }
    }

    @JvmStatic
    fun device(kind: String, name: String, phone: String): Device = when {
        kind == "web" -> Device.COMPUTER
        kind == "wear" -> Device.WATCH
        kind == "android" || name == phone -> Device.PHONE
        else -> Device.SPEAKER
    }
}
