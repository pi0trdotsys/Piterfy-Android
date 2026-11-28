package com.eddyizm.tempus.util

import android.media.AudioDeviceInfo
import com.eddyizm.tempus.util.PiterfyContextPlan.Context
import com.eddyizm.tempus.util.PiterfyHomePlan.Part
import java.util.Calendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyContextPlanTest {
    private val monday = Calendar.MONDAY
    private val saturday = Calendar.SATURDAY
    private val sunday = Calendar.SUNDAY

    private fun ctx(hour: Int, weekday: Int = monday, headphones: Boolean = false, car: Boolean = false) =
        Context(hour, weekday, headphones, car)

    private val names = listOf("Happy Mix", "Dark Mix", "Poranek", "Skupienie", "Wieczór", "W drodze", "Polski Rap")

    private fun order(ctx: Context, enabled: Boolean = true) =
        PiterfyContextPlan.orderMixes(names, PiterfyHomePlan.part(ctx.hour), enabled, ctx).map { names[it] }

    // ── który miks wysuwamy ──

    @Test fun theCarWinsOverEverything() {
        assertEquals("W drodze", PiterfyContextPlan.featured(ctx(7, car = true)))
        assertEquals("W drodze", PiterfyContextPlan.featured(ctx(10, headphones = true, car = true)))
        assertEquals("W drodze", PiterfyContextPlan.featured(ctx(3, saturday, car = true)))
    }

    @Test fun focusNeedsHeadphonesAWorkdayAndWorkingHours() {
        assertEquals("Skupienie", PiterfyContextPlan.featured(ctx(9, headphones = true)))
        assertEquals("Skupienie", PiterfyContextPlan.featured(ctx(16, Calendar.FRIDAY, headphones = true)))
        assertNull(PiterfyContextPlan.featured(ctx(17, headphones = true)))            // 17 już poza 9–16: dzień, nic nie wysuwamy
        assertNull(PiterfyContextPlan.featured(ctx(13, headphones = false)))           // bez słuchawek
        assertNull(PiterfyContextPlan.featured(ctx(13, saturday, headphones = true)))  // weekend
        assertNull(PiterfyContextPlan.featured(ctx(13, sunday, headphones = true)))
    }

    @Test fun focusBeatsTheMorningBetweenNineAndTen() {
        assertEquals("Skupienie", PiterfyContextPlan.featured(ctx(10, headphones = true)))
        assertEquals("Poranek", PiterfyContextPlan.featured(ctx(8, headphones = true)))   // przed 9: jeszcze poranek
    }

    @Test fun morningAndEveningFollowTheTimeOfDay() {
        assertEquals("Poranek", PiterfyContextPlan.featured(ctx(5)))
        assertEquals("Poranek", PiterfyContextPlan.featured(ctx(10, saturday)))
        assertEquals("Wieczór", PiterfyContextPlan.featured(ctx(18)))
        assertEquals("Wieczór", PiterfyContextPlan.featured(ctx(22, sunday)))
        assertNull(PiterfyContextPlan.featured(ctx(11, saturday)))
        assertNull(PiterfyContextPlan.featured(ctx(14)))
        assertNull(PiterfyContextPlan.featured(ctx(23)))
        assertNull(PiterfyContextPlan.featured(ctx(2)))
    }

    @Test fun headphonesInTheMorningOrEveningOnlyFeatureTheMix() {
        assertEquals("Poranek", PiterfyContextPlan.featured(ctx(7, headphones = true)))
        assertEquals("Wieczór", PiterfyContextPlan.featured(ctx(20, headphones = true)))
        assertEquals("Wieczór", PiterfyContextPlan.featured(ctx(20, headphones = false)))   // te same wskazanie: słuchawki niczego nie włączają
    }

    @Test fun oddHoursAreNormalised() {
        assertEquals("Poranek", PiterfyContextPlan.featured(ctx(29)))   // 29 % 24 = 5
        assertNull(PiterfyContextPlan.featured(ctx(-1)))                // 23
    }

    // ── kolejność w rzędzie miksów ──

    @Test fun theFeaturedMixGoesFirstAndTheRestKeepTheirTimeOfDayOrder() {
        val night = order(ctx(2))
        assertEquals(PiterfyHomePlan.orderMixes(names, Part.NIGHT, true).map { names[it] }, night)   // nic nie wysunięto
        val evening = order(ctx(20))
        assertEquals("Wieczór", evening.first())
        assertEquals(names.toSet(), evening.toSet())
        val rest = PiterfyHomePlan.orderMixes(names, Part.EVENING, true).map { names[it] }.filter { it != "Wieczór" }
        assertEquals(rest, evening.drop(1))
    }

    @Test fun theCarFeaturesTheCommuteMix() {
        assertEquals("W drodze", order(ctx(15, car = true)).first())
    }

    @Test fun aMissingContextMixChangesNothing() {
        val plain = listOf("Happy Mix", "Dark Mix", "Polski Rap")
        val expected = PiterfyHomePlan.orderMixes(plain, Part.EVENING, true)
        assertEquals(expected, PiterfyContextPlan.orderMixes(plain, Part.EVENING, true, ctx(20)))
        assertEquals(expected, PiterfyContextPlan.orderMixes(plain, Part.EVENING, true, ctx(20, car = true)))
        assertEquals(emptyList<Int>(), PiterfyContextPlan.orderMixes(emptyList(), Part.DAY, true, ctx(7)))
    }

    @Test fun disabledSmartHomeKeepsTheOriginalOrder() {
        assertEquals(names.indices.toList(), PiterfyContextPlan.orderMixes(names, Part.EVENING, false, ctx(20, car = true)))
    }

    @Test fun namesMatchIgnoringCaseAndDiacritics() {
        assertTrue(PiterfyContextPlan.isNamed("wieczor", "Wieczór"))
        assertTrue(PiterfyContextPlan.isNamed("  W DRODZE ", "W drodze"))
        assertFalse(PiterfyContextPlan.isNamed("W drodze do domu", "W drodze"))
        assertFalse(PiterfyContextPlan.isNamed(null, "W drodze"))
        assertTrue(PiterfyContextPlan.isContextMix("Skupienie"))
        assertFalse(PiterfyContextPlan.isContextMix("Dark Mix"))
    }

    @Test fun commuteLookupFindsTheFirstMatchOrNull() {
        assertEquals(2, PiterfyContextPlan.findCommute(listOf("Odkrywaj", "Happy Mix", "W drodze", "W drodze")))
        assertNull(PiterfyContextPlan.findCommute(listOf("Odkrywaj", null)))
        assertNull(PiterfyContextPlan.findCommute(emptyList()))
    }

    // ── typy słuchawek ──

    @Test fun headphoneTypesMatchTheSystemConstants() {
        assertTrue(PiterfyContext.isHeadphoneType(AudioDeviceInfo.TYPE_WIRED_HEADSET, 24))
        assertTrue(PiterfyContext.isHeadphoneType(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, 24))
        assertTrue(PiterfyContext.isHeadphoneType(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 24))
        assertTrue(PiterfyContext.isHeadphoneType(AudioDeviceInfo.TYPE_USB_HEADSET, 24))
        assertFalse(PiterfyContext.isHeadphoneType(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, 34))
        assertFalse(PiterfyContext.isHeadphoneType(AudioDeviceInfo.TYPE_BLUETOOTH_SCO, 34))
    }

    @Test fun newerHeadphoneTypesNeedANewerSystem() {
        assertFalse(PiterfyContext.isHeadphoneType(AudioDeviceInfo.TYPE_HEARING_AID, 27))
        assertTrue(PiterfyContext.isHeadphoneType(AudioDeviceInfo.TYPE_HEARING_AID, 28))
        assertFalse(PiterfyContext.isHeadphoneType(26, 30))     // TYPE_BLE_HEADSET (API 31)
        assertTrue(PiterfyContext.isHeadphoneType(26, 31))
    }
}
