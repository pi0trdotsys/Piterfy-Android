package com.eddyizm.tempus.util

/**
 * Piterfy: czy samochód (Android Auto / głowica z Androidem) jest teraz połączony z sesją odtwarzania. Ustawia to usługa
 * odtwarzania (wariant tempus, gdzie jest Android Auto), a czyta ekran główny, żeby wysunąć miks „W drodze”
 * ([PiterfyContextPlan]). W wariancie bez Android Auto zostaje false.
 */
object PiterfyAutoState {
    @Volatile
    @JvmField
    var connected: Boolean = false
}
