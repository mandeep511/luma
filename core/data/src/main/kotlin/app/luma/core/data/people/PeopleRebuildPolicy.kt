package app.luma.core.data.people

/** Shared bound for scheduling and the exact batch builder; never publish a capacity no-op. */
internal object PeopleRebuildPolicy {
    const val GENERATION = "people.regroup.batch.v25"
    const val MAX_FACES = 20_000
    const val GROWTH = 50L

    /**
     * Small growth is a light refresh: attach overwhelming evidence to the people that already
     * exist. A full clean rebuild of 12k+ stored vectors costs minutes and is reserved for a new
     * generation, a deletion, or a substantial backlog.
     */
    const val FULL_GROWTH = 400L

    fun lightRefresh(previousCount: Long, currentCount: Long): Boolean {
        val growth = currentCount - previousCount
        return growth in GROWTH until FULL_GROWTH
    }

    fun shouldRun(
        completed: Boolean,
        previousCount: Long,
        currentCount: Long,
        comparableCount: Long = currentCount,
    ): Boolean =
        comparableCount <= MAX_FACES &&
            (!completed || currentCount < previousCount || currentCount - previousCount >= GROWTH)
}
