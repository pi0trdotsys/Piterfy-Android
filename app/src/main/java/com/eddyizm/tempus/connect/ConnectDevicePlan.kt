package com.eddyizm.tempus.connect

/** Piterfy: co pokazać w oknie urządzeń i kiedy przenoszenie odtwarzania jest skończone. Czysta logika (testy jednostkowe). */
object ConnectDevicePlan {
    data class Device(val id: String, val name: String, val kind: String, val output: String, val online: Boolean)
    enum class Status { READY, MOVING, WAITING, OFFLINE }
    data class Row(val device: Device, val here: Boolean, val status: Status) {
        val enabled: Boolean get() = status == Status.READY
    }

    /**
     * Urządzenia, na które można przenieść odtwarzanie: bez aktywnego (ma własny nagłówek), najpierw ten telefon, potem dostępne,
     * na końcu niedostępne. Po restarcie aplikacji serwer pamięta ją jeszcze chwilę jako osobne urządzenie o tej samej nazwie:
     * takiego duplikatu tego telefonu ([former] albo niedostępny o tej samej nazwie) nie pokazujemy. Gdy nikt nie gra, nagłówek mówi już
     * „Ten telefon”, więc jego wiersz jest tylko wtedy, gdy ma co wznowić ([resume]). W trakcie przenoszenia cel ma „Przenoszę…”, a reszta czeka.
     */
    @JvmStatic
    @JvmOverloads
    fun rows(devices: List<Device>, me: String, owner: String?, movingTo: String?, former: String = "", resume: Boolean = true): List<Row> = devices
        .filter { ConnectPolicy.canPlay(it.kind) && (it.id != owner || it.id == movingTo) }
        .filterNot { it.id != me && it.id == former }
        .filterNot { it.id == me && owner == null && !resume && movingTo != me }
        .filterNot { d -> !d.online && devices.any { it.id == me && d.id != me && it.name == d.name && it.kind == d.kind } }
        .map { d ->
            Row(d, d.id == me, when {
                d.id == movingTo -> Status.MOVING
                !d.online -> Status.OFFLINE
                movingTo != null -> Status.WAITING
                else -> Status.READY
            })
        }
        .sortedWith(compareBy<Row>({ !it.here }, { it.status == Status.OFFLINE }).thenBy { it.device.name.lowercase() })

    enum class Outcome { WAIT, DONE, FAILED }

    /**
     * Stan przenoszenia po odpowiedzi serwera. Dopóki polecenie nie poszło ([sent] = false) albo serwer czeka na pauzę poprzedniego
     * urządzenia ([pending]), nic nie wiadomo. Potem właścicielem jest cel (udało się) albo ktoś inny czy nikt (nie udało się).
     */
    @JvmStatic
    fun settle(target: String, sent: Boolean, owner: String?, pending: Boolean): Outcome = when {
        !sent || pending -> Outcome.WAIT
        owner == target -> Outcome.DONE
        else -> Outcome.FAILED
    }

    private const val VOLUME_STEP = 5

    /** Jeden krok przycisku głośności: do najbliższej wielokrotności 5%. */
    @JvmStatic
    fun nudge(percent: Int, direction: Int): Int {
        val next = if (direction > 0) (percent / VOLUME_STEP + 1) * VOLUME_STEP else (percent + VOLUME_STEP - 1) / VOLUME_STEP * VOLUME_STEP - VOLUME_STEP
        return next.coerceIn(0, 100)
    }
}
