package app.luma.feature.editor.recipe

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Adjustments as a name -> value map: readable, and robust to parameters being added later. */
internal object AdjustmentsSerializer : KSerializer<Adjustments> {
    private val delegate = MapSerializer(String.serializer(), Float.serializer())
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: Adjustments) {
        val map = AdjustParam.entries.filter { value[it] != 0f }.associate { it.name to value[it] }
        encoder.encodeSerializableValue(delegate, map)
    }

    override fun deserialize(decoder: Decoder): Adjustments {
        val map = decoder.decodeSerializableValue(delegate)
        val values = FloatArray(Adjustments.Count)
        for ((k, v) in map) {
            val p = AdjustParam.entries.firstOrNull { it.name == k } ?: continue
            values[p.ordinal] = v
        }
        return Adjustments.of(values)
    }
}
