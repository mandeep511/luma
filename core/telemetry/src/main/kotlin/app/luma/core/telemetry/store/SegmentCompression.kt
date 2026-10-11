package app.luma.core.telemetry.store

import app.luma.core.telemetry.codec.Block
import java.io.EOFException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.InflaterInputStream

/** Atomic segment rewrites with a fixed copy buffer, including still-active compressed periods. */
internal object SegmentCompression {
    fun compress(source: File) {
        val target =
            File(source.parentFile, source.name.removeSuffix(Layout.OPEN_EXT) + Layout.CLOSED_EXT)
        if (!target.exists())
            rewrite(target) { output -> source.inputStream().use { it.copyTo(output, 8192) } }
        Files.delete(source.toPath())
    }

    fun append(target: File, bytes: ByteArray, size: Int) {
        rewrite(target) { output ->
            InflaterInputStream(target.inputStream()).use { it.copyTo(output, 8192) }
            output.write(bytes, 0, size)
        }
    }

    /**
     * Keep the latest incomplete rollup's source frames so a restart can recover its exact totals.
     */
    fun trimOldest(target: File, byteBudget: Long, groupOf: (Long) -> Long): Boolean {
        var total = 0L
        var latestGroup = Long.MIN_VALUE
        var protectedBytes = 0L
        try {
            decoded(target).use { input ->
                while (true) {
                    val frame = header(input) ?: break
                    val timestamp = timestamp(input, frame)
                    val group = groupOf(timestamp.value)
                    if (group > latestGroup) {
                        latestGroup = group
                        protectedBytes = 0L
                    }
                    if (group == latestGroup) protectedBytes += frame.size
                    input.skipNBytes(frame.bodyBytes - timestamp.bytes.size + 4L)
                    total += frame.size
                }
            }
        } catch (_: IOException) {
            // An unreadable/torn segment must not be replaced with a partial rewrite.
            return false
        }
        val keepBytes = maxOf(byteBudget, protectedBytes)
        if (protectedBytes == 0L || total <= keepBytes) return false
        var removed = false
        rewrite(target) { output ->
            decoded(target).use { input ->
                var remaining = total
                var preserveSuffix = false
                val buffer = ByteArray(8192)
                while (true) {
                    val frame = header(input) ?: break
                    val timestamp = timestamp(input, frame)
                    if (
                        !preserveSuffix &&
                            remaining > keepBytes &&
                            groupOf(timestamp.value) < latestGroup
                    ) {
                        input.skipNBytes(frame.bodyBytes - timestamp.bytes.size + 4L)
                        remaining -= frame.size
                        removed = true
                    } else {
                        preserveSuffix = true
                        output.write(frame.bytes)
                        output.write(timestamp.bytes)
                        var bodyAndCrc = frame.bodyBytes - timestamp.bytes.size + 4L
                        while (bodyAndCrc > 0L) {
                            val count =
                                input.read(
                                    buffer,
                                    0,
                                    minOf(bodyAndCrc, buffer.size.toLong()).toInt(),
                                )
                            if (count < 0) throw EOFException("Torn telemetry frame")
                            output.write(buffer, 0, count)
                            bodyAndCrc -= count
                        }
                    }
                }
            }
        }
        return removed
    }

    private fun decoded(file: File): InputStream =
        InflaterInputStream(file.inputStream()).buffered(8192)

    private class Header(val bytes: ByteArray, val bodyBytes: Long) {
        val size: Long
            get() = bytes.size + bodyBytes + 4L
    }

    private class Timestamp(val bytes: ByteArray, val value: Long)

    private fun timestamp(input: InputStream, frame: Header): Timestamp {
        val bytes = ByteArray(10)
        var value = 0L
        for (index in bytes.indices) {
            if (index >= frame.bodyBytes) throw IOException("Missing telemetry window timestamp")
            val next = input.read()
            if (next < 0) throw EOFException("Torn telemetry window timestamp")
            bytes[index] = next.toByte()
            if (index == 9 && next > 1) throw IOException("Invalid telemetry window timestamp")
            value = value or ((next and 0x7F).toLong() shl (index * 7))
            if (next and 0x80 == 0) return Timestamp(bytes.copyOf(index + 1), value)
        }
        throw IOException("Invalid telemetry window timestamp")
    }

    /** Read framing only: retained encoded bodies and their CRCs are copied verbatim. */
    private fun header(input: InputStream): Header? {
        val magic = input.read()
        if (magic < 0) return null
        if (magic != Block.MAGIC) throw IOException("Invalid telemetry frame magic")
        val bytes = ByteArray(7)
        bytes[0] = magic.toByte()
        val version = input.read()
        if (version < 0) throw EOFException("Torn telemetry frame")
        bytes[1] = version.toByte()
        var length = 0L
        for (index in 0 until 5) {
            val value = input.read()
            if (value < 0) throw EOFException("Torn telemetry frame length")
            bytes[index + 2] = value.toByte()
            length = length or ((value and 0x7F).toLong() shl (index * 7))
            if (value and 0x80 == 0) {
                if (length > Int.MAX_VALUE) throw IOException("Oversized telemetry frame")
                return Header(bytes.copyOf(index + 3), length)
            }
        }
        throw IOException("Invalid telemetry frame length")
    }

    private fun rewrite(target: File, write: (OutputStream) -> Unit) {
        val temporary = File(target.parentFile, target.name + ".tmp")
        val deflater = Deflater(Deflater.BEST_COMPRESSION)
        try {
            FileOutputStream(temporary).use { file ->
                val compressed = DeflaterOutputStream(file, deflater, 8192)
                write(compressed)
                compressed.finish()
                compressed.flush()
                file.fd.sync()
            }
            try {
                Files.move(
                    temporary.toPath(),
                    target.toPath(),
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE,
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            deflater.end()
            temporary.delete()
        }
    }
}
