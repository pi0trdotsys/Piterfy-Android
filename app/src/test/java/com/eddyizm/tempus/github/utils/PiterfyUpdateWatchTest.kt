package com.eddyizm.tempus.github.utils

import com.eddyizm.tempus.github.models.LatestRelease
import com.eddyizm.tempus.github.utils.PiterfyUpdateLogic.Changes
import com.eddyizm.tempus.github.utils.PiterfyUpdateWatch.Result
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PiterfyUpdateWatchTest {
    private val hour = 60L * 60 * 1000

    private inner class FakePhone(var released: String = "4.29.0-piterfy.79") : PiterfyUpdateWatch.Phone {
        override var now = 1_000 * hour
        override var wanted = true
        override var allowed = true
        override var inUse = false
        override var checkedAt = 0L
        override var failedAt = 0L
        override var said = ""
        var online = true
        var shows = true
        var known = ""
        var asked = 0
        var shown = 0
        var cleared = 0
        override fun fetch() {
            asked++
            if (!online) throw IOException("HTTP 403")
            known = released
            checkedAt = now
        }
        override fun newer() = known
        override fun say(): Boolean { if (shows) shown++; return shows }
        override fun clear() { cleared++ }
    }

    @Test fun announcesANewVersionOnce() {
        val phone = FakePhone()
        assertEquals(Result.SAID, PiterfyUpdateWatch.check(phone))
        phone.now += 7 * hour
        assertEquals(Result.ALREADY_SAID, PiterfyUpdateWatch.check(phone))
        phone.now += 7 * hour
        phone.released = "4.29.0-piterfy.80"
        assertEquals(Result.SAID, PiterfyUpdateWatch.check(phone))
        assertEquals(2, phone.shown)
    }

    @Test fun nothingNewerTakesTheNotificationAway() {
        val phone = FakePhone(released = "")
        assertEquals(Result.UP_TO_DATE, PiterfyUpdateWatch.check(phone))
        assertEquals(0, phone.shown)
        assertEquals(1, phone.cleared)
    }

    @Test fun afterAFailureItWaitsAnHour() {
        val phone = FakePhone().apply { online = false }
        assertEquals(Result.FAILED, PiterfyUpdateWatch.check(phone))
        phone.online = true
        phone.now += hour / 2
        assertEquals(Result.FAILED, PiterfyUpdateWatch.check(phone))
        assertEquals(1, phone.asked)
        phone.now += hour
        assertEquals(Result.SAID, PiterfyUpdateWatch.check(phone))
    }

    @Test fun aVersionIsNotLostWithoutConsent() {
        val phone = FakePhone().apply { allowed = false }
        assertEquals(Result.BLOCKED, PiterfyUpdateWatch.check(phone))
        phone.allowed = true
        phone.shows = false
        assertEquals(Result.BLOCKED, PiterfyUpdateWatch.check(phone))
        assertEquals("", phone.said)
        phone.shows = true
        assertEquals(Result.SAID, PiterfyUpdateWatch.check(phone))
    }

    @Test fun switchedOffAsksNobody() {
        val phone = FakePhone().apply { wanted = false }
        assertEquals(Result.SWITCHED_OFF, PiterfyUpdateWatch.check(phone))
        assertEquals(0, phone.asked)
    }

    @Test fun onTheScreenItWaitsAndDoesNotForget() {
        val phone = FakePhone().apply { inUse = true }
        assertEquals(Result.IN_APP, PiterfyUpdateWatch.check(phone))
        phone.inUse = false
        assertEquals("wersja znaleziona wcześniej, bez nowego pytania", Result.SAID, PiterfyUpdateWatch.check(phone))
        assertEquals(1, phone.asked)
    }

    @Test fun nightIsQuiet() {
        assertTrue(PiterfyUpdateWatch.quietHour(23))
        assertTrue(PiterfyUpdateWatch.quietHour(7))
        assertFalse(PiterfyUpdateWatch.quietHour(8))
        assertFalse(PiterfyUpdateWatch.quietHour(21))
    }

    private fun summary(max: Int, vararg changes: Changes) = PiterfyUpdateWatch.summary(changes.toList(), max) { "+$it" }

    @Test fun theListEndsOnAWholeItem() {
        assertEquals("• jeden\n• dwa", summary(100, Changes("79", listOf("jeden", "dwa"))))
        assertEquals("79\n• jeden\n78\n• dwa", summary(100, Changes("79", listOf("jeden")), Changes("78", listOf("dwa"))))
        assertEquals("• jeden\n+2", summary(12, Changes("79", listOf("jeden", "dwa", "trzy"))))
        assertEquals("", summary(100))
        val long = summary(50, Changes("79", listOf("a".repeat(200), "b")))
        assertEquals(50, long.length)
        assertTrue(long.endsWith("…\n+1"))
    }

    private fun release(number: Int, body: String, draft: Boolean = false) = LatestRelease(tagName = "v4.29.0-piterfy.$number", body = body, draft = draft)
    private fun update(number: Int, notes: String) = PiterfyUpdateLogic.Update("4.29.0-piterfy.$number", "", notes, "", "", 0, "", "")
    private fun changes(releases: List<LatestRelease>, installed: Int, latest: PiterfyUpdateLogic.Update) =
        PiterfyUpdateLogic.changes(latest.copy(notes = PiterfyUpdateLogic.notesSince(releases, "4.29.0-piterfy.$installed", latest)), "4.29.0-piterfy.$installed")

    @Test fun listsTheChangesOfSkippedVersions() {
        val releases = listOf(release(77, "- C"), release(79, "Wstęp\n## Zmiany\n- **A:** nowe\n- B"), release(78, "Drobna poprawka.\n"), release(76, "- stare"), release(80, "- szkic", draft = true))
        assertEquals(
            listOf(Changes("4.29.0-piterfy.79", listOf("A: nowe", "B")), Changes("4.29.0-piterfy.78", listOf("Drobna poprawka.")), Changes("4.29.0-piterfy.77", listOf("C"))),
            changes(releases, 76, update(79, "- **A:** nowe\n- B")),
        )
    }

    @Test fun withoutTheListOfReleasesItShowsTheLatestOne() {
        assertEquals(listOf(Changes("4.29.0-piterfy.79", listOf("A"))), changes(emptyList(), 76, update(79, "- A")))
    }

    @Test fun forgetsTheChangesOfAVersionInstalledInTheMeantime() {
        val notes = PiterfyUpdateLogic.notesSince(listOf(release(79, "- A"), release(78, "- B")), "4.29.0-piterfy.77", update(79, "- A"))
        assertEquals(listOf(Changes("4.29.0-piterfy.79", listOf("A"))), PiterfyUpdateLogic.changes(update(79, notes), "4.29.0-piterfy.78"))
    }
}
