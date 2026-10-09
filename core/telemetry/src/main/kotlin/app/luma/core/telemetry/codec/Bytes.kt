package app.luma.core.telemetry.codec

import java.util.zip.CRC32

class CodecException(message: String) : RuntimeException(message)

/**
 * Growable output buffer with LEB128 varints and zigzag; reused between flushes (no per-flush
 * garbage).
 */
class ByteSink(initial: Int = 1024) {
    var buf = ByteArray(initial)
        private set

    var size = 0
        private set

    fun reset() {
        size = 0
    }

    private fun ensure(extra: Int) {
        if (size + extra > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, size + extra))
    }

    fun u8(v: Int) {
        ensure(1)
        buf[size++] = v.toByte()
    }

    /** Unsigned LEB128; negative values are written as 10-byte two's complement. */
    fun varint(value: Long) {
        ensure(10)
        var v = value
        while (v and 0x7FL.inv() != 0L) {
            buf[size++] = ((v and 0x7F) or 0x80).toByte()
            v = v ushr 7
        }
        buf[size++] = v.toByte()
    }

    fun varint(value: Int) = varint(value.toLong() and 0xFFFF_FFFFL)

    fun zigzag(v: Long) = varint((v shl 1) xor (v shr 63))

    /** Little-endian unsigned 32-bit. */
    fun u32(v: Long) {
        ensure(4)
        for (i in 0 until 4) buf[size++] = (v ushr (8 * i)).toByte()
    }

    fun bytes(src: ByteArray, off: Int = 0, len: Int = src.size) {
        ensure(len)
        System.arraycopy(src, off, buf, size, len)
        size += len
    }

    fun string(s: String) {
        val b = s.toByteArray(Charsets.UTF_8)
        varint(b.size)
        bytes(b)
    }

    fun toByteArray(): ByteArray = buf.copyOf(size)
}

class ByteSource(val buf: ByteArray, var pos: Int = 0, val end: Int = buf.size) {
    val remaining: Int
        get() = end - pos

    fun u8(): Int {
        if (pos >= end) throw CodecException("eof")
        return buf[pos++].toInt() and 0xFF
    }

    fun varint(): Long {
        var shift = 0
        var result = 0L
        while (true) {
            val b = u8()
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 63) throw CodecException("varint too long")
        }
    }

    fun varintInt(): Int {
        val v = varint()
        if (v < 0 || v > Int.MAX_VALUE) throw CodecException("int out of range: $v")
        return v.toInt()
    }

    fun zigzag(): Long {
        val v = varint()
        return (v ushr 1) xor -(v and 1)
    }

    fun u32(): Long {
        if (end - pos < 4) throw CodecException("eof")
        var v = 0L
        for (i in 0 until 4) v = v or ((buf[pos++].toLong() and 0xFF) shl (8 * i))
        return v
    }

    fun string(): String {
        val n = varintInt()
        if (n > remaining) throw CodecException("string past end")
        val s = String(buf, pos, n, Charsets.UTF_8)
        pos += n
        return s
    }
}

/**
 * `magic ver len body crc32` frames. The CRC covers magic through body, so a torn tail or a flipped
 * bit fails only its own frame; [scan] resynchronises on the next valid frame.
 */
object Framing {
    const val VERSION = 1

    fun write(out: ByteSink, magic: Int, version: Int, body: ByteSink) {
        val start = out.size
        out.u8(magic)
        out.u8(version)
        out.varint(body.size)
        out.bytes(body.buf, 0, body.size)
        val crc = CRC32()
        crc.update(out.buf, start, out.size - start)
        out.u32(crc.value)
    }

    class Frame(val version: Int, val bodyOffset: Int, val bodyLength: Int)

    /** All valid frames with [magic] in `buf[off, end)`, skipping corrupt or truncated spans. */
    fun scan(buf: ByteArray, magic: Int, off: Int = 0, end: Int = buf.size): List<Frame> {
        val out = ArrayList<Frame>()
        var pos = off
        val crc = CRC32()
        while (pos < end) {
            if ((buf[pos].toInt() and 0xFF) != magic) {
                pos++
                continue
            }
            val frame = tryParse(buf, pos, end, crc)
            if (frame == null) {
                pos++
            } else {
                out.add(frame.first)
                pos = frame.second
            }
        }
        return out
    }

    private fun tryParse(buf: ByteArray, pos: Int, end: Int, crc: CRC32): Pair<Frame, Int>? {
        try {
            val src = ByteSource(buf, pos + 1, end)
            val ver = src.u8()
            val len = src.varintInt()
            val bodyOff = src.pos
            if (len > end - bodyOff - 4) return null
            val bodyEnd = bodyOff + len
            crc.reset()
            crc.update(buf, pos, bodyEnd - pos)
            val stored = ByteSource(buf, bodyEnd, end).u32()
            if (stored != crc.value) return null
            return Frame(ver, bodyOff, len) to bodyEnd + 4
        } catch (_: CodecException) {
            return null
        }
    }
}
