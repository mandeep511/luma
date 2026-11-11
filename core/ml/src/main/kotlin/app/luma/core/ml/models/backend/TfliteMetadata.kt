package app.luma.core.ml.models.backend

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * One input or output tensor of a TFLite graph, addressed the way LiteRT's `CompiledModel` names it.
 *
 * [name] is the signature `TensorMap` name when the model declares a signature, otherwise the
 * subgraph tensor name; [shape] and [type] always come from the subgraph tensor the signature maps
 * to. LiteRT 2.3 exposes no way to enumerate tensor names (only `getInputTensorType(name, ...)`),
 * so the names and shapes are read from the flatbuffer here and every name is then verified
 * against the compiled model in [MultiTensorRunner].
 */
class TfTensor(
    /** Tensor index inside the subgraph (the model's own ordering, never used to bind I/O). */
    val index: Int,
    val name: String,
    val shape: IntArray,
    /** TFLite `TensorType`: 0 FLOAT32, 1 FLOAT16, 2 INT32, 3 UINT8, ... */
    val type: Int,
) {
    /** Element count; `-1` for a dynamic shape, which RF-DETR graphs never have. */
    val elements: Int =
        if (shape.any { it <= 0 }) -1 else shape.fold(1) { acc, dim -> acc * dim }

    val isFloat32: Boolean
        get() = type == TYPE_FLOAT32

    fun describe(): String = "$name[${shape.joinToString(",")}] type=$type"

    override fun toString(): String = describe()

    companion object {
        const val TYPE_FLOAT32: Int = 0
        const val TYPE_FLOAT16: Int = 1
        const val TYPE_INT32: Int = 2
    }
}

/**
 * The I/O of one TFLite subgraph. When the model declares `signature_defs`, [inputs]/[outputs]
 * carry the signature names and [signatureKey] is the key to pass to `CompiledModel`; otherwise
 * [signatureKey] is empty (the default signature) and the names are the subgraph tensor names.
 */
class TfGraph(
    val inputs: List<TfTensor>,
    val outputs: List<TfTensor>,
    val signatureKey: String,
    val subgraphIndex: Int,
)

/**
 * Minimal read-only TFLite flatbuffer reader for graph metadata (schema.fbs `Model` -> `SubGraph`
 * -> `Tensor`, plus `SignatureDef`/`TensorMap`). It never loads weights or runs inference, so it
 * costs one mmap instead of a second copy of a 48 MB graph — which matters in the `:ml` process.
 *
 * Fields used: Model.version(0), subgraphs(2), signature_defs(7); SubGraph.tensors(0),
 * inputs(1), outputs(2); Tensor.shape(0), type(1), name(3); SignatureDef.inputs(0), outputs(1),
 * signature_key(2), subgraph_index(3); TensorMap.name(0), tensor_index(1).
 */
object TfliteMetadata {
    fun read(file: File, subgraphIndex: Int = 0): TfGraph {
        val size = file.length()
        require(size >= 16) { "truncated TFLite file: ${file.name} ($size B)" }
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val buffer =
                    raf.channel
                        .map(FileChannel.MapMode.READ_ONLY, 0, size)
                        .order(ByteOrder.LITTLE_ENDIAN)
                Reader(buffer, file.name).graph(subgraphIndex)
            }
        } catch (e: IllegalStateException) {
            throw e
        } catch (e: Exception) {
            throw IllegalStateException(
                "cannot read TFLite metadata from ${file.name}: ${e.message}",
                e,
            )
        }
    }

    private const val F_SUBGRAPHS = 2
    private const val F_SIGNATURES = 7
    private const val S_TENSORS = 0
    private const val S_INPUTS = 1
    private const val S_OUTPUTS = 2
    private const val T_SHAPE = 0
    private const val T_TYPE = 1
    private const val T_NAME = 3
    private const val G_INPUTS = 0
    private const val G_OUTPUTS = 1
    private const val G_KEY = 2
    private const val G_SUBGRAPH = 3

    private class Signature(
        val key: String,
        val subgraphIndex: Int,
        val inputs: List<TensorMap>,
        val outputs: List<TensorMap>,
    )

    private class TensorMap(val name: String, val tensorIndex: Int)

    private class Reader(private val b: ByteBuffer, private val fileName: String) {
        fun graph(defaultSubgraph: Int): TfGraph {
            val model = tableAt(0)
            val signature = signature(model)
            val sgIndex = signature?.subgraphIndex ?: defaultSubgraph
            val subgraphs = vector(model, F_SUBGRAPHS) ?: fail("model has no subgraphs")
            if (sgIndex !in 0 until subgraphs.size) {
                fail("subgraph $sgIndex out of range (${subgraphs.size})")
            }
            val subgraph = tableAt(subgraphs.at(sgIndex))
            val tensors = vector(subgraph, S_TENSORS) ?: fail("subgraph $sgIndex has no tensors")
            val all = ArrayList<TfTensor>(tensors.size)
            for (i in 0 until tensors.size) {
                val t = tableAt(tensors.at(i))
                all += TfTensor(i, string(t, T_NAME), ints(t, T_SHAPE), scalarByte(t, T_TYPE))
            }
            val inputs =
                if (signature != null) mapped(signature.inputs, all)
                else indices(subgraph, S_INPUTS, all)
            val outputs =
                if (signature != null) mapped(signature.outputs, all)
                else indices(subgraph, S_OUTPUTS, all)
            if (inputs.isEmpty()) fail("graph declares no inputs")
            if (outputs.isEmpty()) fail("graph declares no outputs")
            return TfGraph(inputs, outputs, signature?.key ?: "", sgIndex)
        }

        private fun signature(model: Int): Signature? {
            val defs = vector(model, F_SIGNATURES) ?: return null
            if (defs.size == 0) return null
            val def = tableAt(defs.at(0))
            return Signature(
                key = string(def, G_KEY),
                subgraphIndex = scalarInt(def, G_SUBGRAPH),
                inputs = maps(def, G_INPUTS),
                outputs = maps(def, G_OUTPUTS),
            )
        }

        private fun maps(signature: Int, field: Int): List<TensorMap> {
            val vec = vector(signature, field) ?: return emptyList()
            return (0 until vec.size).map { i ->
                val map = tableAt(vec.at(i))
                TensorMap(string(map, 0), scalarInt(map, 1))
            }
        }

        private fun mapped(maps: List<TensorMap>, all: List<TfTensor>): List<TfTensor> =
            maps.map { map ->
                val t = all.getOrNull(map.tensorIndex)
                    ?: fail("signature tensor ${map.tensorIndex} out of range")
                TfTensor(t.index, map.name.ifEmpty { t.name }, t.shape, t.type)
            }

        private fun indices(subgraph: Int, field: Int, all: List<TfTensor>): List<TfTensor> {
            val vec = vector(subgraph, field) ?: return emptyList()
            return (0 until vec.size).map { i ->
                val index = b.getInt(vec.at(i))
                all.getOrNull(index) ?: fail("tensor index $index out of range")
            }
        }

        private fun ints(tablePos: Int, field: Int): IntArray {
            val vec = vector(tablePos, field) ?: return IntArray(0)
            return IntArray(vec.size) { b.getInt(vec.at(it)) }
        }

        private fun string(tablePos: Int, field: Int): String {
            val slot = field(tablePos, field)
            if (slot < 0) return ""
            val pos = slot + b.getInt(slot)
            val length = b.getInt(pos)
            if (length < 0 || length > b.capacity() - pos - 4) fail("bad string at $pos")
            return String(ByteArray(length) { b.get(pos + 4 + it) }, Charsets.UTF_8)
        }

        private fun scalarByte(tablePos: Int, field: Int): Int {
            val slot = field(tablePos, field)
            return if (slot < 0) 0 else b.get(slot).toInt() and 0xff
        }

        private fun scalarInt(tablePos: Int, field: Int): Int {
            val slot = field(tablePos, field)
            return if (slot < 0) 0 else b.getInt(slot)
        }

        /** Absolute position of a field, or -1 when the vtable has no slot for it. */
        private fun field(tablePos: Int, index: Int): Int {
            val vtable = tablePos - b.getInt(tablePos)
            if (vtable < 0 || vtable + 4 > b.capacity()) fail("bad vtable at $vtable")
            val vtableBytes = b.getShort(vtable).toInt() and 0xffff
            val slot = 4 + index * 2
            if (slot + 2 > vtableBytes) return -1
            val offset = b.getShort(vtable + slot).toInt() and 0xffff
            if (offset == 0) return -1
            val at = tablePos + offset
            if (at < 0 || at >= b.capacity()) fail("field $index out of bounds")
            return at
        }

        private fun vector(tablePos: Int, fieldIndex: Int): Vec? {
            val slot = field(tablePos, fieldIndex)
            if (slot < 0) return null
            val pos = slot + b.getInt(slot)
            val count = b.getInt(pos)
            if (count < 0 || pos + 4 + count * 4 > b.capacity()) fail("bad vector at $pos")
            return Vec(pos, count)
        }

        /** `uoffset` from [pos] to the table it references. */
        private fun tableAt(pos: Int): Int {
            val target = pos + b.getInt(pos)
            if (target < 0 || target + 4 > b.capacity()) fail("bad table offset at $pos")
            return target
        }

        private fun fail(message: String): Nothing =
            throw IllegalStateException("$message (${fileName})")
    }

    private class Vec(private val pos: Int, val size: Int) {
        fun at(i: Int): Int = pos + 4 + i * 4
    }
}
