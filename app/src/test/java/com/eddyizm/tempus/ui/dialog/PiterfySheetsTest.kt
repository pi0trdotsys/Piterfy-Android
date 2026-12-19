package com.eddyizm.tempus.ui.dialog

import android.app.Dialog
import android.widget.FrameLayout
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import org.junit.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify

/** [PiterfySheets.expand] na atrapach: arkusz ma startować rozwinięty i nie wracać do stanu zwiniętego (w poziomie widać było tylko tytuł). */
class PiterfySheetsTest {
    @Test fun expandsTheSheetAndSkipsTheCollapsedState() {
        val sheet = mock<BottomSheetBehavior<FrameLayout>>()
        val dialog = mock<BottomSheetDialog> { on { behavior } doReturn sheet }

        PiterfySheets.expand(dialog)

        verify(sheet).skipCollapsed = true
        verify(sheet).state = BottomSheetBehavior.STATE_EXPANDED
    }

    @Test fun nullDialogDoesNothing() {
        PiterfySheets.expand(null)   // arkusz bez okna (np. po zniszczeniu widoku) nie może rzucić
    }

    @Test fun anotherKindOfDialogIsLeftAlone() {
        val plain = mock<Dialog>()
        PiterfySheets.expand(plain)
        verify(plain, never()).show()
    }

    @Test fun sheetWithoutBehaviorDoesNotThrow() {
        val dialog = mock<BottomSheetDialog>()   // behavior == null
        PiterfySheets.expand(dialog)
    }
}
