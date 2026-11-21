package app.luma.core.ml.models.backend

import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import com.google.ai.edge.litert.TensorType
import java.io.File

/**
 * LiteRT `CompiledModel` with several named float inputs and outputs — the shape RF-DETR's split
 * export needs (graph A: one input, three outputs; graph B: two inputs, two outputs).
 *
 * Tensors are bound **by name**, never by index: names and shapes come from the flatbuffer
 * ([TfliteMetadata]) and every name/shape/element type is then verified against the compiled model
 * (`getInputTensorType`, `getInputBufferRequirements`, ...) before a buffer is created. A misnamed
 * or reordered export therefore fails here with a precise message instead of silently feeding the
 * wrong tensor.
 *
 * CPU only, matching the runtime's "CPU until GPU parity passes" policy; [gpu] exists so a later
 * qualifier can flip one flag per graph without touching call sites. Buffers are reused across
 * [run] calls, so this class is not thread-safe: callers synchronize on the owning slot, exactly as
 * the existing single-input [LiteRtRunner] is used.
 */
class MultiTensorRunner(path: String, gpu: Boolean = false) : AutoCloseable {
    /**
     * Flatbuffer I/O description; names are signature names when the model declares a signature.
     */
    val graph: TfGraph = TfliteMetadata.read(File(path))

    private val signature: String = graph.signatureKey
    private val fileName: String = File(path).name
    private val model: CompiledModel
    private val inputBuffers: Map<String, TensorBuffer>
    private val outputBuffers: Map<String, TensorBuffer>

    init {
        model =
            CompiledModel.create(
                path,
                CompiledModel.Options(if (gpu) Accelerator.GPU else Accelerator.CPU),
                // Both RF-DETR graphs must share the process anchor. A short-lived default
                // environment can tear down accelerator registration during residency churn.
                ProcessLiteRtEnvironment.instance,
            )
        try {
            inputBuffers = buffers(graph.inputs, input = true)
            outputBuffers = buffers(graph.outputs, input = false)
        } catch (t: Throwable) {
            runCatching { model.close() }
            throw t
        }
    }

    val inputs: List<TfTensor>
        get() = graph.inputs

    val outputs: List<TfTensor>
        get() = graph.outputs

    /**
     * Writes every input, runs once, and returns every output as fp32 by name. [feeds] must cover
     * all inputs exactly: a missing or unknown name is a caller bug, not a degraded run.
     */
    fun run(feeds: Map<String, FloatArray>): Map<String, FloatArray> {
        val unknown = feeds.keys - inputBuffers.keys
        require(unknown.isEmpty()) { "$fileName: unknown input(s) $unknown" }
        for (t in graph.inputs) {
            val data = feeds[t.name] ?: throw IllegalArgumentException("missing input ${t.name}")
            require(data.size == t.elements) {
                "input ${t.name} wants ${t.elements} floats, got ${data.size}"
            }
            inputBuffers.getValue(t.name).writeFloat(data)
        }
        model.run(inputBuffers, outputBuffers, signature)
        val out = LinkedHashMap<String, FloatArray>(graph.outputs.size)
        for (t in graph.outputs) out[t.name] = outputBuffers.getValue(t.name).readFloat()
        return out
    }

    override fun close() {
        for (buffer in inputBuffers.values) runCatching { buffer.close() }
        for (buffer in outputBuffers.values) runCatching { buffer.close() }
        runCatching { model.close() }
    }

    private fun buffers(
        tensors: List<TfTensor>,
        input: Boolean,
    ): Map<String, TensorBuffer> {
        val created = LinkedHashMap<String, TensorBuffer>(tensors.size)
        try {
            for (t in tensors) {
                verify(t, input)
                created[t.name] =
                    if (input) model.createInputBuffer(t.name, signature)
                    else model.createOutputBuffer(t.name, signature)
            }
        } catch (t: Throwable) {
            for (buffer in created.values) runCatching { buffer.close() }
            throw t
        }
        return created
    }

    /** Cross-checks the flatbuffer declaration against what the compiled model actually exposes. */
    private fun verify(t: TfTensor, input: Boolean) {
        val type =
            if (input) model.getInputTensorType(t.name, signature)
            else model.getOutputTensorType(t.name, signature)
        require(type.elementType == TensorType.ElementType.FLOAT) {
            "${t.describe()} is ${type.elementType}; the RF-DETR runner only binds fp32 activations " +
                "(fp16 weights are fine, fp16 I/O is not)"
        }
        val dims = type.layout?.dimensions ?: emptyList<Int>()
        if (dims.isNotEmpty()) {
            require(dims.size == t.shape.size && dims.indices.all { dims[it] == t.shape[it] }) {
                "shape mismatch for ${t.name}: flatbuffer ${t.shape.toList()} vs compiled $dims"
            }
        }
        val requirements =
            if (input) model.getInputBufferRequirements(t.name, signature)
            else model.getOutputBufferRequirements(t.name, signature)
        require(requirements.bufferSize == t.elements * 4) {
            "${t.name} declares ${t.elements} floats but the compiled buffer is " +
                "${requirements.bufferSize} B"
        }
    }
}
