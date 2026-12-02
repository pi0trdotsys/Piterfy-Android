package com.eddyizm.tempus.util

import com.eddyizm.tempus.util.PiterfyNotifyModel.Group
import com.eddyizm.tempus.util.PiterfyNotifyModel.Item
import com.eddyizm.tempus.util.PiterfyNotifyModel.Target
import com.eddyizm.tempus.util.PiterfyNotifyPlan.Notice
import com.eddyizm.tempus.util.PiterfyNotifyPlan.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyNotifyPlanTest {
    private val offset = 0L                                  // strefa UTC: minuta doby = minuta zegara
    private val day = 86_400_000L

    /** Chwila o godzinie [h]:[m] w dniu o numerze [d] (UTC). */
    private fun at(d: Int, h: Int, m: Int = 0) = d * day + h * 3_600_000L + m * 60_000L

    private fun item(id: String, group: Group = Group.EPISODE, atSec: Long = 100, target: Target? = Target("episode", "x")) =
        Item(id, group, "Tytuł $id", "Tekst", atSec, target)

    private fun plan(fresh: List<Item>, state: State = State(), nowMs: Long = at(20, 12), config: PiterfyNotifyPlan.Config = PiterfyNotifyPlan.Config()) =
        PiterfyNotifyPlan.plan(fresh, state, nowMs, offset, config)

    // ── okno odpytywania ──

    @Test fun firstRunAsksOnlyForTheLastSixHours() {
        assertEquals(1_000_000L - 6 * 3600, PiterfyNotifyPlan.sinceFor(null, 1_000_000L))
        assertEquals(1_000_000L - 6 * 3600, PiterfyNotifyPlan.sinceFor(0L, 1_000_000L))
    }

    @Test fun laterRunsContinueFromTheLastServerClock() {
        assertEquals(990_000L, PiterfyNotifyPlan.sinceFor(990_000L, 1_000_000L))
    }

    @Test fun aLongBreakDoesNotFloodWithOldEvents() {
        assertEquals(1_000_000L - 72 * 3600, PiterfyNotifyPlan.sinceFor(10L, 1_000_000L))
    }

    @Test fun aClockInTheFutureIsClamped() {
        assertEquals(1_000_000L, PiterfyNotifyPlan.sinceFor(2_000_000L, 1_000_000L))
    }

    // ── cisza nocna ──

    @Test fun quietHoursWrapAroundMidnight() {
        val q = { m: Int -> PiterfyNotifyPlan.isQuiet(m, 22 * 60, 7 * 60) }
        assertTrue(q(22 * 60)); assertTrue(q(23 * 60 + 59)); assertTrue(q(0)); assertTrue(q(6 * 60 + 59))
        assertTrue(!q(7 * 60)); assertTrue(!q(12 * 60)); assertTrue(!q(21 * 60 + 59))
    }

    @Test fun quietHoursWithinOneDayAndEmptyRange() {
        assertTrue(PiterfyNotifyPlan.isQuiet(13 * 60, 12 * 60, 14 * 60))
        assertTrue(!PiterfyNotifyPlan.isQuiet(14 * 60, 12 * 60, 14 * 60))
        assertTrue(!PiterfyNotifyPlan.isQuiet(5, 300, 300))      // od = do: brak ciszy
    }

    @Test fun dayAndMinuteUseTheLocalOffset() {
        val utcOffset = 2 * 3_600_000L
        assertEquals(2 * 60, PiterfyNotifyPlan.minuteOfDay(0L, utcOffset))
        assertEquals(1L, PiterfyNotifyPlan.dayKey(23 * 3_600_000L, utcOffset))      // 23:00 UTC to już następny dzień w UTC+2
        assertEquals(1439, PiterfyNotifyPlan.minuteOfDay(-60_000L, 0L))
    }

    // ── deduplikacja ──

    @Test fun anItemNotifiesOnlyOnce() {
        val first = plan(listOf(item("a")))
        assertEquals(1, first.notices.size)
        val second = plan(listOf(item("a")), first.state)
        assertTrue(second.notices.isEmpty())
    }

    @Test fun memoryKeepsTheNewestThreeHundredIds() {
        val many = (1..350).map { item("id$it") }
        val state = plan(many, State(), config = PiterfyNotifyPlan.Config(dailyLimit = 1000)).state
        assertEquals(PiterfyNotifyPlan.SEEN_MAX, state.seen.size)
        assertEquals("id350", state.seen.last())
        assertEquals("id51", state.seen.first())
        // najnowsze nadal są pamiętane, więc nie powiadomią drugi raz
        assertTrue(plan(listOf(item("id350")), state).notices.isEmpty())
    }

    // ── grupowanie ──

    @Test fun upToThreeItemsOfAGroupAreShownSeparately() {
        val r = plan(listOf(item("a"), item("b"), item("c")))
        assertEquals(3, r.notices.size)
        assertTrue(r.notices.all { it is Notice.Single })
    }

    @Test fun moreThanThreeItemsBecomeOneBundle() {
        val r = plan((1..5).map { item("e$it") })
        assertEquals(1, r.notices.size)
        val bundle = r.notices[0] as Notice.Bundle
        assertEquals(Group.EPISODE, bundle.group)
        assertEquals(5, bundle.items.size)
    }

    @Test fun groupsAreBundledIndependently() {
        val items = (1..4).map { item("e$it") } + listOf(item("a1", Group.ALBUM), item("d1", Group.DISCOVERY))
        val r = plan(items)
        assertEquals(3, r.notices.size)
        assertTrue(r.notices[0] is Notice.Bundle)
        assertTrue(r.notices[1] is Notice.Single)
        assertTrue(r.notices[2] is Notice.Single)
    }

    // ── cisza nocna w planie ──

    @Test fun nothingIsShownDuringQuietHoursButItWaits() {
        val night = plan(listOf(item("a"), item("b")), nowMs = at(20, 23, 30))
        assertTrue(night.notices.isEmpty())
        assertEquals(2, night.state.pending.size)
        val stillNight = plan(emptyList(), night.state, nowMs = at(21, 3))
        assertTrue(stillNight.notices.isEmpty())
        assertEquals(2, stillNight.state.pending.size)
    }

    @Test fun inTheMorningOneDigestCoversTheWholeNight() {
        val night = plan(listOf(item("a"), item("b", Group.ALBUM)), nowMs = at(20, 23))
        val morning = plan(listOf(item("c", Group.DISCOVERY)), night.state, nowMs = at(21, 7, 5))
        assertEquals(1, morning.notices.size)
        val digest = morning.notices[0] as Notice.Digest
        assertEquals(setOf("a", "b", "c"), digest.items.map { it.id }.toSet())
        assertTrue(morning.state.pending.isEmpty())
    }

    @Test fun quietHoursCanBeDisabled() {
        val r = plan(listOf(item("a")), nowMs = at(20, 23, 30), config = PiterfyNotifyPlan.Config(quietEnabled = false))
        assertEquals(1, r.notices.size)
    }

    @Test fun itemsThatWaitAreNotDuplicatedWhenTheServerRepeatsThem() {
        val night = plan(listOf(item("a")), nowMs = at(20, 23))
        val again = plan(listOf(item("a")), night.state, nowMs = at(21, 1))
        assertEquals(1, again.state.pending.size)
    }

    // ── limit dzienny ──

    @Test fun theDailyLimitCapsTheNumberOfNotices() {
        val items = (1..20).map { item("a$it", Group.ALBUM) } + (1..3).map { item("e$it") }
        val r = plan(items, config = PiterfyNotifyPlan.Config(dailyLimit = 2))
        assertEquals(2, r.notices.size)
        assertTrue(r.notices.last() is Notice.Digest)
        assertEquals(2, r.state.shown)
    }

    @Test fun whenTheLimitIsUsedUpItemsWaitUntilTomorrow() {
        val full = State(seen = listOf("x"), dayKey = PiterfyNotifyPlan.dayKey(at(20, 12), offset), shown = 12)
        val today = plan(listOf(item("a")), full)
        assertTrue(today.notices.isEmpty())
        assertEquals(1, today.state.pending.size)
        val tomorrow = plan(emptyList(), today.state, nowMs = at(21, 12))
        assertEquals(1, tomorrow.notices.size)
        assertEquals(1, tomorrow.state.shown)                    // nowy dzień zeruje licznik
    }

    @Test fun theCounterAccumulatesWithinADay() {
        val one = plan(listOf(item("a")))
        val two = plan(listOf(item("b")), one.state, nowMs = at(20, 14))
        assertEquals(2, two.state.shown)
    }

    @Test fun pendingIsCapped() {
        val items = (1..150).map { item("p$it", atSec = it.toLong()) }
        val night = plan(items, nowMs = at(20, 23))
        assertEquals(PiterfyNotifyPlan.PENDING_MAX, night.state.pending.size)
        assertEquals("p150", night.state.pending.last().id)
    }

    // ── zapis stanu ──

    @Test fun stateRoundTripsThroughText() {
        val state = State(
            seen = listOf("a", "b"), dayKey = 20_500L, shown = 3,
            pending = listOf(
                Item("p1", Group.ALBUM, "Nowy\talbum", "Tekst\nz łamaniem", 123L, Target("album", "al", artist = "Artysta")),
                Item("p2", Group.DISCOVERY, "Odkrycie", "", 5L, null),
            ),
        )
        val back = PiterfyNotifyPlan.decode(PiterfyNotifyPlan.encode(state))
        assertEquals(state.seen, back.seen)
        assertEquals(20_500L, back.dayKey)
        assertEquals(3, back.shown)
        assertEquals(listOf("p1", "p2"), back.pending.map { it.id })
        assertEquals("Nowy album", back.pending[0].title)       // tabulator i nowa linia w tekście nie psują zapisu
        assertEquals("Artysta", back.pending[0].target?.artist)
        assertNull(back.pending[1].target)
    }

    @Test fun garbageStateDecodesToAnEmptyOne() {
        assertEquals(0, PiterfyNotifyPlan.decode(null).seen.size)
        assertEquals(0, PiterfyNotifyPlan.decode("").seen.size)
        assertEquals(0, PiterfyNotifyPlan.decode("v9\tx").pending.size)
        assertEquals(0, PiterfyNotifyPlan.decode("coś zupełnie innego").seen.size)
    }

    @Test fun intervalsAreNormalized() {
        assertEquals(30, PiterfyNotifyPlan.normalizeInterval(30))
        assertEquals(180, PiterfyNotifyPlan.normalizeInterval(180))
        assertEquals(60, PiterfyNotifyPlan.normalizeInterval(45))
    }
}
