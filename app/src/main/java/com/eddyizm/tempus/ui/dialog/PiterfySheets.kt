package com.eddyizm.tempus.ui.dialog

import android.app.Dialog
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/**
 * Piterfy: wspólne zachowanie arkuszy od dołu. Domyślnie Material startuje arkusz zwinięty do ~9/16 szerokości okna; w poziomie
 * to jest prawie cała wysokość, więc na telefonie widać było tylko tytuł arkusza, a resztę zasłaniała dolna krawędź ekranu.
 * Arkusz z listą ma być od razu rozwinięty i nie wracać do stanu zwiniętego (zamyka go przeciągnięcie w dół albo „wstecz”).
 */
object PiterfySheets {
    /** Rozwija arkusz i wyłącza stan zwinięty. Dla okna innego niż arkusz (albo braku okna) nic nie robi. */
    @JvmStatic
    fun expand(dialog: Dialog?) {
        val behavior = (dialog as? BottomSheetDialog)?.behavior ?: return
        behavior.skipCollapsed = true
        behavior.state = BottomSheetBehavior.STATE_EXPANDED
    }
}
