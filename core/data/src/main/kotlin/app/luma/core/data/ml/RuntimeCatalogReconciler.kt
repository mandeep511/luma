package app.luma.core.data.ml

/** Catalog authority over bounded runtime ID pages; no second persistent membership list. */
internal object RuntimeCatalogReconciler {
    data class Result(val checked: Int, val forgotten: Int, val complete: Boolean)

    suspend fun run(
        page: suspend (Long, Int) -> List<Long>?,
        visible: suspend (List<Long>) -> Set<Long>,
        forget: suspend (List<Long>) -> Unit,
        betweenPages: suspend () -> Unit = {},
        pageSize: Int = 512,
    ): Result {
        require(pageSize in 1..512)
        var after = 0L
        var checked = 0
        var forgotten = 0
        while (true) {
            val ids = page(after, pageSize) ?: return Result(checked, forgotten, false)
            if (ids.isEmpty()) return Result(checked, forgotten, true)
            require(
                ids.size <= pageSize &&
                    ids.first() > after &&
                    ids.zipWithNext().all { (a, b) -> a < b }
            ) {
                "Unordered runtime asset page"
            }
            val allowed = visible(ids)
            val missing = ids.filter { it !in allowed }
            if (missing.isNotEmpty()) forget(missing)
            checked += ids.size
            forgotten += missing.size
            after = ids.last()
            betweenPages()
        }
    }
}
