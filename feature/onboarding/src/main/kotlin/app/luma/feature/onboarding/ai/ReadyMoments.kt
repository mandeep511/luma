package app.luma.feature.onboarding.ai

/** The two once-only moments of the progressive reveal. */
enum class Moment {
    None,

    /** "Search is ready for your newest N photos" (first-run.md 9.3). */
    Ready,

    /** "Your photos are ready to search" (9.5). */
    Done,
}

/**
 * Which pill to deliver for [p], given what was already delivered on this install. Pure. Done wins
 * over Ready when both are due (the work finished while away). Each is delivered once: the caller
 * persists the flag when it shows the pill.
 */
fun nextMoment(p: IndexProgress, readyDelivered: Boolean, doneDelivered: Boolean): Moment {
    if (p.phase == IndexPhase.Off) return Moment.None
    val ring = ringStateOf(p)
    return when {
        ring.phase == AiRingPhase.Done && !doneDelivered -> Moment.Done
        ring.searchReady && !readyDelivered && !doneDelivered -> Moment.Ready
        else -> Moment.None
    }
}
