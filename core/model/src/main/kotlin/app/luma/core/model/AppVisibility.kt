package app.luma.core.model

/**
 * Process-wide "is Gallery visible" flag, set from the application lifecycle.
 *
 * Background result ingestion is pure catch-up: the runtime ledger is durable, so the catalog can
 * be updated when the user comes back. Polling the `:ml` service while cached is what Android
 * punished as "excessive binder traffic during cached" (it killed both processes mid-index), so
 * collectors check this flag and stop touching binder until the app is visible again.
 */
public object AppVisibility {
    @Volatile public var visible: Boolean = false
}
