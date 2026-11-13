package app.luma.feature.memories.reminders

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import app.luma.core.model.MemoryNotification
import app.luma.feature.memories.FakeMemoriesRepository
import app.luma.feature.memories.MemoryFixtures
import app.luma.feature.memories.state.MemoriesReminderSettings
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MemoriesNotifierTest {
    private lateinit var app: Application
    private lateinit var settings: MemoriesReminderSettings

    @Before
    fun setUp() =
        kotlinx.coroutines.test.runTest {
            app = RuntimeEnvironment.getApplication()
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            settings = MemoriesReminderSettings(app)
            settings.reset()
        }

    @After fun tearDown() = kotlinx.coroutines.test.runTest { settings.reset() }

    private fun at(hour: Int): Long =
        ZonedDateTime.of(2026, 11, 14, hour, 0, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()

    private fun readyRepository(): FakeMemoriesRepository {
        val repo = FakeMemoriesRepository()
        repo.notification =
            MemoryNotification.Ready(
                card = MemoryFixtures.card(),
                neutralTitle = "A memory from 2021",
                items = MemoryFixtures.story().items,
            )
        return repo
    }

    @Test
    fun optInOff_postsNothingAndCreatesNoChannel() = runTest {
        val posted =
            MemoriesNotifier.postAnniversary(app, readyRepository(), at(10), ZoneId.of("UTC"))
        assertFalse(posted)
        val manager = app.getSystemService(NotificationManager::class.java)
        assertNull(manager.getNotificationChannel(MemoriesNotifier.CHANNEL_ID))
        assertEquals(0, shadowOf(manager).size())
    }

    @Test
    fun enabled_postsOnePrivateLowAnniversary() = runTest {
        settings.setEnabled(true)
        val posted =
            MemoriesNotifier.postAnniversary(app, readyRepository(), at(10), ZoneId.of("UTC"))
        assertTrue(posted)
        val manager = app.getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(MemoriesNotifier.CHANNEL_ID)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertEquals(Notification.VISIBILITY_PRIVATE, channel.lockscreenVisibility)
        val notification =
            shadowOf(manager).getNotification(MemoryFixtures.card().id.value.hashCode())
        assertNotNull(notification)
        assertEquals(Notification.VISIBILITY_PRIVATE, notification.visibility)
        assertNotNull(notification.publicVersion)
        val text = notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        assertTrue(text.contains("photos"))
        val saved = shadowOf(notification.contentIntent).savedIntent
        assertEquals(
            "gallery://memories/story/on_this_day%3A2026-11-14",
            saved.data.toString(),
        )
    }

    @Test
    fun quietHours_postNothing() = runTest {
        settings.setEnabled(true)
        assertFalse(
            MemoriesNotifier.postAnniversary(app, readyRepository(), at(21), ZoneId.of("UTC"))
        )
        assertFalse(
            MemoriesNotifier.postAnniversary(app, readyRepository(), at(7), ZoneId.of("UTC"))
        )
    }

    @Test
    fun weeklyCap_blocksTheSecondAnniversary() = runTest {
        settings.setEnabled(true)
        settings.markPosted("on_this_day:2026-11-14", at(10))
        assertFalse(
            MemoriesNotifier.postAnniversary(app, readyRepository(), at(10), ZoneId.of("UTC"))
        )
    }
}
