package app.luma.feature.viewer

import app.luma.core.model.MediaSort
import app.luma.core.model.ViewerOrigin
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Keeps serialization out of the pure domain module while restoring exact task identity. */
object ViewerOriginSerializer : KSerializer<ViewerOrigin> {
    @Serializable private data class Wire(val kind: String, val id: Long = 0, val sort: Int = 0)
    override val descriptor: SerialDescriptor = Wire.serializer().descriptor
    override fun serialize(encoder: Encoder, value: ViewerOrigin) {
        val wire = when (value) {
            is ViewerOrigin.All -> Wire("all", sort = value.sort.ordinal)
            is ViewerOrigin.Folder -> Wire("folder", value.id, value.sort.ordinal)
            is ViewerOrigin.Collection -> Wire("collection", value.id)
            is ViewerOrigin.Person -> Wire("person", value.id)
            ViewerOrigin.Documents -> Wire("documents")
            ViewerOrigin.Single -> Wire("single")
        }
        encoder.encodeSerializableValue(Wire.serializer(), wire)
    }
    override fun deserialize(decoder: Decoder): ViewerOrigin {
        val wire = decoder.decodeSerializableValue(Wire.serializer())
        val sort = MediaSort.entries.getOrNull(wire.sort) ?: throw SerializationException("Unknown viewer sort")
        return when (wire.kind) {
            "all" -> ViewerOrigin.All(sort)
            "folder" -> ViewerOrigin.Folder(wire.id, sort)
            "collection" -> ViewerOrigin.Collection(wire.id)
            "person" -> ViewerOrigin.Person(wire.id)
            "documents" -> ViewerOrigin.Documents
            "single" -> ViewerOrigin.Single
            else -> throw SerializationException("Unknown viewer origin")
        }
    }
}
