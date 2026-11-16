package app.luma.core.database

import android.util.Log
import androidx.room3.RoomDatabase
import androidx.room3.withWriteTransaction
import java.lang.reflect.Field
import java.util.WeakHashMap
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * One owner for the catalog's writer behaviour.
 *
 * The catalog has a single writer connection. Two failure modes turned a starved writer into a
 * silent, permanent stall on device (16 November 2026): Room 3.0.3's pool default is
 * `PRINT_AND_RETRY`, so a write that cannot acquire the connection prints a stack trace and retries
 * forever instead of failing; and a transaction cancelled by a caller's deadline could abandon the
 * permit. Both are handled here, in one place, so no feature has to know about them:
 *
 * - [makeTimeoutsVisible] switches the pool to *throw* on acquire timeout.
 * - [criticalWrite] runs a DB-only transaction that must finish once started, so a caller's
 *   cancellation cannot leave the writer half-acquired.
 */
object CatalogWrites {
    private const val TAG = "LumaCatalog"

    /** Room's internal `onTimeout` values: throw, or print the stack trace and retry. */
    private const val THROW = 1

    /** DBs already switched to throw. Weak: a reopened database is re-installed on next use. */
    private val installed = WeakHashMap<RoomDatabase, Boolean>()

    /**
     * Makes a write that cannot get the writer connection fail instead of retrying forever.
     *
     * Room 3.0.3 hard-codes `PRINT_AND_RETRY` and exposes no builder option, so this switches the
     * pool's internal policy directly. It is deliberately best-effort: a Room upgrade that moves
     * the private members leaves the default in place (the previous behaviour), never a crash.
     * Returns false when the pool is not created yet or the shape changed; callers may retry after
     * the database has been used once.
     */
    fun makeTimeoutsVisible(db: RoomDatabase): Boolean =
        synchronized(installed) {
            if (installed[db] == true) return true
            val ok =
                runCatching {
                        val manager =
                            db.field("connectionManager")
                                ?: error("no connection manager yet (open the database first)")
                        val pool =
                            manager.field("connectionPool")
                                ?: error("no connection pool")
                        val setter =
                            pool.javaClass.methods.firstOrNull {
                                it.name.startsWith("setOnTimeout") &&
                                    it.parameterCount == 1 &&
                                    it.parameterTypes[0] == Int::class.javaPrimitiveType
                            } ?: error("no setOnTimeout")
                        setter.invoke(pool, THROW)
                        true
                    }
                    .getOrElse {
                        Log.w(TAG, "write-timeout policy not installed: ${it.message}")
                        false
                    }
            if (ok) installed[db] = true
            ok
        }

    /** The pool's current policy; test/verification seam. Null when it cannot be read. */
    fun onTimeoutOf(db: RoomDatabase): Int? =
        runCatching {
                val manager = db.field("connectionManager") ?: return null
                val pool = manager.field("connectionPool") ?: return null
                val getter =
                    pool.javaClass.methods.firstOrNull {
                        it.name.startsWith("getOnTimeout") && it.parameterCount == 0
                    } ?: return null
                getter.invoke(pool) as? Int
            }
            .getOrNull()

    private fun Any.field(name: String): Any? {
        var type: Class<*>? = javaClass
        while (type != null) {
            val found: Field? = type.declaredFields.firstOrNull { it.name == name }
            if (found != null) {
                found.isAccessible = true
                return found.get(this)
            }
            type = type.superclass
        }
        return null
    }
}

/**
 * A write transaction that reaches a terminal state once it has started.
 *
 * The body must be database work and nothing else — no file copy, no MediaStore call, no flow
 * collection — so the non-cancellable window is the transaction's own short duration. Callers that
 * copy bytes around a transaction keep the copy outside it.
 */
suspend fun <T> LumaDatabase.criticalWrite(block: suspend () -> T): T {
    CatalogWrites.makeTimeoutsVisible(this)
    return withContext(NonCancellable) { withWriteTransaction { block() } }
}
