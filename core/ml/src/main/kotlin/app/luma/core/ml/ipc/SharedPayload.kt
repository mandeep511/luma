package app.luma.core.ml.ipc

import android.os.Bundle
import android.os.SharedMemory
import android.system.OsConstants
import androidx.core.os.BundleCompat
import java.nio.ByteBuffer

/**
 * Payload transport for the `:ml` boundary (section 12): small payloads inline in the Bundle;
 * anything above [INLINE_MAX] (masks, big scopes, bulk plans) in a read-only [SharedMemory] region,
 * so Binder only ever carries a file descriptor and stays far below its 1 MB limit.
 */
object SharedPayload {
    const val INLINE_MAX: Int = 64 * 1024
    private const val K_INLINE = "b"
    private const val K_SHM = "shm"
    private const val K_LEN = "len"

    /** A packed Bundle. Close after the binder call: the receiver holds its own fd dup. */
    class Packed(val bundle: Bundle, private val shm: SharedMemory?) : AutoCloseable {
        override fun close() {
            shm?.close()
        }
    }

    fun pack(bytes: ByteArray): Packed {
        val b = Bundle(2)
        if (bytes.size <= INLINE_MAX) {
            b.putByteArray(K_INLINE, bytes)
            return Packed(b, null)
        }
        val shm = SharedMemory.create("luma-ml", bytes.size)
        val map = shm.mapReadWrite()
        try {
            map.put(bytes)
        } finally {
            SharedMemory.unmap(map)
        }
        shm.setProtect(OsConstants.PROT_READ)
        b.putParcelable(K_SHM, shm)
        b.putInt(K_LEN, bytes.size)
        return Packed(b, shm)
    }

    /** Decodes in place from the mapping (decoders copy what they keep), then unmaps. */
    fun <T> unpack(bundle: Bundle, decode: (ByteBuffer) -> T): T {
        bundle.getByteArray(K_INLINE)?.let {
            return decode(ByteBuffer.wrap(it))
        }
        val shm =
            checkNotNull(BundleCompat.getParcelable(bundle, K_SHM, SharedMemory::class.java)) {
                "missing payload"
            }
        try {
            val map = shm.mapReadOnly()
            try {
                map.limit(bundle.getInt(K_LEN, map.capacity()))
                return decode(map)
            } finally {
                SharedMemory.unmap(map)
            }
        } finally {
            shm.close()
        }
    }
}
