package app.luma.core.ml.pipeline

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The thumbnail decision that removes a guaranteed wasted decode on the face paths.
 *
 * `ImageSource.decode(ref, 1600)` used to decode the 512-px disk thumbnail, measure it, recycle it
 * and decode the original anyway — on every face-bearing photo. The decision is pure so the rule
 * can be pinned without Android.
 */
class ThumbnailFitTest {
    @Test
    fun aThumbnailAtLeastAsLargeAsTheRequestIsUsed() {
        assertEquals(
            ThumbnailUse.Decode,
            ThumbnailFit.decide(thumbLongSide = 512, neededSide = 384),
        )
        assertEquals(
            ThumbnailUse.Decode,
            ThumbnailFit.decide(thumbLongSide = 512, neededSide = 512),
        )
    }

    @Test
    fun aThumbnailThatIsTooSmallIsSkippedWithoutDecodingIt() {
        assertEquals(ThumbnailUse.Skip, ThumbnailFit.decide(thumbLongSide = 512, neededSide = 1280))
        assertEquals(ThumbnailUse.Skip, ThumbnailFit.decide(thumbLongSide = 512, neededSide = 1600))
        assertEquals(ThumbnailUse.Skip, ThumbnailFit.decide(thumbLongSide = 512, neededSide = 513))
    }

    @Test
    fun anUnknownSizeKeepsTheOldDecodeAndCheckBehaviour() {
        // BitmapFactory reports -1 when it cannot parse the header; never treat that as "skip",
        // because a missing thumbnail must not change which pixels the models see.
        assertEquals(ThumbnailUse.Try, ThumbnailFit.decide(thumbLongSide = -1, neededSide = 512))
        assertEquals(ThumbnailUse.Try, ThumbnailFit.decide(thumbLongSide = 0, neededSide = 512))
    }

    @Test
    fun unknownAssetDimensionsStillPreferTheThumbnail() {
        // ImageSource passes need = min(maxSide, max(ref.width, ref.height)); a ref with no
        // dimensions reported yields 0, which must keep today's "use the thumbnail" result.
        assertEquals(ThumbnailUse.Decode, ThumbnailFit.decide(thumbLongSide = 512, neededSide = 0))
    }
}
