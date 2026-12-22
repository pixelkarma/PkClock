package com.pixelkarma.pkclock

import java.time.*
import org.junit.Assert.*
import org.junit.Test

class AlarmTest {
    private val now = ZonedDateTime.parse("2026-12-18T20:00:00Z")
    private val today = now.toLocalDate()
    private val alarm = Alarm(time = LocalTime.of(8, 0))
    private val friday = alarm.copy(days = setOf(5))
    private val millis = now.toInstant().toEpochMilli()

    @Test
    fun legacyRetrySettingsFitTheEditor() {
        val legacy = Alert(pause = 2, retries = -1, escalate = false, ring = 3)
        assertEquals(Alert(retries = 10, ring = 3), legacy.forEditor())
        assertEquals(1, legacy.copy(retries = 0).forEditor().retries)
        assertEquals(10, legacy.copy(retries = 20).forEditor().retries)
    }

    @Test
    fun standardRetriesImmediatelyAndIntensifies() {
        assertEquals(presets.getValue("Standard"), alarm.alert)
        val first = advance(listOf(alarm.copy(due = millis)), now)
        assertEquals(millis + 1800000, first.single().due)
        val retry = advance(first, now.plusMinutes(30))
        assertEquals(Phase.RINGING, retry.single().phase)
        assertEquals(1, retry.single().level)
        assertTrue(advance(retry, now.plusMinutes(60)).isEmpty())
        for (preset in presets.values) {
            assertTrue(preset.retries in 1..10)
            assertEquals(0, preset.pause)
            assertTrue(preset.escalate)
        }
    }

    @Test
    fun deleteRequiresHalfTheRowToTheLeft() {
        assertFalse(shouldDeleteAlarm(-4f, 400))
        assertFalse(shouldDeleteAlarm(-199.9f, 400))
        assertTrue(shouldDeleteAlarm(-200f, 400))
        assertTrue(shouldDeleteAlarm(-300f, 400))
        assertFalse(shouldDeleteAlarm(300f, 400))
        assertFalse(shouldDeleteAlarm(0f, 0))
    }

    @Test
    fun presetNamesKeepTheirExistingBehavior() {
        assertEquals(listOf("Gentle", "Standard", "Louder", "Persistent"), presets.keys.toList())
        assertEquals(10, presets.getValue("Louder").retries)
        assertEquals(10, presets.getValue("Persistent").retries)
    }

    @Test
    fun onceKeepsNextWeeklyDateIncludingSkip() {
        val weekly = friday.copy(start = today.minusMonths(2), skip = today.plusWeeks(1))
        val single = weekly.once(now)
        assertFalse(single.repeating)
        assertNull(single.skip)
        assertEquals(today.plusWeeks(2), single.start)
        assertEquals(weekly.schedule(now)!!.due, single.schedule(now)!!.due)
    }

    @Test
    fun retrySummaryMatchesRingingAndWaitIntervals() {
        val policy = Alert(ring = 3, pause = 2, retries = 1)
        assertEquals("Ring for 3 min, wait 2 min, then ring once more", policy.ringSummary())
        val first = advance(listOf(alarm.copy(alert = policy, due = millis)), now)
        assertEquals(millis + 180000, first.single().due)
        val waiting = advance(first, now.plusMinutes(3))
        assertEquals(Phase.RETRY, waiting.single().phase)
        assertEquals(millis + 300000, waiting.single().due)
        val second = advance(waiting, now.plusMinutes(5))
        assertEquals(Phase.RINGING, second.single().phase)
        assertTrue(advance(second, now.plusMinutes(8)).isEmpty())
    }

    @Test
    fun stopAndUnlimitedModesHaveDistinctSummaries() {
        assertEquals("Ring for 3 min, then stop", Alert(ring = 3, retries = 0).ringSummary())
        assertEquals(
            "Ring for 3 min, wait 2 min and repeat until dismissed",
            Alert(ring = 3, pause = 2, retries = -1).ringSummary(),
        )
    }

    @Test
    fun timeOnlyRollsForward() {
        assertEquals(today.plusDays(1), alarm.schedule(now)!!.start)
        assertEquals(today, alarm.copy(time = LocalTime.of(21, 0)).schedule(now)!!.start)
    }

    @Test
    fun dateIsBinding() {
        assertNull(alarm.copy(start = today).schedule(now))
        assertEquals(today.plusDays(9), alarm.copy(start = today.plusDays(9)).schedule(now)!!.start)
    }

    @Test
    fun oneTimeIsDisposable() {
        assertNull(alarm.complete(now))
        assertNull(alarm.copy(alert = Alert(retries = 0)).unanswered(now))
    }

    @Test
    fun futureWeeklyStartRespected() {
        val a = friday.copy(start = today.plusDays(8)).schedule(now)!!
        assertEquals(today.plusDays(14), local(a.due, now.zone).toLocalDate())
    }

    @Test
    fun skipAndUndo() {
        val a = friday.schedule(now)!!
        val skipped = a.skipOrRestore(now)!!
        assertEquals(a.due + 7 * 86400000L, skipped.due)
        assertEquals(a, skipped.skipOrRestore(now))
        assertFalse(skipped.skipping(now.plusDays(7)))
    }

    @Test
    fun skipNextSelectedDayOnly() {
        val a = alarm.copy(days = setOf(6, 7)).schedule(now)!!
        assertEquals(a.due + 86400000L, a.skipOrRestore(now)!!.due)
    }

    @Test
    fun shorteningIsOptInForEveryPreset() {
        for (alert in presets.values + Alert()) {
            assertFalse(alert.shorter)
            assertEquals(20, alert.limit)
            assertEquals(alert.snooze * 60, alarm.copy(alert = alert).snoozed(millis).snoozeSeconds)
        }
    }

    @Test
    fun snoozesShortenAndStopAtSavedLimit() {
        var a = alarm.copy(alert = presets.getValue("Persistent").copy(shorter = true, limit = 3))
        for (seconds in listOf(300, 240, 192)) {
            assertEquals(seconds, a.snoozeSeconds)
            a = a.snoozed(millis)
            assertEquals(millis + seconds * 1000L, a.due)
        }
        assertEquals(0, a.snoozeSeconds)
        assertEquals(a, a.snoozed(millis))
        assertEquals(3, a.level)
    }

    @Test
    fun shorteningRoundsToSecondsAndHoldsAtOneMinute() {
        val a = alarm.copy(alert = Alert(shorter = true))
        assertEquals("5 min", a.snoozeLabel)
        assertEquals("3:12", a.copy(snoozes = 2).snoozeLabel)
        assertEquals(154, a.copy(snoozes = 3).snoozeSeconds)
        for (n in 8 until MAX_SNOOZES) assertEquals(60, a.copy(snoozes = n).snoozeSeconds)
        assertEquals(0, a.copy(snoozes = MAX_SNOOZES).snoozeSeconds)
        assertEquals(0, alarm.copy(alert = Alert(snooze = 0, shorter = true)).snoozeSeconds)
    }

    @Test
    fun retryBudgetSeparateFromSnoozes() {
        val a = alarm.snoozed(millis).unanswered(now)!!
        assertEquals(1, a.attempts)
        assertEquals(1, a.snoozes)
        assertEquals(Phase.RETRY, a.phase)
        assertNull(a.unanswered(now))
    }

    @Test
    fun unlimitedRetries() {
        var a = alarm.copy(alert = Alert(retries = -1))
        repeat(100) { a = a.unanswered(now)!! }
        assertEquals(100, a.attempts)
    }

    @Test
    fun repeatingResetsAfterExhaustion() {
        val next = friday.copy(attempts = 1, snoozes = 3).unanswered(now)!!
        assertEquals(Phase.READY, next.phase)
        assertEquals(0, next.snoozes)
        assertEquals(0, next.attempts)
    }

    @Test
    fun wallTimeSurvivesDst() {
        val start = ZonedDateTime.parse("2026-03-07T08:00:00-05:00[America/New_York]")
        val a = alarm.copy(days = (1..7).toSet()).schedule(start)!!
        assertEquals(23 * 3600000L, a.due - start.toInstant().toEpochMilli())
        assertEquals(8, local(a.due, start.zone).hour)
    }

    @Test
    fun crossingTwelveInBothDirections() {
        assertEquals(5f, progressDelta(358f, 3f), 0f)
        assertEquals(-5f, progressDelta(3f, 358f), 0f)
    }

    @Test
    fun simultaneousAlarmsRingIndividually() {
        val a = alarm.copy(due = millis)
        val b = Alarm(due = millis)
        val first = advance(listOf(a, b), now)
        assertEquals(listOf(Phase.RINGING, Phase.READY), first.map { it.phase })
        val next = advance(first, now.plusMinutes(30))
        assertEquals(listOf(Phase.RETRY, Phase.RINGING), next.map { it.phase })
        assertEquals(millis + 3600000, next.last().due)
    }

    @Test
    fun missedOnBootPostsOnceAndRemoves() {
        val expired = alarm.copy(due = millis - 3600000, alert = Alert(retries = 0))
        val missed = mutableListOf<Alarm>()
        val next = advance(listOf(expired), now, recovering = true) { missed.add(it) }
        assertTrue(next.isEmpty())
        assertEquals(listOf(expired), missed)
    }

    @Test
    fun changingZonePreservesNapInstantAndWeeklyTime() {
        val nap = alarm.copy(nap = true, due = millis + 900000)
        val weekly = friday.schedule(now)!!
        val moved = now.withZoneSameInstant(ZoneId.of("Asia/Tokyo"))
        val result = advance(listOf(nap, weekly), moved, rebase = true)
        assertEquals(nap, result.first())
        assertEquals(8, local(result.last().due, moved.zone).hour)
    }
}
