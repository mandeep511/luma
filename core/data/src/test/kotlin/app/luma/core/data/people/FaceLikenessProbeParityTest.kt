package app.luma.core.data.people

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Parity with the fitted probe: this is a real stored face vector (id 177762) from the 5 December
 * catalog that the Python model scores at 0.997384. The Kotlin fold must agree, or the device gate is
 * silently rejecting everything.
 */
class FaceLikenessProbeParityTest {
    @Test
    fun matchesTheFittedModelOnAStoredVector() {
        val bytes = HEX.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals(0.997384f, FaceLikenessProbe.probability(bytes), 0.02f)
    }

    private companion object {
        val HEX: String =
        "fc06f8f7fef8f60105f8f6f902ff0801fa0100fbfcfef900f801fef9fdfdf800ff0109fcfb0205ff07fb060604f90705fef4fffcfcf80607fcff0106" +
        "0104ff04f90c040204fb01f50306fb00010106060a0604f6fefc0c00f906fdfc09040101fbf6fdfd02fa0405f90301f7fd010605050200f6fafe00f7" +
        "05f7fe02fdff0a01030e02f8fe01f4fe01060cfc010201f904040605fc03fbfef5ff04ff010504fe00fefcfbf8090800f8030207f9f807fe04030400" +
        "020afa05f9ff03f2fe070ffc05fefc03fcff05fe0902f9f6fef6fe0301f8fc05fe070000fef70402f60402f7030b0003fcf609fcf7f9fe0c03030500" +
        "0c03fffef7fdfdfb050105fdf90905f707fc0701f8ff070703fe02fe0008f8fc040301fe0001fffaf905f8fc01fe0601030402fe06fd0a0004fd0303" +
        "02f2fb0103fc0b04020107fcfe03f80a02f40403fefb00fffbf503fbfafe040002fcf9fc05010100fdfdfff906faf801fd000b06010305f30afa0200" +
        "fc0702fff800090cfd0009fc090205fffbf9030200010301f309f608fe02050401f9040306f5030a00fe05f7fcfbfef3f8020dfc00f5fd06f900fc01" +
        "f602060803000100030bfdfc01fd0804040709fefefe04f9020005fc03fefe11000bfcfa030004f805fe0405080406f60af7ff0103ff0102ff0604fc" +
        "00fd0205fefc0bfb02fbf2010508fcfa02fe020700fdfeff02f503fafef806fd"
    }
}
