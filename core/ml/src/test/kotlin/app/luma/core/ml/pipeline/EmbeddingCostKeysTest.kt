package app.luma.core.ml.pipeline

import app.luma.core.ml.scheduler.CostModel
import org.junit.Assert.assertEquals
import org.junit.Test

class EmbeddingCostKeysTest {
    @Test fun coldQualificationCannotVetoEveryLaterImageAsAnExpensiveWarmSample() {
        val costs = CostModel()
        costs.record(embeddingImageCostKey(true), 24_000_000_000, 200_000_000)
        assertEquals(200_000_000, costs.p95(embeddingImageCostKey(false), 200_000_000))
        costs.record(embeddingImageCostKey(false), 250_000_000, 200_000_000)
        assertEquals(250_000_000, costs.p95(embeddingImageCostKey(false), 200_000_000))
    }
}
