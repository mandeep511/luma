package app.luma.feature.people.ui

/**
 * Test hook for recomposition counts (performance-audit.md: "verify with recomposition counts").
 * A null check per composition in production; tests install [listener].
 */
internal object PeopleProbe {
    const val ROOT = "people.root"
    const val COVER = "people.cover"
    const val STATUS = "people.status"

    @Volatile var listener: ((String) -> Unit)? = null

    fun hit(name: String) {
        listener?.invoke(name)
    }
}
