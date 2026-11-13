package app.luma.app.memories

import android.content.Intent
import android.net.Uri
import app.luma.app.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The manifest's one filter must accept page, story and person links and land on MainActivity. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MemoriesDeepLinkManifestTest {

    @Test
    fun galleryMemoriesLinksResolveToTheSingleActivity() {
        val context = RuntimeEnvironment.getApplication()
        for (uri in
            listOf(
                "gallery://memories",
                "gallery://memories/",
                "gallery://memories/story/on_this_day%3A2026-11-14",
                "gallery://memories/person/7",
            )) {
            val resolved =
                context.packageManager.resolveActivity(
                    Intent(Intent.ACTION_VIEW, Uri.parse(uri)),
                    android.content.pm.PackageManager.MATCH_DEFAULT_ONLY,
                )
            assertEquals(uri, MainActivity::class.java.name, resolved?.activityInfo?.name)
        }
    }
}
