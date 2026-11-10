package app.luma.core.data

import android.graphics.Bitmap
import app.luma.core.data.ml.UnavailableMlGateway
import app.luma.core.data.util.Clock
import app.luma.core.data.util.UndoRegistry
import app.luma.core.data.wardrobe.EncryptedReferencePhotoStore
import app.luma.core.data.wardrobe.ReferenceCipher
import app.luma.core.database.model.ReferencePhotoEntity
import app.luma.core.media.image.ImageRecoder
import app.luma.core.model.ReferencePhotoId
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReferenceThumbnailTest {
    @Test
    fun privateThumbnailIsBoundedAndRejectsStaleOrRemovedReferences() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val cipher =
            object : ReferenceCipher {
                private val key = SecretKeySpec(ByteArray(16) { (it + 1).toByte() }, "AES")

                override fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray =
                    crypt(Cipher.ENCRYPT_MODE, plain, associatedData)

                override fun decrypt(cipher: ByteArray, associatedData: ByteArray): ByteArray =
                    crypt(Cipher.DECRYPT_MODE, cipher, associatedData)

                private fun crypt(mode: Int, bytes: ByteArray, ad: ByteArray): ByteArray =
                    Cipher.getInstance("AES/GCM/NoPadding").run {
                        init(mode, key, GCMParameterSpec(128, ByteArray(12)))
                        updateAAD(ad)
                        doFinal(bytes)
                    }
            }
        val filename = "thumbnail-test-${UUID.randomUUID()}.enc"
        val file = File(context.noBackupFilesDir, "reference/$filename")
        file.parentFile!!.mkdirs()
        TestCatalog().use { catalog ->
            val row =
                ReferencePhotoEntity(91, 0, 123, 2048, 1024, filename, null, false, 1, 1, null)
            catalog.db.wardrobeDao().insertReference(row)
            val bitmap = Bitmap.createBitmap(2048, 1024, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.RED)
            val plain =
                ByteArrayOutputStream().use { output ->
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, output))
                    output.toByteArray()
                }
            bitmap.recycle()
            val sealed = cipher.encrypt(plain, "reference:91:123".encodeToByteArray())
            file.writeBytes(sealed)
            val store =
                EncryptedReferencePhotoStore(
                    context,
                    catalog.db,
                    ImageRecoder(context, Dispatchers.IO),
                    cipher,
                    UnavailableMlGateway(),
                    UndoRegistry(),
                    Clock { 1 },
                    scope,
                    Dispatchers.IO,
                )
            try {
                val thumbnail = store.openThumbnail(ReferencePhotoId(91), 123)
                assertNotNull(thumbnail)
                assertEquals(256, thumbnail!!.width)
                assertEquals(128, thumbnail.height)
                assertNull(store.openThumbnail(ReferencePhotoId(91), 122))
                assertNull(store.openThumbnail(ReferencePhotoId(999), 123))
                catalog.db.wardrobeDao().updateReference(row.copy(removedAtMillis = 2))
                assertNull(store.openThumbnail(ReferencePhotoId(91), 123))
                assertTrue(file.readBytes().contentEquals(sealed))
                assertEquals(
                    listOf(filename),
                    file.parentFile!!
                        .listFiles()!!
                        .filter { it.name.startsWith("thumbnail-test-") }
                        .map { it.name },
                )
            } finally {
                scope.cancel()
                file.delete()
            }
        }
    }
}
