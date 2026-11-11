package app.luma.core.ml.models.backend

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * TFLite metadata parsing, driven by a hand-built flatbuffer (no model bytes, no inference). The
 * `Model`/`SubGraph`/`Tensor`/`SignatureDef` layout written here is the part of `schema.fbs` the
 * reader depends on, so a schema-index mistake fails a JVM test instead of a device run.
 */
class TfliteMetadataTest {
    @Test
    fun readsTensorNamesShapesAndTypes() {
        val graph =
            parse(
                "graphA.tflite",
                ModelSpec(
                    tensors =
                        listOf(
                            TensorSpec("images", intArrayOf(1, 3, 384, 384)),
                            TensorSpec("enc_class", intArrayOf(1, 576, 91)),
                            TensorSpec("enc_coord", intArrayOf(1, 576, 4)),
                            TensorSpec("memory", intArrayOf(1, 576, 256), TfTensor.TYPE_FLOAT16),
                        ),
                    inputs = listOf(0),
                    outputs = listOf(1, 2, 3),
                ),
            )

        assertEquals("", graph.signatureKey)
        assertEquals(0, graph.subgraphIndex)
        assertEquals(listOf("images"), graph.inputs.map { it.name })
        assertArrayEquals(intArrayOf(1, 3, 384, 384), graph.inputs[0].shape)
        assertEquals(TfTensor.TYPE_FLOAT32, graph.inputs[0].type)
        assertEquals(442_368, graph.inputs[0].elements)
        assertEquals(listOf("enc_class", "enc_coord", "memory"), graph.outputs.map { it.name })
        assertEquals(256, graph.outputs[2].shape[2])
        assertEquals(TfTensor.TYPE_FLOAT16, graph.outputs[2].type)
        assertEquals(147_456, graph.outputs[2].elements)
    }

    @Test
    fun signatureNamesWinOverSubgraphTensorNames() {
        val graph =
            parse(
                "graphB.tflite",
                ModelSpec(
                    tensors =
                        listOf(
                            TensorSpec("serving_default_memory:0", intArrayOf(1, 576, 256)),
                            TensorSpec("PartitionedCall:0", intArrayOf(1, 300, 4)),
                        ),
                    inputs = listOf(0),
                    outputs = listOf(1),
                    signature =
                        SignatureSpec(
                            key = "serving_default",
                            inputs = listOf("memory" to 0),
                            outputs = listOf("boxes" to 1),
                        ),
                ),
            )

        assertEquals("serving_default", graph.signatureKey)
        assertEquals("memory", graph.inputs.single().name)
        assertEquals("boxes", graph.outputs.single().name)
        // Shape and type still come from the mapped subgraph tensor.
        assertArrayEquals(intArrayOf(1, 576, 256), graph.inputs.single().shape)
        assertArrayEquals(intArrayOf(1, 300, 4), graph.outputs.single().shape)
    }

    @Test
    fun corruptBytesAreReportedWithTheFileName() {
        val file = write("broken.tflite", ByteArray(64) { (it * 7 + 3).toByte() })
        try {
            TfliteMetadata.read(file)
            fail("garbage must not parse as a graph")
        } catch (expected: IllegalStateException) {
            assertTrue(expected.message!!.contains("broken.tflite"))
        }
    }

    @Test
    fun emptyFileIsRejected() {
        val file = write("empty.tflite", ByteArray(0))
        try {
            TfliteMetadata.read(file)
            fail("a 0-byte file has no metadata")
        } catch (expected: IllegalArgumentException) {
            assertTrue(expected.message!!.contains("empty.tflite"))
        }
    }

    private fun parse(name: String, spec: ModelSpec): TfGraph =
        TfliteMetadata.read(write(name, encode(spec)))

    private fun write(name: String, bytes: ByteArray): File {
        val dir = Files.createTempDirectory("tflite-meta").toFile()
        dir.deleteOnExit()
        val file = File(dir, name)
        file.writeBytes(bytes)
        return file
    }
}

private class TensorSpec(val name: String, val shape: IntArray, val type: Int = 0)

private class SignatureSpec(
    val key: String,
    val inputs: List<Pair<String, Int>>,
    val outputs: List<Pair<String, Int>>,
)

private class ModelSpec(
    val tensors: List<TensorSpec>,
    val inputs: List<Int>,
    val outputs: List<Int>,
    val signature: SignatureSpec? = null,
)

// ---- Minimal flatbuffer writer (write-then-patch; every reference points forward) ----

private class Fb {
    private val out = ArrayList<Byte>(512)

    fun size(): Int = out.size

    fun align(n: Int) {
        while (out.size % n != 0) out.add(0)
    }

    fun putU32(v: Int) {
        for (i in 0..3) out.add(((v ushr (8 * i)) and 0xff).toByte())
    }

    fun putU16(v: Int) {
        out.add((v and 0xff).toByte())
        out.add(((v ushr 8) and 0xff).toByte())
    }

    fun putByte(v: Int) {
        out.add(v.toByte())
    }

    fun patchU32(pos: Int, v: Int) {
        for (i in 0..3) out[pos + i] = ((v ushr (8 * i)) and 0xff).toByte()
    }

    /** Reserves an aligned 4-byte slot and returns its position. */
    fun slot(): Int {
        align(4)
        val pos = out.size
        putU32(0)
        return pos
    }

    fun bytes(): ByteArray = ByteArray(out.size) { out[it] }
}

private class VecRef(val pos: Int, val elems: IntArray)

private fun Fb.uoffsetVector(count: Int): VecRef {
    align(4)
    val pos = size()
    putU32(count)
    val elems = IntArray(count)
    for (i in 0 until count) elems[i] = slot()
    return VecRef(pos, elems)
}

private fun Fb.intVector(values: IntArray): Int {
    align(4)
    val pos = size()
    putU32(values.size)
    for (v in values) putU32(v)
    return pos
}

private fun Fb.string(value: String): Int {
    align(4)
    val pos = size()
    val bytes = value.toByteArray(Charsets.UTF_8)
    putU32(bytes.size)
    for (b in bytes) putByte(b.toInt())
    putByte(0)
    return pos
}

/** A table under construction; the vtable is written after the table (negative `soffset`). */
private class Table(private val fb: Fb, fields: Int) {
    private val count = fields
    private val offsets = IntArray(fields)
    val pos: Int

    init {
        fb.align(4)
        pos = fb.size()
        fb.putU32(0)
    }

    fun u32(field: Int, value: Int) {
        fb.patchU32(slot(field), value)
    }

    fun uoffset(field: Int): Int = slot(field)

    fun byte(field: Int, value: Int) {
        offsets[field] = fb.size() - pos
        fb.putByte(value)
    }

    fun end() {
        val tableSize = fb.size() - pos
        fb.align(2)
        val vtable = fb.size()
        fb.putU16(4 + 2 * count)
        fb.putU16(tableSize)
        for (i in 0 until count) fb.putU16(offsets[i])
        fb.patchU32(pos, pos - vtable)
    }

    private fun slot(field: Int): Int {
        fb.align(4)
        offsets[field] = fb.size() - pos
        return fb.slot()
    }
}

private fun encode(spec: ModelSpec): ByteArray {
    val fb = Fb()
    fb.align(4)
    val root = fb.slot()

    // Model: version(0), subgraphs(2), signature_defs(7).
    val model = Table(fb, 8)
    model.u32(0, 3)
    val subgraphs = model.uoffset(2)
    val signatures = model.uoffset(7)
    model.end()

    // SubGraph: tensors(0), inputs(1), outputs(2).
    val subgraphVec = fb.uoffsetVector(1)
    val subgraph = Table(fb, 3)
    val tensors = subgraph.uoffset(0)
    val inputs = subgraph.uoffset(1)
    val outputs = subgraph.uoffset(2)
    subgraph.end()
    fb.patchU32(subgraphVec.elems[0], subgraph.pos - subgraphVec.elems[0])
    fb.patchU32(subgraphs, subgraphVec.pos - subgraphs)

    // Tensor: shape(0), type(1), name(3).
    val tensorVec = fb.uoffsetVector(spec.tensors.size)
    fb.patchU32(tensors, tensorVec.pos - tensors)
    for ((i, tensorSpec) in spec.tensors.withIndex()) {
        val tensor = Table(fb, 4)
        val shape = tensor.uoffset(0)
        tensor.byte(1, tensorSpec.type)
        val name = tensor.uoffset(3)
        tensor.end()
        fb.patchU32(tensorVec.elems[i], tensor.pos - tensorVec.elems[i])
        val shapePos = fb.intVector(tensorSpec.shape)
        fb.patchU32(shape, shapePos - shape)
        val namePos = fb.string(tensorSpec.name)
        fb.patchU32(name, namePos - name)
    }

    val inputsPos = fb.intVector(spec.inputs.toIntArray())
    fb.patchU32(inputs, inputsPos - inputs)
    val outputsPos = fb.intVector(spec.outputs.toIntArray())
    fb.patchU32(outputs, outputsPos - outputs)

    // SignatureDef: inputs(0), outputs(1), signature_key(2), subgraph_index(3).
    spec.signature?.let { signature ->
        val signatureVec = fb.uoffsetVector(1)
        fb.patchU32(signatures, signatureVec.pos - signatures)
        val def = Table(fb, 4)
        val signatureInputs = def.uoffset(0)
        val signatureOutputs = def.uoffset(1)
        val key = def.uoffset(2)
        def.u32(3, 0)
        def.end()
        fb.patchU32(signatureVec.elems[0], def.pos - signatureVec.elems[0])
        val mapInputs = writeMaps(fb, signature.inputs)
        fb.patchU32(signatureInputs, mapInputs - signatureInputs)
        val mapOutputs = writeMaps(fb, signature.outputs)
        fb.patchU32(signatureOutputs, mapOutputs - signatureOutputs)
        val keyPos = fb.string(signature.key)
        fb.patchU32(key, keyPos - key)
    }

    fb.patchU32(root, model.pos)
    return fb.bytes()
}

/** TensorMap: name(0), tensor_index(1). Returns the vector position. */
private fun writeMaps(fb: Fb, maps: List<Pair<String, Int>>): Int {
    val vec = fb.uoffsetVector(maps.size)
    for ((i, entry) in maps.withIndex()) {
        val map = Table(fb, 2)
        val name = map.uoffset(0)
        map.u32(1, entry.second)
        map.end()
        fb.patchU32(vec.elems[i], map.pos - vec.elems[i])
        val namePos = fb.string(entry.first)
        fb.patchU32(name, namePos - name)
    }
    return vec.pos
}
