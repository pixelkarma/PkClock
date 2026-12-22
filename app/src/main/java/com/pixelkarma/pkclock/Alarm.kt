package com.pixelkarma.pkclock

import java.time.*
import java.util.UUID
import kotlin.math.pow
import kotlin.math.roundToInt

const val MAX_SNOOZES = 20
private const val MIN_SNOOZE_SECONDS = 60

enum class Phase {
    READY,
    SNOOZED,
    RETRY,
    RINGING,
}

data class Alert(
    val sound: String = "",
    val volume: Int = 85,
    val fade: Int = 10,
    val pattern: Int = 1,
    val strength: Int = 180,
    val snooze: Int = 5,
    val limit: Int = MAX_SNOOZES,
    val shorter: Boolean = false,
    val escalate: Boolean = true,
    val ring: Int = 30,
    val pause: Int = 0,
    val retries: Int = 1,
)

// Keep existing schedules intact until the user saves an edited alarm.
fun Alert.forEditor() = copy(
    pause = 0,
    escalate = true,
    retries = if (retries < 0) 10 else retries.coerceIn(1, 10),
)

val presets =
    linkedMapOf(
        "Gentle" to Alert(volume = 50, fade = 30, pattern = 0),
        "Standard" to Alert(),
        "Louder" to Alert(volume = 100, retries = 10),
        "Persistent" to
            Alert(volume = 100, fade = 5, pattern = 2, strength = 255, retries = 10),
    )

data class Alarm(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val time: LocalTime = LocalTime.now().plusMinutes(1).withSecond(0).withNano(0),
    val start: LocalDate? = null,
    val days: Set<Int> = emptySet(),
    val skip: LocalDate? = null,
    val alert: Alert = Alert(),
    val due: Long = 0,
    val phase: Phase = Phase.READY,
    val snoozes: Int = 0,
    val attempts: Int = 0,
    val nap: Boolean = false,
) {
    val repeating
        get() = days.isNotEmpty()

    val level
        get() = if (alert.escalate) attempts + snoozes else 0

    val snoozeSeconds: Int
        get() {
            if (snoozes >= alert.limit || alert.snooze == 0) return 0
            val original = alert.snooze * 60
            if (!alert.shorter) return original
            // Round only the final duration so successive snoozes don't accumulate rounding errors.
            return (original * 0.8.pow(snoozes)).roundToInt().coerceAtLeast(MIN_SNOOZE_SECONDS)
        }

    val snoozeLabel: String
        get() {
            val seconds = snoozeSeconds
            return if (seconds % 60 == 0) "${seconds / 60} min"
            else "%d:%02d".format(seconds / 60, seconds % 60)
        }

    // Resolve local wall time afresh for each occurrence, including DST transitions.
    fun schedule(now: ZonedDateTime): Alarm? {
        val today = now.toLocalDate()
        val first = if (repeating) maxOf(start ?: today, today) else start ?: today
        val horizon = if (repeating) 14 else if (start == null) 1 else 0
        for (offset in 0..horizon) {
            val date = first.plusDays(offset.toLong())
            if (repeating && (date.dayOfWeek.value !in days || date == skip)) continue
            val next = date.atTime(time).atZone(now.zone)
            if (next.isAfter(now))
                return copy(
                    due = next.toInstant().toEpochMilli(),
                    start = start ?: date,
                    phase = Phase.READY,
                    snoozes = 0,
                    attempts = 0,
                )
        }
        return null
    }

    // Switching an existing weekly alarm to Once should keep its next ring,
    // even if the original start date was months ago.
    fun once(now: ZonedDateTime): Alarm {
        val date = schedule(now)?.let { local(it.due, now.zone).toLocalDate() }
        return copy(days = emptySet(), start = date, skip = null)
    }

    fun skipOrRestore(now: ZonedDateTime): Alarm? {
        val date = if (skipping(now)) null else local(due, now.zone).toLocalDate()
        return copy(skip = date).schedule(now)
    }

    fun skipping(now: ZonedDateTime) = skip?.atTime(time)?.atZone(now.zone)?.isAfter(now) == true

    fun complete(now: ZonedDateTime) = if (repeating) copy(skip = null).schedule(now) else null

    fun snoozed(now: Long) =
        if (snoozeSeconds == 0) this
        else copy(phase = Phase.SNOOZED, due = now + snoozeSeconds * 1000L, snoozes = snoozes + 1)

    fun unanswered(now: ZonedDateTime): Alarm? =
        if (alert.retries < 0 || attempts < alert.retries)
            copy(
                phase = Phase.RETRY,
                due = now.toInstant().toEpochMilli() + alert.pause * 60000L,
                attempts = attempts + 1,
            )
        else complete(now)
}

fun local(millis: Long, zone: ZoneId = ZoneId.systemDefault()): ZonedDateTime =
    Instant.ofEpochMilli(millis).atZone(zone)

fun progressDelta(previous: Float, current: Float) = (current - previous + 540f) % 360f - 180f

// Only one alarm owns the sound and dismissal screen at a time.
// A queued alarm gets a full interval once the previous alarm ends.
fun advance(
    input: List<Alarm>,
    now: ZonedDateTime,
    rebase: Boolean = false,
    recovering: Boolean = false,
    missed: (Alarm) -> Unit = {},
): List<Alarm> {
    val ms = now.toInstant().toEpochMilli()
    val next =
        input
            .mapNotNull { alarm ->
                when {
                    alarm.phase == Phase.RINGING && alarm.due <= ms ->
                        alarm.unanswered(now).also { if (it?.phase != Phase.RETRY) missed(alarm) }
                    recovering &&
                        alarm.phase != Phase.RINGING &&
                        ms - alarm.due >= alarm.alert.ring * 60000L ->
                        alarm.unanswered(now).also { if (it?.phase != Phase.RETRY) missed(alarm) }
                    alarm.phase == Phase.READY && !alarm.nap && rebase ->
                        alarm.schedule(now) ?: alarm
                    else -> alarm
                }
            }
            .toMutableList()
    if (next.none { it.phase == Phase.RINGING }) {
        val first = next.minByOrNull { it.due }
        if (first != null && first.due <= ms) {
            next[next.indexOf(first)] =
                first.copy(phase = Phase.RINGING, due = ms + first.alert.ring * 60000L)
        }
    }
    return next
}

fun Alert.ringSummary(): String {
    val first = "Ring for $ring min"
    if (pause == 0 && retries > 0)
        return "$first · Retry immediately " + if (retries == 1) "once" else "$retries times"
    return when (retries) {
        0 -> "$first, then stop"
        1 -> "$first, wait $pause min, then ring once more"
        -1 -> "$first, wait $pause min and repeat until dismissed"
        else -> "$first, then retry $retries times with $pause min breaks"
    }
}

// Use displacement at release, never fling velocity, for destructive gestures.
fun shouldDeleteAlarm(offsetPx: Float, widthPx: Int): Boolean =
    widthPx > 0 && offsetPx <= -widthPx * .5f
