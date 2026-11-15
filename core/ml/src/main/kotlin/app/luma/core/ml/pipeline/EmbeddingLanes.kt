package app.luma.core.ml.pipeline

import app.luma.core.ml.models.ResolvedBackend
import app.luma.core.ml.scheduler.Lane
import app.luma.core.ml.scheduler.LaneCost

/** An invoke must be admitted on the hardware its live engine will actually use. */
internal fun embeddingLanes(
    backend: ResolvedBackend,
    cpuLane: Lane,
    predictedNanos: Long,
): List<LaneCost> =
    listOf(
        LaneCost(
            when (backend) {
                ResolvedBackend.Gpu -> Lane.Gpu
                ResolvedBackend.Npu -> Lane.Npu
                ResolvedBackend.Cpu -> cpuLane
            },
            predictedNanos,
        )
    )
