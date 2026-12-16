package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyWindowPlan.Tab
import com.eddyizm.tempus.util.PiterfyWindowPlan.WidthClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyWindowPlanTest {
    @Test fun widthClassesFollowMaterialBreakpoints() {
        assertEquals(WidthClass.COMPACT, PiterfyWindowPlan.widthClass(411))
        assertEquals(WidthClass.COMPACT, PiterfyWindowPlan.widthClass(599))
        assertEquals(WidthClass.MEDIUM, PiterfyWindowPlan.widthClass(600))
        assertEquals(WidthClass.MEDIUM, PiterfyWindowPlan.widthClass(839))
        assertEquals(WidthClass.EXPANDED, PiterfyWindowPlan.widthClass(840))
    }

    @Test fun phoneInPortraitKeepsOnePane() {
        assertFalse(PiterfyWindowPlan.layoutFor(411, 891).split)
        assertFalse(PiterfyWindowPlan.layoutFor(360, 780).split)
    }

    @Test fun phoneInLandscapeKeepsTheLandscapeLayoutBecauseItIsTooShort() {
        // 800 x 360 dp: szerokie okno, ale lewy panel (okładka nad sterowaniem) nie ma wysokości
        assertFalse(PiterfyWindowPlan.layoutFor(800, 360).split)
        assertFalse(PiterfyWindowPlan.layoutFor(915, 412).split)
        assertFalse(PiterfyWindowPlan.layoutFor(900, 479).split)
    }

    @Test fun tabletsAndUnfoldedFoldablesSplit() {
        assertTrue(PiterfyWindowPlan.layoutFor(800, 1280).split)    // tablet 10" w pionie
        assertTrue(PiterfyWindowPlan.layoutFor(1280, 800).split)    // tablet w poziomie
        assertTrue(PiterfyWindowPlan.layoutFor(600, 480).split)     // dokładnie na progach
        assertTrue(PiterfyWindowPlan.layoutFor(673, 841).split)     // składany, rozłożony
        assertFalse(PiterfyWindowPlan.layoutFor(599, 1000).split)
        assertFalse(PiterfyWindowPlan.layoutFor(700, 479).split)
    }

    @Test fun televisionAndTheSettingNeverSplit() {
        assertFalse(PiterfyWindowPlan.layoutFor(1280, 720, television = true).split)
        assertFalse(PiterfyWindowPlan.layoutFor(1280, 800, enabled = false).split)
    }

    @Test fun veryWideWindowsGiveMoreRoomToTheSidePanel() {
        assertEquals(0.5f, PiterfyWindowPlan.layoutFor(800, 1280).leftFraction, 0f)
        assertEquals(0.42f, PiterfyWindowPlan.layoutFor(1280, 800).leftFraction, 0f)
    }

    @Test fun leftWidthIsTheWholeWindowWithoutSplitAndAFractionWithIt() {
        val one = PiterfyWindowPlan.layoutFor(411, 891)
        assertEquals(1080, PiterfyWindowPlan.leftWidthPx(1080, one))
        val two = PiterfyWindowPlan.layoutFor(800, 1280)
        assertEquals(1000, PiterfyWindowPlan.leftWidthPx(2000, two))
        val wide = PiterfyWindowPlan.layoutFor(1280, 800)
        assertEquals(840, PiterfyWindowPlan.leftWidthPx(2000, wide))
        assertEquals(1, PiterfyWindowPlan.leftWidthPx(1, two))     // zdegenerowane okno nie daje szerokości 0
    }

    @Test fun rememberedTabWinsOverTheDefault() {
        assertEquals(Tab.QUEUE, PiterfyWindowPlan.initialTab(Tab.QUEUE, podcast = true, hasText = true))
        assertEquals(Tab.TEXT, PiterfyWindowPlan.initialTab(Tab.TEXT, podcast = false, hasText = false))
    }

    @Test fun defaultTabIsTextOnlyForAPodcastWithATranscript() {
        assertEquals(Tab.TEXT, PiterfyWindowPlan.initialTab(null, podcast = true, hasText = true))
        assertEquals(Tab.QUEUE, PiterfyWindowPlan.initialTab(null, podcast = true, hasText = false))
        assertEquals(Tab.QUEUE, PiterfyWindowPlan.initialTab(null, podcast = false, hasText = true))
    }

    @Test fun tabsSurviveEncodingForTheViewModel() {
        for (tab in Tab.values()) assertEquals(tab, PiterfyWindowPlan.decode(PiterfyWindowPlan.encode(tab)))
        assertEquals(-1, PiterfyWindowPlan.encode(null))
        assertNull(PiterfyWindowPlan.decode(-1))
        assertNull(PiterfyWindowPlan.decode(99))
    }

    @Test fun textButtonTogglesBetweenTheTwoTabs() {
        assertEquals(Tab.TEXT, PiterfyWindowPlan.toggled(Tab.QUEUE))
        assertEquals(Tab.QUEUE, PiterfyWindowPlan.toggled(Tab.TEXT))
        assertEquals(Tab.TEXT, PiterfyWindowPlan.toggled(null))
    }

    @Test fun reselectingTheSameTabDoesNotRebuildIt() {
        assertFalse(PiterfyWindowPlan.needsSwitch(Tab.QUEUE, Tab.QUEUE))
        assertTrue(PiterfyWindowPlan.needsSwitch(Tab.QUEUE, Tab.TEXT))
        assertTrue(PiterfyWindowPlan.needsSwitch(null, Tab.QUEUE))
    }
}

class PiterfySheetPlanTest {
    @Test fun thresholdIsCrossedInBothDirectionsOnce() {
        assertTrue(PiterfySheetPlan.crossedThreshold(0.4f, 0.55f))
        assertTrue(PiterfySheetPlan.crossedThreshold(0.6f, 0.45f))
        assertTrue(PiterfySheetPlan.crossedThreshold(0.49f, 0.5f))           // dokładnie na progu liczy się jako przekroczenie w górę
        assertFalse(PiterfySheetPlan.crossedThreshold(0.5f, 0.6f))           // już po progu
        assertFalse(PiterfySheetPlan.crossedThreshold(0.1f, 0.3f))
        assertFalse(PiterfySheetPlan.crossedThreshold(0.7f, 0.9f))
    }

    @Test fun firstSampleAndNegativeOffsetsAreIgnored() {
        assertFalse(PiterfySheetPlan.crossedThreshold(-1f, 0.7f))
        assertFalse(PiterfySheetPlan.crossedThreshold(0.7f, -0.05f))        // panel schowany poniżej zwiniętego
    }

    @Test fun settleIsConfirmedOnlyAfterTheUserMovedIt() {
        assertTrue(PiterfySheetPlan.settledByUser(wasMoving = true, expanded = true, collapsed = false))
        assertTrue(PiterfySheetPlan.settledByUser(wasMoving = true, expanded = false, collapsed = true))
        assertFalse(PiterfySheetPlan.settledByUser(wasMoving = false, expanded = true, collapsed = false))   // przywrócony po starcie
        assertFalse(PiterfySheetPlan.settledByUser(wasMoving = true, expanded = false, collapsed = false))   // ukryty
    }

    @Test fun contentIsNotClippedWithoutVisibleNavigation() {
        assertEquals(2000, PiterfySheetPlan.contentClipBottom(2000, 150, null))
    }

    @Test fun collapsedContentEndsWhereTheNavigationStarts() {
        // zwinięty panel: nagłówek 150 px, nawigacja zaczyna się równo pod nim, więc pod nią nie ma nic z pełnego odtwarzacza
        assertEquals(150, PiterfySheetPlan.contentClipBottom(2000, 150, 150f))
        // nawigacja wyżej niż nagłówek: nagłówek nigdy nie jest przycinany
        assertEquals(150, PiterfySheetPlan.contentClipBottom(2000, 150, 40f))
        assertEquals(150, PiterfySheetPlan.contentClipBottom(2000, 150, -30f))
    }

    @Test fun expandedOrDraggedPanelShowsEverythingAboveTheNavigation() {
        assertEquals(900, PiterfySheetPlan.contentClipBottom(2000, 150, 900f))
        assertEquals(2000, PiterfySheetPlan.contentClipBottom(2000, 150, 2000f))    // nawigacja wyjechała poza panel
        assertEquals(2000, PiterfySheetPlan.contentClipBottom(2000, 150, 3500f))    // panel schowany albo nawigacja pod ekranem
    }

    @Test fun clipNeverFailsOnDegenerateSizes() {
        assertEquals(0, PiterfySheetPlan.contentClipBottom(0, 150, 10f))            // jeszcze bez układu
        assertEquals(100, PiterfySheetPlan.contentClipBottom(100, 150, 20f))        // nagłówek wyższy niż zawartość
    }
}
