package app.luma.core.data.util

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import java.time.ZoneId

/**
 * The zone used to decide "today" for memories. Capture days come from `media.day_taken` (resolved
 * in the ingest zone); only the *reference* day needs the current device zone. Tests inject a fixed
 * zone so a DST or zone-change fixture is reproducible.
 */
fun interface ZoneSource {
    fun current(): ZoneId
}

@Inject
@ContributesBinding(AppScope::class)
class SystemZoneSource : ZoneSource {
    override fun current(): ZoneId = ZoneId.systemDefault()
}
