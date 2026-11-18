package app.luma.core.data.cutout

import app.luma.core.data.ml.CutoutAvailability

/**
 * The pre-flight decision for a **user-started C0** cutout.
 *
 * The 10-second thermal forecast is deliberately **not** an input. It is a prediction the bulk
 * lane's governor uses, and a C0 query is served at the same forecast (even above 0.85), so
 * refusing only the cutout there is the contradiction this policy removes. Only two measurable
 * facts may refuse:
 *
 * - a thermal status at or above the platform's SEVERE value;
 * - a battery below the user's AI floor.
 *
 * An unknown reading proceeds. Refusing on a fact we could not read would be the same lie in a
 * different coat. The actual status value is a parameter rather than an Android constant so the
 * policy stays pure and every band is testable on the host.
 */
internal object CutoutAvailabilityPolicy {
    fun decide(
        thermalStatus: Int?,
        batteryPercent: Int?,
        floorPercent: Int?,
        severeThermalStatus: Int,
    ): CutoutAvailability {
        if (thermalStatus != null && thermalStatus >= severeThermalStatus) {
            return CutoutAvailability.TooWarm
        }
        if (batteryPercent != null && floorPercent != null && batteryPercent < floorPercent) {
            return CutoutAvailability.BatteryLow(batteryPercent, floorPercent)
        }
        return CutoutAvailability.Ready
    }
}
