package io.github.imrkhn03.cathode.automation

import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The first moment strictly after [afterMs] at which this trigger fires. The wall-clock time is kept across
 * a clock change: a time the clocks skip fires once the skipped hour is over, and a time that happens twice
 * fires the first time only.
 */
fun Trigger.At.nextAfter(afterMs: Long, defaultZone: ZoneId): Long {
    val zone = zone?.let(ZoneId::of) ?: defaultZone
    val today = Instant.ofEpochMilli(afterMs).atZone(zone).toLocalDate()
    val time = LocalTime.of(hour, minute)
    return (0L..DAYS_IN_WEEK).asSequence()
        .map { today.plusDays(it) }
        .filter { it.dayOfWeek.toDay() in days }
        .map { ZonedDateTime.of(it, time, zone).toInstant().toEpochMilli() }
        .first { it > afterMs }
}

fun Condition.Between.contains(nowMs: Long, defaultZone: ZoneId): Boolean {
    val local = Instant.ofEpochMilli(nowMs).atZone(zone?.let(ZoneId::of) ?: defaultZone)
    val minute = local.hour * 60 + local.minute
    val from = fromHour * 60 + fromMinute
    val to = toHour * 60 + toMinute
    return if (from < to) minute in from until to else minute >= from || minute < to
}

private const val DAYS_IN_WEEK = 7L
