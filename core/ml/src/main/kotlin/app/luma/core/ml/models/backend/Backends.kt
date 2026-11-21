package app.luma.core.ml.models.backend

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.util.Half
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.TensorBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer

// Vendor API surface lives only in this file (plus EmbeddingGemmaSlot / MagicTouchSegmenter), so
// a runtime upgrade that renames something touches one place.

/** A float tensor with its shape. */
class Tensor(val data: FloatArray, val shape: LongArray)

/** ONNX Runtime session on CPU (XNNPACK when available). Created on the slot's lane thread. */
class OnnxRunner(path: String, threads: Int = 2) : AutoCloseable {
    private val env: OrtEnvironment = OrtEnvironment.getEnvironment()
    private val session: OrtSession

    init {
        OrtSession.SessionOptions().use { opts ->
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            // XNNPACK owns its compute pool. ORT's default spinning pool otherwise competes
            // with it and with semantic GPU submission on a thermally constrained phone.
            opts.addConfigEntry("session.intra_op.allow_spinning", "0")
            opts.addConfigEntry("session.inter_op.allow_spinning", "0")
            val xnnpack = runCatching {
                opts.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
            }
                .isSuccess
            // Keep a useful threaded fallback when this AAR/device has no XNNPACK provider.
            opts.setIntraOpNumThreads(if (xnnpack) 1 else threads)
            session = env.createSession(path, opts)
            android.util.Log.i(
                "LumaBackend",
                "ONNX CPU xnnpack=$xnnpack computeThreads=$threads spinning=false",
            )
        }
    }

    val inputNames: List<String> = session.inputNames.toList()
    val outputNames: List<String> = session.outputNames.toList()

    private fun typeOf(name: String): OnnxJavaType? =
        (session.inputInfo[name]?.info as? TensorInfo)?.type

    fun inputShape(name: String): LongArray? = (session.inputInfo[name]?.info as? TensorInfo)?.shape

    /**
     * Runs with float inputs (converted to fp16 when the graph wants fp16) and int64 inputs.
     * Returns every output as fp32.
     */
    // The fp16 values are serialized as raw 16-bit bits into an ONNX input buffer.
    @android.annotation.SuppressLint("HalfFloat")
    fun run(
        floats: Map<String, Tensor>,
        longs: Map<String, Pair<LongArray, LongArray>> = emptyMap(),
    ): Map<String, Tensor> {
        val created = ArrayList<OnnxTensor>(floats.size + longs.size)
        try {
            val feed = HashMap<String, OnnxTensor>()
            for ((name, t) in floats) {
                val tensor =
                    if (typeOf(name) == OnnxJavaType.FLOAT16) {
                        val bb =
                            ByteBuffer.allocateDirect(t.data.size * 2)
                                .order(ByteOrder.nativeOrder())
                        for (v in t.data) bb.putShort(Half.toHalf(v))
                        bb.flip()
                        OnnxTensor.createTensor(env, bb, t.shape, OnnxJavaType.FLOAT16)
                    } else {
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(t.data), t.shape)
                    }
                created += tensor
                feed[name] = tensor
            }
            for ((name, v) in longs) {
                val tensor = OnnxTensor.createTensor(env, LongBuffer.wrap(v.first), v.second)
                created += tensor
                feed[name] = tensor
            }
            session.run(feed).use { result ->
                val out = HashMap<String, Tensor>()
                for (i in 0 until result.size()) {
                    val value = result.get(i) as? OnnxTensor ?: continue
                    val fb = value.floatBuffer
                    val arr = FloatArray(fb.remaining())
                    fb.get(arr)
                    out[outputNames[i]] = Tensor(arr, (value.info as TensorInfo).shape)
                }
                return out
            }
        } finally {
            for (t in created) t.close()
        }
    }

    override fun close() {
        session.close()
    }
}

/** LiteRT CompiledModel with one float input and float outputs. */
class LiteRtRunner(path: String, gpu: Boolean, fp32: Boolean = true) : AutoCloseable {
    private val model: CompiledModel =
        CompiledModel.create(
            path,
            CompiledModel.Options(if (gpu) Accelerator.GPU else Accelerator.CPU).apply {
                if (gpu && fp32) {
                    // PP-OCR's publisher validates Android GPU with FP32 GPU options. Requesting
                    // the accelerator without them makes a GPU claim false.
                    gpuOptions =
                        CompiledModel.GpuOptions(
                            precision = CompiledModel.GpuOptions.Precision.FP32
                        )
                }
            },
            ProcessLiteRtEnvironment.instance,
        )
    private val inputs: List<TensorBuffer> = model.createInputBuffers()
    private val outputs: List<TensorBuffer> = model.createOutputBuffers()

    /** Writes [input] to input 0, runs, and returns output [index] (readback included). */
    fun run(input: FloatArray, index: Int = 0): FloatArray {
        inputs[0].writeFloat(input)
        model.run(inputs, outputs)
        return outputs[index].readFloat()
    }

    override fun close() {
        for (b in inputs) b.close()
        for (b in outputs) b.close()
        model.close()
    }
}
