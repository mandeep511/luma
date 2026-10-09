package app.luma.core.preferences

import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/**
 * A typed, stored setting. Every value is persisted as one string token, so the store has a single
 * representation for all types and an option's [SettingOption.token] can be compared directly with
 * a stored value. Instances are created only by the generated [SettingKeys] and [ProviderKeys].
 *
 * Contract: deeply immutable (the Compose stability config of `:feature:settings` relies on it).
 */
class SettingKey<T>
internal constructor(
    val id: String,
    val default: T,
    private val codec: Codec<T>,
    /** Value constraints checked by [isValid]; null means any value of type T. */
    private val allowed: Set<String>? = null,
    private val range: IntRange? = null,
) {
    val defaultToken: String = codec.encode(default)

    internal fun withId(newId: String): SettingKey<T> =
        SettingKey(newId, default, codec, allowed, range)

    fun encode(value: T): String = codec.encode(value)

    /** Decodes a stored token; absent or unreadable tokens fall back to [default]. */
    fun decode(token: String?): T =
        if (token == null) default else runCatching { codec.decode(token) }.getOrDefault(default)

    fun isValid(value: T): Boolean {
        val token = codec.encode(value)
        if (allowed != null && token !in allowed) return false
        if (range != null && value is Int && value !in range) return false
        return true
    }

    override fun equals(other: Any?): Boolean = other is SettingKey<*> && other.id == id

    override fun hashCode(): Int = id.hashCode()

    override fun toString(): String = "SettingKey($id)"

    internal interface Codec<T> {
        fun encode(value: T): String

        fun decode(token: String): T
    }

    companion object {
        /** Token used for a null value (absent is reserved for "default"). */
        const val NULL_TOKEN: String = "\u0000"
        private const val LIST_SEPARATOR = '\u001F'

        internal val BooleanCodec =
            object : Codec<Boolean> {
                override fun encode(value: Boolean) = value.toString()

                override fun decode(token: String) = token.toBooleanStrict()
            }
        internal val StringCodec =
            object : Codec<String> {
                override fun encode(value: String) = value

                override fun decode(token: String) = token
            }
        internal val NullableStringCodec =
            object : Codec<String?> {
                override fun encode(value: String?) = value ?: NULL_TOKEN

                override fun decode(token: String) = if (token == NULL_TOKEN) null else token
            }
        internal val IntCodec =
            object : Codec<Int> {
                override fun encode(value: Int) = value.toString()

                override fun decode(token: String) = token.toInt()
            }
        internal val NullableIntCodec =
            object : Codec<Int?> {
                override fun encode(value: Int?) = value?.toString() ?: NULL_TOKEN

                override fun decode(token: String) =
                    if (token == NULL_TOKEN) null else token.toInt()
            }
        internal val ListCodec =
            object : Codec<ImmutableList<String>> {
                override fun encode(value: ImmutableList<String>) =
                    value.joinToString(LIST_SEPARATOR.toString())

                override fun decode(token: String) =
                    if (token.isEmpty()) persistentListOf()
                    else token.split(LIST_SEPARATOR).toImmutableList()
            }

        internal fun boolean(id: String, default: Boolean) = SettingKey(id, default, BooleanCodec)

        internal fun string(id: String, default: String, options: Set<String>? = null) =
            SettingKey(id, default, StringCodec, options)

        internal fun nullableString(id: String, default: String?, options: Set<String>? = null) =
            SettingKey(id, default, NullableStringCodec, options)

        internal fun int(
            id: String,
            default: Int,
            options: Set<String>? = null,
            range: IntRange? = null,
        ) = SettingKey(id, default, IntCodec, options, range)

        /** Money in cents; null means "No limit". */
        internal fun money(id: String, default: Int?) = SettingKey(id, default, NullableIntCodec)

        internal fun list(id: String) =
            SettingKey<ImmutableList<String>>(id, persistentListOf(), ListCodec)
    }
}
