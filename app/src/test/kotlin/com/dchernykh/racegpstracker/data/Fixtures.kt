package com.dchernykh.racegpstracker.data

/** A ride as a key's answer makes it, for the tests. */
fun ride(
    eventId: Long = 1234,
    entryId: Long = 5678,
    state: String = RideState.WAITING,
    endsAt: Long? = null,
) = Ride(
    eventId = eventId,
    entryId = entryId,
    key = "k-$entryId",
    firstDay = "2026-12-20",
    endsAt = endsAt,
    state = state,
)
