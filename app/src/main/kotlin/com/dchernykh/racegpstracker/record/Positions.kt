package com.dchernykh.racegpstracker.record

import android.location.Location
import android.os.Build
import com.dchernykh.racegpstracker.data.Position
import kotlin.math.roundToInt

/** What the recorder takes of a platform fix, so its rules are tried without a phone (R1). */
data class Fix(
    /** The fix's time: the satellites' (UTC), on some old chipsets 1024 weeks behind. */
    val time: Long,
    /** When the fix came by elapsed realtime: it orders fixes when the clock moves. */
    val elapsedNanos: Long,
    val latitude: Double,
    val longitude: Double,
    val accuracy: Float?,
    val speed: Float?,
    val mock: Boolean,
)

/** A fix to a position (data-model.md, R1, R2). */
object Positions {
    const val MOCKED = 1
    const val AFTER_BREAK = 2

    /** More than this without a fix is a break: a minute's hole, some 700 m at 40 km/h (R2). */
    const val BREAK_AFTER_MS = 60_000L

    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000
    const val ROLLOVER_MS = 1024 * WEEK_MS

    /**
     * No fix can be older than this app (2026-12-01 UTC): one that is is an old chipset's, 1024
     * weeks behind since the 2019 week rollover -- a check that never leans on the phone's clock.
     */
    const val NOT_BEFORE = 1_796_083_200_000L

    private const val MICRO = 1_000_000.0
    private const val TENTHS = 10f
    private const val NONE = -1

    fun satellitesTime(time: Long): Long = if (time < NOT_BEFORE) time + ROLLOVER_MS else time

    fun of(
        rideId: Long,
        fix: Fix,
        clock: Long,
        battery: Int,
        afterBreak: Boolean,
    ): Position =
        Position(
            rideId = rideId,
            t = satellitesTime(fix.time),
            clock = clock,
            lat = (fix.latitude * MICRO).roundToInt(),
            lon = (fix.longitude * MICRO).roundToInt(),
            acc = fix.accuracy?.roundToInt() ?: NONE,
            speed = fix.speed?.let { (it * TENTHS).roundToInt() } ?: NONE,
            battery = battery.takeIf { it in 0..100 } ?: NONE,
            flags = (if (fix.mock) MOCKED else 0) or (if (afterBreak) AFTER_BREAK else 0),
        )

    /** The platform's fix, its mock flag as each Android names it. */
    fun fix(location: Location): Fix =
        Fix(
            time = location.time,
            elapsedNanos = location.elapsedRealtimeNanos,
            latitude = location.latitude,
            longitude = location.longitude,
            accuracy = if (location.hasAccuracy()) location.accuracy else null,
            speed = if (location.hasSpeed()) location.speed else null,
            mock = mocked(location),
        )

    @Suppress("DEPRECATION")
    private fun mocked(location: Location): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) location.isMock else location.isFromMockProvider
}
