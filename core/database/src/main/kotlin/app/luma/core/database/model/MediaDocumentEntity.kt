package app.luma.core.database.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * Semantic document likelihood for one source revision, derived from the image's Gemma vector.
 * OCR text is independent evidence, not the definition of a document. A changed file invalidates
 * this row through `media_analysis_revision`; it is never reused for the new contents.
 */
@Entity(tableName = "media_documents", indices = [Index("media_id"), Index("score")])
data class MediaDocumentEntity(
    @PrimaryKey @ColumnInfo(name = "media_id") val mediaId: Long,
    val revision: Long,
    /** Cosine similarity to the physical-document probe, unit-length vectors. */
    val score: Float,
    /** [score] minus similarity to the ordinary-photo/screenshot probe. */
    val margin: Float,
    /** Embedding/probe identity, not just a model filename. */
    val model: String,
    @ColumnInfo(name = "updated_at") val updatedAtMillis: Long,
)
