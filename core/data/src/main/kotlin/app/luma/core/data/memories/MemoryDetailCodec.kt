package app.luma.core.data.memories

import app.luma.core.model.MemoryDetail
import app.luma.core.model.MemoryGeo
import app.luma.core.model.MemoryStats
import app.luma.core.model.MemoryThemeInfo
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * One JSON column carries provider-specific structured detail (geo, year stats, theme). The
 * database stays schema-light; the model stays typed; unknown future fields are ignored.
 */
internal object MemoryDetailCodec {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class GeoDto(
        val key: String,
        val latitude: Double,
        val longitude: Double,
        val placeName: String? = null,
    )

    @Serializable
    private data class StatsDto(
        val photos: Int,
        val videos: Int,
        val days: Int,
        val places: Int? = null,
        val people: Int? = null,
        val partial: Boolean,
        val coverage: String,
    )

    @Serializable
    private data class ThemeDto(
        val id: String,
        val label: String,
        val confidence: Float,
    )

    @Serializable
    private data class DetailDto(
        val geo: GeoDto? = null,
        val stats: StatsDto? = null,
        val theme: ThemeDto? = null,
        val totalItems: Int? = null,
    )

    fun encode(detail: MemoryDetail?): String? {
        if (detail == null) return null
        val dto =
            DetailDto(
                geo =
                    detail.geo?.let {
                        GeoDto(it.key, it.latitude, it.longitude, it.placeName)
                    },
                stats =
                    detail.stats?.let {
                        StatsDto(
                            photos = it.photoCount,
                            videos = it.videoCount,
                            days = it.dayCount,
                            places = it.placeCount,
                            people = it.personCount,
                            partial = it.partial,
                            coverage = it.coverage,
                        )
                    },
                theme = detail.theme?.let { ThemeDto(it.id, it.label, it.confidence) },
                totalItems = detail.totalItems,
            )
        return json.encodeToString(DetailDto.serializer(), dto)
    }

    fun decode(value: String?): MemoryDetail? {
        if (value.isNullOrBlank()) return null
        return try {
            val dto = json.decodeFromString(DetailDto.serializer(), value)
            MemoryDetail(
                geo =
                    dto.geo?.let {
                        MemoryGeo(it.key, it.latitude, it.longitude, it.placeName)
                    },
                stats =
                    dto.stats?.let {
                        MemoryStats(
                            photoCount = it.photos,
                            videoCount = it.videos,
                            dayCount = it.days,
                            placeCount = it.places,
                            personCount = it.people,
                            partial = it.partial,
                            coverage = it.coverage,
                        )
                    },
                theme =
                    dto.theme?.let {
                        MemoryThemeInfo(it.id, it.label, it.confidence)
                    },
                totalItems = dto.totalItems,
            )
        } catch (_: Exception) {
            null
        }
    }
}
