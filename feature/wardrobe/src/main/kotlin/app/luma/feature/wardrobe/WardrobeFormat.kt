package app.luma.feature.wardrobe

import app.luma.core.model.GarmentCategory
import app.luma.core.model.GarmentSlot
import app.luma.core.model.Money
import app.luma.core.model.Ownership
import app.luma.core.model.WardrobeItem
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** User-facing words for wardrobe values. Plain, short, never jargon (generation-providers 4.5). */
object WardrobeFormat {
    private val day = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK)
    private val month = DateTimeFormatter.ofPattern("MMM yyyy", Locale.UK)

    /** "24 Aug 2026". */
    fun date(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        day.format(Instant.ofEpochMilli(millis).atZone(zone))

    /** "Aug 2026". */
    fun monthYear(millis: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        month.format(Instant.ofEpochMilli(millis).atZone(zone))

    fun category(c: GarmentCategory): String =
        when (c) {
            GarmentCategory.TShirt -> "T-shirt"
            GarmentCategory.NehruJacket -> "Nehru jacket"
            else -> c.name.replace(Regex("([a-z])([A-Z])"), "$1 $2").lowercase().cap()
        }

    /** The item's own label wins ("Bandhgala"), then the category. */
    fun categoryOf(item: WardrobeItem): String = item.customCategoryLabel ?: category(item.category)

    /** Group names for the category filter ("Tops"). */
    fun slot(s: GarmentSlot): String =
        when (s) {
            GarmentSlot.Top -> "Tops"
            GarmentSlot.Bottom -> "Bottoms"
            GarmentSlot.OnePiece -> "One-piece"
            GarmentSlot.Outerwear -> "Layers"
            GarmentSlot.Footwear -> "Footwear"
            GarmentSlot.Accessory -> "Accessories"
            GarmentSlot.Bag -> "Bags"
            GarmentSlot.Jewellery -> "Jewellery"
            GarmentSlot.Headwear -> "Headwear"
            GarmentSlot.Drape -> "Drapes"
        }

    fun ownership(o: Ownership): String =
        when (o) {
            Ownership.Owned -> "Owned"
            Ownership.Borrowed -> "Borrowed"
            Ownership.Retired -> "Retired"
        }

    /** "$0.04" for USD, "0.04 EUR" otherwise. Exact: micros are integers. */
    fun money(m: Money): String {
        val cents = (m.micros + 5_000) / 10_000
        val text = "${cents / 100}.${(cents % 100).toString().padStart(2, '0')}"
        return if (m.currency == "USD") "$$text" else "$text ${m.currency}"
    }

    /** "about $0.04" or "about $0.04 to $0.08"; null when the price is unknown. */
    fun estimate(min: Money?, max: Money?): String? {
        val hi = max ?: min ?: return null
        val lo = min ?: hi
        return if (lo.micros == hi.micros) "about ${money(hi)}"
        else "about ${money(lo)} to ${money(hi)}"
    }

    /** "~20 s", "about 3 min". */
    fun duration(minSeconds: Int?, maxSeconds: Int?): String? {
        val s =
            listOfNotNull(minSeconds, maxSeconds).takeIf { it.isNotEmpty() }?.average()
                ?: return null
        return if (s < 90) "~${(s / 5).toInt().coerceAtLeast(1) * 5} s"
        else "about ${(s / 60).toInt()} min"
    }

    fun count(n: Int, one: String, many: String = one + "s"): String =
        "$n ${if (n == 1) one else many}"

    private fun String.cap() = replaceFirstChar { it.uppercase() }
}
