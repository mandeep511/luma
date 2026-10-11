package app.luma.app.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** A token, never a continuation or URI, is the picker task's saveable navigation identity. */
@Serializable data class CatalogPhotoPickRoute(val token: Long) : NavKey
