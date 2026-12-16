package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyBackgroundHealth.Kind
import com.eddyizm.tempus.util.PiterfyBackgroundHealth.KillEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyBackgroundHealthTest {
    private val day = PiterfyBackgroundHealth.DAY_MS
    private val now = 100 * day
    private fun kill(daysAgo: Long, reason: Int = PiterfyBackgroundHealth.REASON_OTHER, playing: Boolean = false) =
        KillEvent(now - daysAgo * day, reason, playing)

    @Test fun classifiesEveryKnownReason() {
        val expected = mapOf(
            0 to Kind.UNKNOWN, 1 to Kind.NORMAL, 2 to Kind.SYSTEM_KILL, 3 to Kind.SYSTEM_KILL, 4 to Kind.FAULT, 5 to Kind.FAULT,
            6 to Kind.FAULT, 7 to Kind.FAULT, 8 to Kind.NORMAL, 9 to Kind.SYSTEM_KILL, 10 to Kind.NORMAL, 11 to Kind.NORMAL,
            12 to Kind.SYSTEM_KILL, 13 to Kind.SYSTEM_KILL, 14 to Kind.SYSTEM_KILL, 15 to Kind.NORMAL, 16 to Kind.NORMAL, 99 to Kind.UNKNOWN,
        )
        for ((reason, kind) in expected) assertEquals("powód $reason", kind, PiterfyBackgroundHealth.classify(reason))
    }

    @Test fun countsOnlySystemKillsFromTheLastWeek() {
        val events = listOf(
            kill(1), kill(6), kill(8),                                              // trzecie poza oknem
            kill(2, PiterfyBackgroundHealth.REASON_USER_REQUESTED),                  // zwykłe zamknięcie
            kill(2, PiterfyBackgroundHealth.REASON_CRASH),                           // awaria to nie ubicie przez system
        )
        assertEquals(2, PiterfyBackgroundHealth.systemKills(events, now))
    }

    @Test fun futureEventsAreIgnored() {
        assertEquals(0, PiterfyBackgroundHealth.systemKills(listOf(KillEvent(now + day, PiterfyBackgroundHealth.REASON_OTHER, false)), now))
    }

    @Test fun countsKillsWhilePlayingSeparately() {
        val events = listOf(kill(1, playing = true), kill(2), kill(3, PiterfyBackgroundHealth.REASON_EXIT_SELF, playing = true))
        assertEquals(1, PiterfyBackgroundHealth.killsWhilePlaying(events, now))
        assertEquals("dwa z trzech to ubicia (EXIT_SELF nie)", 2, PiterfyBackgroundHealth.systemKills(events, now))
    }

    @Test fun hintNeedsTwoKillsInAWeek() {
        assertFalse(PiterfyBackgroundHealth.shouldHint(listOf(kill(1)), now, 0, false, false))
        assertTrue(PiterfyBackgroundHealth.shouldHint(listOf(kill(1), kill(3)), now, 0, false, false))
        assertFalse("starsze niż tydzień się nie liczą", PiterfyBackgroundHealth.shouldHint(listOf(kill(1), kill(9)), now, 0, false, false))
    }

    @Test fun hintIsShownAtMostEveryTwoWeeks() {
        val events = listOf(kill(1), kill(2))
        assertFalse(PiterfyBackgroundHealth.shouldHint(events, now, now - 13 * day, false, false))
        assertTrue(PiterfyBackgroundHealth.shouldHint(events, now, now - 14 * day, false, false))
    }

    @Test fun hintOnlyWhenThereIsSomethingToChange() {
        val events = listOf(kill(1), kill(2))
        assertFalse("już bez optymalizacji baterii i bez Autostartu: nie ma co radzić", PiterfyBackgroundHealth.shouldHint(events, now, 0, true, false))
        assertTrue("Xiaomi ma jeszcze Autostart", PiterfyBackgroundHealth.shouldHint(events, now, 0, true, true))
    }

    @Test fun mergeSkipsKnownSortsAndTrims() {
        val old = listOf(kill(5), kill(3))
        val merged = PiterfyBackgroundHealth.merge(old, listOf(kill(3), kill(1), kill(2)), flagWasPlaying = false)
        assertEquals(listOf(1L, 2L, 3L, 5L), merged.map { (now - it.at) / day })
        val many = (1..30L).map { kill(it) }
        assertEquals(PiterfyBackgroundHealth.MAX_EVENTS, PiterfyBackgroundHealth.merge(emptyList(), many, false).size)
        assertEquals("zostają najnowsze", 1L, (now - PiterfyBackgroundHealth.merge(emptyList(), many, false).first().at) / day)
    }

    @Test fun playingFlagMarksOnlyTheNewestNewEvent() {
        val merged = PiterfyBackgroundHealth.merge(emptyList(), listOf(kill(1), kill(2)), flagWasPlaying = true)
        assertEquals(listOf(true, false), merged.map { it.wasPlaying })
        assertEquals(listOf(false, false), PiterfyBackgroundHealth.merge(emptyList(), listOf(kill(1), kill(2)), false).map { it.wasPlaying })
    }

    @Test fun playingFlagDoesNotChangeAlreadyKnownEvents() {
        val old = listOf(kill(1))
        assertEquals(old, PiterfyBackgroundHealth.merge(old, listOf(kill(1)), flagWasPlaying = true))
    }

    @Test fun encodeDecodeRoundTripAndBrokenLines() {
        val events = listOf(kill(1, playing = true), kill(2, PiterfyBackgroundHealth.REASON_LOW_MEMORY))
        assertEquals(events, PiterfyBackgroundHealth.decode(PiterfyBackgroundHealth.encode(events)))
        assertEquals(emptyList<KillEvent>(), PiterfyBackgroundHealth.decode(null))
        assertEquals(1, PiterfyBackgroundHealth.decode("zły wiersz\n12|13|1\n12|x|0\n||").size)
    }

    @Test fun recognisesXiaomiFamily() {
        assertTrue(PiterfyBackgroundHealth.isXiaomiFamily("Xiaomi", "Xiaomi"))
        assertTrue(PiterfyBackgroundHealth.isXiaomiFamily("Xiaomi", "POCO"))
        assertTrue(PiterfyBackgroundHealth.isXiaomiFamily(null, "redmi"))
        assertFalse(PiterfyBackgroundHealth.isXiaomiFamily("samsung", "samsung"))
        assertFalse(PiterfyBackgroundHealth.isXiaomiFamily(null, null))
    }

    @Test fun summaryHasNoKillsKind() {
        val s = PiterfyBackgroundHealth.summary(emptyList(), now)
        assertEquals(PiterfyBackgroundHealth.SummaryKind.NONE, s.kind)
        assertEquals(0, s.kills)
        assertFalse(s.warrantsAdvice)
    }

    @Test fun summaryCountsOnlySystemKillsInTheWindow() {
        val s = PiterfyBackgroundHealth.summary(
            listOf(kill(1), kill(3), kill(9), kill(2, PiterfyBackgroundHealth.REASON_USER_REQUESTED), kill(2, PiterfyBackgroundHealth.REASON_CRASH)), now)
        assertEquals(PiterfyBackgroundHealth.SummaryKind.IDLE_ONLY, s.kind)   // dziewiąty dzień i zwykłe zakończenia nie liczą się
        assertEquals(2, s.kills)
        assertEquals(0, s.whilePlaying)
        assertFalse("bez ubicia w trakcie muzyki nie dajemy rady o baterii", s.warrantsAdvice)
    }

    @Test fun summaryDistinguishesSomeAndAllWhilePlaying() {
        val some = PiterfyBackgroundHealth.summary(listOf(kill(1, playing = true), kill(2), kill(3)), now)
        assertEquals(PiterfyBackgroundHealth.SummaryKind.SOME_PLAYING, some.kind)
        assertEquals(3, some.kills); assertEquals(1, some.whilePlaying)
        assertTrue(some.warrantsAdvice)
        val all = PiterfyBackgroundHealth.summary(listOf(kill(1, playing = true), kill(2, playing = true)), now)
        assertEquals(PiterfyBackgroundHealth.SummaryKind.ALL_PLAYING, all.kind)
        assertEquals(2, all.kills); assertEquals(2, all.whilePlaying)
        assertTrue(all.warrantsAdvice)
    }

    @Test fun singleKillWhilePlayingIsAllPlayingNotSome() {
        // „1 razy, w tym 1 raz” byłoby błędem językowym: jedno zamknięcie w trakcie muzyki to wariant „wszystkie”
        val s = PiterfyBackgroundHealth.summary(listOf(kill(1, playing = true)), now)
        assertEquals(PiterfyBackgroundHealth.SummaryKind.ALL_PLAYING, s.kind)
        assertEquals(1, s.kills)
    }

    @Test fun summaryNeverReportsMorePlayingThanKills() {
        // zabicie w trakcie muzyki spoza okna nie może zawyżyć liczby „w tym”
        val s = PiterfyBackgroundHealth.summary(listOf(kill(1), kill(2, playing = true)), now)
        assertTrue(s.whilePlaying <= s.kills)
    }

    @Test fun recentSeparatesNormalExitsAndKeepsNewestFirst() {
        val normal = kill(1, PiterfyBackgroundHealth.REASON_EXIT_SELF)
        val events = listOf(kill(5), kill(2), normal, kill(4), kill(3, PiterfyBackgroundHealth.REASON_CRASH), kill(6), kill(7))
        val (stops, normals) = PiterfyBackgroundHealth.recent(events, max = 5)
        assertEquals(5, stops.size)
        assertEquals(listOf(normal), normals)
        assertTrue("najnowsze pierwsze", stops.zipWithNext().all { (a, b) -> a.at >= b.at })
        assertTrue("zwykłe zakończenia nie trafiają na listę zatrzymań", stops.none { PiterfyBackgroundHealth.classify(it.reason) == Kind.NORMAL })
    }
}
