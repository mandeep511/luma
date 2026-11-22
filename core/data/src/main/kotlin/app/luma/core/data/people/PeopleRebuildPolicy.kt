package app.luma.core.data.people

/** Shared bound for scheduling and the exact batch builder; never publish a capacity no-op. */
internal object PeopleRebuildPolicy {
    const val GENERATION = "people.regroup.batch.v10.1"
    const val MAX_FACES = 12_000
    const val GROWTH = 50L

    fun shouldRun(
        completed: Boolean,
        previousCount: Long,
        currentCount: Long,
        comparableCount: Long = currentCount,
    ): Boolean =
        comparableCount <= MAX_FACES &&
            (!completed || currentCount < previousCount || currentCount - previousCount >= GROWTH)
}
