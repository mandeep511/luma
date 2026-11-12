package app.luma.feature.viewer.details

import androidx.compose.runtime.Immutable
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

/** A sentence with tappable spans (named people, "View source items"). */
@Immutable
data class LinkedText(val text: String, val links: ImmutableList<Link> = persistentListOf()) {
    /** [target] is a person id, or [SOURCE_ITEMS]. */
    @Immutable data class Link(val start: Int, val end: Int, val target: String)

    companion object {
        const val SOURCE_ITEMS = "source-items"
    }
}

/** Header AI line (§5.2). */
@Immutable data class AiLine(val title: String, val subtitle: String)

@Immutable data class Evidence(val label: String, val value: String, val tier: EvidenceTier)

/** AI info row (§6). */
@Immutable
data class AiRowCopy(
    val title: String,
    val body: String,
    val evidence: ImmutableList<Evidence>,
    val checkedLine: String,
    val offersCheck: Boolean,
)

/** Camera spec block: up to three lines; [device] is the Medium-weight lead of the first line. */
@Immutable
data class SpecLines(
    val device: String?,
    val first: String,
    val second: String?,
    val third: String?,
)

@Immutable
data class BannerCopy(val title: String, val body: String, val actions: ImmutableList<String>)

/**
 * Pure copy builders for the details sheet (docs/design/viewer-details.md §5, §6, §7). No Android,
 * so every rule (part of day, on/in, never 12:00 am, never seconds, never the device's zone) is
 * unit tested. English sentence patterns; numbers follow [locale].
 */
class DetailsCopy(private val locale: Locale = Locale.UK) {
    private val integer: NumberFormat = NumberFormat.getIntegerInstance(locale)
    private val shutterDenominator: NumberFormat =
        NumberFormat.getIntegerInstance(locale).apply { isGroupingUsed = false }

    // ---------- §5.1 headline ----------

    fun headline(d: MediaDetails): String = headline(d.origin, d.date, d.place)

    fun headline(origin: StoryOrigin, date: DetailsDate?, place: PlaceFacts?): String =
        when (origin) {
            is StoryOrigin.Screenshot ->
                if (origin.appLabel != null) "Screenshot from ${origin.appLabel}" else "Screenshot"
            is StoryOrigin.Messaging ->
                if (date == null || !date.isCapture) "Saved from ${origin.app}"
                else momentHeadline(date, place)
            StoryOrigin.Download ->
                if (date == null || !date.isCapture) "Saved to Downloads"
                else momentHeadline(date, place)
            is StoryOrigin.Generated -> "${origin.previewName}, studio preview"
            StoryOrigin.Camera,
            is StoryOrigin.Cloud ->
                when {
                    date == null -> place?.takeIf { it.named }?.name ?: "Photo"
                    !date.isCapture && date.time != null ->
                        "Added on ${weekday(date.date)} ${partOfDay(date.time)}"
                    else -> momentHeadline(date, place)
                }
        }

    private fun momentHeadline(date: DetailsDate, place: PlaceFacts?): String {
        val time = date.time ?: return "${weekday(date.date)}, ${shortDate(date.date)}"
        val moment = "${weekday(date.date)} ${partOfDay(time)}"
        return if (place == null || !place.named) moment
        else "$moment ${place.feature.preposition} ${place.name}"
    }

    /** Second line (`story-with`, §5.1). Null when there is nothing honest to add. */
    fun secondLine(d: MediaDetails): LinkedText? {
        val people = (d.people as? PeopleFacts.Found)?.people
        if (!people.isNullOrEmpty()) return withPeople(people)
        return when (val o = d.origin) {
            is StoryOrigin.Generated -> {
                val lead = "Made from ${integer.format(o.sourceItemCount)} of your wardrobe items. "
                val text = lead + "View source items"
                LinkedText(
                    text,
                    persistentListOf(
                        LinkedText.Link(lead.length, text.length, LinkedText.SOURCE_ITEMS)
                    ),
                )
            }
            is StoryOrigin.Cloud -> LinkedText("From your ${o.provider} folder ${o.folder}")
            is StoryOrigin.Messaging -> d.date?.let { LinkedText("Arrived on ${moment(it)}") }
            StoryOrigin.Download -> d.date?.let { LinkedText("Added on ${moment(it)}") }
            else -> if (d.text != null) LinkedText("Contains text you can copy or search") else null
        }
    }

    private fun moment(date: DetailsDate): String =
        date.time?.let { "${weekday(date.date)} ${partOfDay(it)}" } ?: weekday(date.date)

    /**
     * "With Asha", "With Asha and Kabir", "With Asha and one person you haven't named", "...3
     * others".
     */
    fun withPeople(people: List<DetailsPerson>): LinkedText {
        val named = people.filter { it.kind != PersonKind.Unnamed && it.name != null }
        val unnamed = people.size - named.size
        val links = ArrayList<LinkedText.Link>(2)
        val sb = StringBuilder("With ")
        fun name(p: DetailsPerson) {
            val start = sb.length
            sb.append(p.name)
            links += LinkedText.Link(start, sb.length, p.id)
        }
        if (named.isEmpty()) {
            sb.append(
                if (unnamed == 1) "one person you haven't named"
                else "$unnamed people you haven't named"
            )
        } else {
            name(named[0])
            val others = people.size - 1
            when {
                others == 0 -> Unit
                others == 1 && named.size == 2 -> {
                    sb.append(" and ")
                    name(named[1])
                }
                others == 1 -> sb.append(" and one person you haven't named")
                else -> sb.append(" and ").append(integer.format(others)).append(" others")
            }
        }
        return LinkedText(sb.toString(), links.toImmutableList())
    }

    // ---------- §5.3 when ----------

    fun tag(d: DetailsDate): DateTag =
        when (d.source) {
            DateSourceKind.CameraClock,
            DateSourceKind.FileMetadata -> DateTag.Taken
            DateSourceKind.ContentCredentials,
            DateSourceKind.GalleryRecord -> DateTag.Created
            DateSourceKind.FileName -> DateTag.FromFileName
            DateSourceKind.Provider -> DateTag.ReportedByProvider
            DateSourceKind.Added -> DateTag.Added
            DateSourceKind.FileModified -> DateTag.Modified
            DateSourceKind.UserOverride -> DateTag.SetByYou
        }

    fun tagLabel(d: DetailsDate): String =
        when (tag(d)) {
            DateTag.Taken -> "Taken"
            DateTag.Created -> "Created"
            DateTag.SetByYou -> "Set by you"
            DateTag.FromFileName -> "From file name"
            DateTag.ReportedByProvider -> "Reported by ${d.provider ?: "provider"}"
            DateTag.Added -> "Added"
            DateTag.Modified -> "Modified"
        }

    /** TalkBack phrase for the tag ("Date source: taken by camera"). */
    fun tagDescription(d: DetailsDate): String =
        "Date source: " +
            when (d.source) {
                DateSourceKind.CameraClock -> "taken by camera"
                DateSourceKind.FileMetadata -> "taken, from the file's metadata"
                DateSourceKind.ContentCredentials -> "created, from signed Content Credentials"
                DateSourceKind.GalleryRecord -> "created, recorded by Gallery"
                DateSourceKind.FileName -> "from the file name"
                DateSourceKind.Provider -> "reported by ${d.provider ?: "the provider"}"
                DateSourceKind.Added -> "date added to this phone"
                DateSourceKind.FileModified -> "when the file last changed"
                DateSourceKind.UserOverride -> "set by you"
            }

    /** "6:27 pm, Sat 24 Aug 2026"; date-only "Sat 24 Aug 2026". Never seconds, never 12:00 am. */
    fun dateLine(d: DetailsDate): String {
        val day = "${weekdayShort(d.date)} ${shortDate(d.date)}"
        return if (d.time == null) day else "${clock(d.time)}, $day"
    }

    /** Source sentence under the date (§5.3 table). */
    fun dateCaption(d: DetailsDate): String =
        when (d.source) {
            DateSourceKind.CameraClock ->
                if (d.offset != null) {
                    val zone = d.zoneName?.let { "$it " } ?: ""
                    "From the camera's clock, $zone(${utc(d.offset)})"
                } else "From the camera's clock. Time zone not recorded."
            DateSourceKind.ContentCredentials -> "From signed Content Credentials"
            DateSourceKind.GalleryRecord -> "Recorded by Gallery when the preview was saved"
            DateSourceKind.FileMetadata -> "From the file's metadata"
            DateSourceKind.FileName -> {
                val base =
                    "${d.formatName ?: "These"} files carry no capture date. Gallery read it from the file name."
                if (d.time == null) "$base Time unknown." else base
            }
            DateSourceKind.Provider -> {
                val p = d.provider ?: "the provider"
                "Reported by $p. Gallery will check it against the file."
            }
            DateSourceKind.Added -> "When it arrived on this phone, not when it was taken."
            DateSourceKind.FileModified -> "When the file last changed, not when it was taken."
            DateSourceKind.UserOverride ->
                "You set this on ${d.setOn?.let(::shortDate) ?: "an earlier date"}. Original: ${d.originalText ?: "none"}."
        }

    /**
     * Flag note under the caption (2dp accent rule), or null. [today] guards the wrong-clock check.
     */
    fun dateNote(d: DetailsDate, origin: StoryOrigin, today: LocalDate): String? =
        when {
            d.source == DateSourceKind.Added || d.source == DateSourceKind.FileModified ->
                if (origin is StoryOrigin.Messaging)
                    "This file has no capture date. Messaging apps usually remove it when sending."
                else "This file has no capture date."
            d.source == DateSourceKind.CameraClock &&
                (d.date.isAfter(today) || d.date.year < 1990) ->
                "This date looks wrong: the camera's clock may not have been set."
            else -> null
        }

    /** Action chip in the expanded When row. */
    fun dateAction(d: DetailsDate?): String =
        if (d == null || !d.isCapture) "Set date taken" else "Adjust date and time"

    // ---------- §5.4 camera spec ----------

    fun spec(c: CameraSpec): SpecLines {
        val fileLine =
            when (c.kind) {
                CaptureKind.Camera ->
                    listOfNotNull(
                            megapixels(c.widthPx, c.heightPx),
                            fileSize(c.sizeBytes),
                            format(c),
                        )
                        .joinToString(", ")
                else ->
                    buildString {
                        append(dimensions(c.widthPx, c.heightPx)).append(", ")
                        append(format(c)).append(", ").append(fileSize(c.sizeBytes))
                        if (c.reported) append(" (reported)")
                    }
            }
        return when (c.kind) {
            CaptureKind.Camera,
            CaptureKind.Generated -> {
                val device = c.device ?: "Camera"
                val first = if (c.module != null) "$device, ${c.module}" else device
                SpecLines(device, first, exposure(c), fileLine)
            }
            CaptureKind.Screenshot ->
                SpecLines("Screenshot", "Screenshot on this phone", fileLine, null)
            CaptureKind.Unknown -> SpecLines(null, missingCamera(c), fileLine, null)
        }
    }

    private fun missingCamera(c: CameraSpec): String =
        when (c.missing) {
            CameraMissing.MessagingApp ->
                "No camera information. ${c.app ?: "The app"} removes it when sending."
            CameraMissing.LoadsWithOriginal -> "Camera details load with the original."
            CameraMissing.NotReadYet -> "Camera details appear once Gallery reads the file."
            CameraMissing.None -> "No camera information"
        }

    /** "25 mm equiv., ƒ/1.68, 1/1250 s, ISO 45"; unknown terms omitted, never guessed. */
    fun exposure(c: CameraSpec): String? {
        val parts = ArrayList<String>(4)
        c.focal35mm?.let { parts += "$it mm equiv." }
        c.aperture?.let { parts += "ƒ/${plain(it, 2)}" }
        c.exposureSeconds?.let { parts += shutter(it) }
        c.iso?.let { parts += "ISO $it" }
        return if (parts.isEmpty()) null else parts.joinToString(", ")
    }

    fun shutter(seconds: Double): String =
        if (seconds < 1.0) "1/${shutterDenominator.format((1.0 / seconds).roundToLong())} s"
        else "${plain(seconds, 1)} s"

    fun megapixels(w: Int, h: Int): String = "${decimal(w.toLong() * h / 1_000_000.0, 1)} MP"

    fun dimensions(w: Int, h: Int): String = "${integer.format(w)} × ${integer.format(h)}"

    /** Binary units, as file managers show them: "3.8 MB", "214 KB". */
    fun fileSize(bytes: Long): String =
        when {
            bytes < 1024 -> "${integer.format(bytes)} bytes"
            bytes < 1024L * 1024 -> "${integer.format((bytes / 1024.0).roundToLong())} KB"
            bytes < 1024L * 1024 * 1024 -> "${decimal(bytes / (1024.0 * 1024), 1)} MB"
            else -> "${decimal(bytes / (1024.0 * 1024 * 1024), 1)} GB"
        }

    private fun format(c: CameraSpec): String =
        if (c.formatDetail != null) "${c.format.label} ${c.formatDetail}" else c.format.label

    // ---------- §5.5 place ----------

    /**
     * "15.5553° N, 73.7517° E. Within 12 m, GPS from the camera. The map is drawn on your phone..."
     */
    fun coordinates(p: PlaceFacts): String {
        val lat = "${decimal(abs(p.latitude), 4)}° ${if (p.latitude >= 0) "N" else "S"}"
        val lng = "${decimal(abs(p.longitude), 4)}° ${if (p.longitude >= 0) "E" else "W"}"
        val accuracy =
            if (p.accuracyMeters != null) "Within ${integer.format(p.accuracyMeters)} m"
            else "Accuracy not recorded"
        val from = if (p.fromCamera) "GPS from the camera" else "set by you"
        return "$lat, $lng. $accuracy, $from. The map is drawn on your phone; nothing is looked up online."
    }

    fun shareSwitchCaption(on: Boolean): String =
        if (on) "On for this photo. Shared copies leave out where it was taken."
        else "Off for this photo. Shared copies include the location."

    /** One quiet line combining the reasons empty visual sections were omitted (§7 Missing). */
    fun missingLine(d: MediaDetails): String? {
        val parts = ArrayList<String>(2)
        when (d.noLocation) {
            NoLocationReason.None -> Unit
            NoLocationReason.Screenshot -> parts += "No location. Screenshots don't record one."
            NoLocationReason.MessagingApp ->
                parts +=
                    "No location. ${(d.origin as? StoryOrigin.Messaging)?.app ?: "The app"} removes it when sending."
            NoLocationReason.LoadsWithOriginal -> parts += "Location loads with the original."
            NoLocationReason.UnreadablePart -> parts += "No location found in the readable part."
            NoLocationReason.NotInFile -> parts += "No location in this file."
        }
        if (d.people == PeopleFacts.NoneFound && d.origin == StoryOrigin.Camera)
            parts += "No people found."
        if (d.people == PeopleFacts.GroupingOff)
            parts += "Face grouping is off. Turn on in Settings › People."
        return if (parts.isEmpty()) null else parts.joinToString(" ")
    }

    // ---------- §5.6 people ----------

    fun personName(p: DetailsPerson): String = p.name ?: "Not named"

    fun personStatus(p: DetailsPerson): String =
        when (p.kind) {
            PersonKind.Named -> "Named"
            PersonKind.Unnamed -> "Who is this?"
            PersonKind.Manual -> "Added by you"
        }

    fun peopleCount(n: Int): String = "${integer.format(n)} found"

    fun peoplePanel(p: PeopleFacts): String? =
        when (p) {
            // This panel reports the People (face-detection) scan, which is a different stage from
            // the visual index that powers search. "Photos understood" is reserved for the one
            // canonical Visual coverage number shown in Search, Settings and the notification, so
            // the two surfaces can never appear to contradict each other.
            is PeopleFacts.NotIndexed ->
                "People appear once Gallery scans this photo. ${integer.format(p.understood)} of ${integer.format(p.total)} photos scanned for people."
            PeopleFacts.Unanalysable ->
                "Gallery couldn't analyse this photo because part of the file is missing."
            PeopleFacts.Pending -> "People appear once Gallery scans this photo."
            PeopleFacts.AwaitingOriginal ->
                "People and things appear after the original is downloaded and scanned on this phone."
            // Videos are not face-scanned; without indexed frames there is nothing to report.
            PeopleFacts.NotApplicable -> null
            else -> null
        }

    /**
     * One truthful line for the whole-image understanding action. Queueing and runtime work never
     * claim the photo is understood; "Done" means the committed catalog identity exists.
     */
    fun understandingLine(u: PhotoUnderstanding): String? =
        when (u) {
            PhotoUnderstanding.Idle -> null
            PhotoUnderstanding.Queued ->
                "Queued. Gallery will index this photo's visual details when the phone is free."
            PhotoUnderstanding.Working -> "Working through the understanding queue."
            PhotoUnderstanding.Done -> "Visual index saved on this phone."
            is PhotoUnderstanding.Failed ->
                when (u.reason) {
                    UnderstandFailure.RuntimeUnavailable ->
                        "The on-device runtime isn't connected right now. Try again."
                    UnderstandFailure.NotEligible ->
                        "This photo can't be understood here. Gallery only understands local photos it can read."
                    UnderstandFailure.Error -> "Couldn't queue this photo. Nothing was changed."
                }
            PhotoUnderstanding.NeedsConsent ->
                "Photo understanding is off. Turn it on in AI & search."
            PhotoUnderstanding.NeedsModel ->
                "The search model isn't ready on this phone. Set it up in AI & search."
        }

    fun sensitiveNote(kind: SensitiveKind): String =
        "Looks like it includes " +
            when (kind) {
                SensitiveKind.BookingCode -> "a booking code"
                SensitiveKind.CardNumber -> "a card number"
                SensitiveKind.Email -> "an email address"
                SensitiveKind.PhoneNumber -> "a phone number"
            } +
            ". Share safely can hide it."

    // ---------- §5.8 rows ----------

    fun similarSummary(s: SimilarFacts): String? {
        val parts = ArrayList<String>(2)
        if (s.sameMinute > 0)
            parts += "${count(s.sameMinute, "shot", "shots")} from the same minute"
        if (s.exactCopies > 0) {
            val where = s.copiesWhere?.let { " in $it" } ?: ""
            parts += "${count(s.exactCopies, "exact copy", "exact copies")}$where"
        }
        return if (parts.isEmpty()) null else parts.joinToString(". ")
    }

    fun storageSummary(s: StorageFacts): String =
        when (s.collections.size) {
            0 -> s.folder
            else -> "${s.folder}, and in ${count(s.collections.size, "collection", "collections")}"
        }

    fun editsSummary(e: EditFacts): String =
        when {
            e.sourceChanged -> "The file changed outside Gallery. Edits are paused."
            !e.edited -> "Not edited"
            e.reverted -> "Showing the original. Edits kept."
            else -> {
                val on = e.editedOn?.let { " on ${dayMonth(it)}" } ?: ""
                "Edited in Gallery$on, ${count(e.steps.size, "change", "changes")}"
            }
        }

    fun stepTime(at: LocalDateTime): String =
        "${dayMonth(at.toLocalDate())}, ${clock(at.toLocalTime())}"

    // ---------- §6 AI info ----------

    /** Header AI line; null for states that are not claims about AI. */
    fun aiLine(a: AiInfo): AiLine? =
        if (!a.checked || !a.state.inHeader) null
        else
            when (a.state) {
                AiState.AI_VERIFIED ->
                    AiLine("Made with AI", "Content Credentials from ${a.issuer}, signature valid")
                AiState.AI_EDITED ->
                    AiLine("Edited with AI", "${a.tool} changed parts of this photo")
                AiState.AI_LUMA ->
                    AiLine(
                        "Generated in Gallery",
                        listOfNotNull(
                                a.provider,
                                a.model,
                                a.requestAt?.let { shortDate(it.toLocalDate()) },
                            )
                            .joinToString(", "),
                    )
                AiState.AI_WATERMARK_USER ->
                    AiLine(
                        "SynthID watermark found",
                        "You checked with ${a.service} on ${a.userCheckedOn?.let(::shortDate)}",
                    )
                AiState.AI_TAGGED ->
                    AiLine("Labelled as AI-generated", "By the file's metadata, which isn't signed")
                else -> null
            }

    fun aiRow(a: AiInfo): AiRowCopy {
        if (!a.checked)
            return AiRowCopy(
                "Not checked yet",
                "Gallery looks for Content Credentials and AI labels when it reads this file. Until then it can't say anything about how it was made.",
                persistentListOf(),
                "",
                offersCheck = true,
            )
        val title: String
        val body: String
        val evidence: List<Evidence>
        when (a.state) {
            AiState.AI_VERIFIED -> {
                title = "Made with AI"
                body =
                    "Tool: ${a.tool}. Signed ${a.signedAt?.let(::dateTime) ?: "at an unknown time"}."
                evidence =
                    listOf(
                        Evidence(
                            "Content Credentials (C2PA)",
                            "Signed by ${a.issuer}, valid, signer trusted",
                            EvidenceTier.Verified,
                        ),
                        Evidence(
                            "Digital source type",
                            "trainedAlgorithmicMedia",
                            EvidenceTier.Verified,
                        ),
                    )
            }
            AiState.AI_EDITED -> {
                title = "Edited with AI"
                body =
                    "Content Credentials from ${a.issuer}, signature valid. See the edits recorded in the file below."
                evidence =
                    listOf(
                        Evidence(
                            "Content Credentials (C2PA)",
                            "Signed by ${a.issuer}, valid",
                            EvidenceTier.Verified,
                        ),
                        Evidence(
                            "Recorded action",
                            "${a.tool}, ${count(a.regions, "region", "regions")}",
                            EvidenceTier.Verified,
                        ),
                    )
            }
            AiState.AI_LUMA -> {
                title = "Generated in Gallery"
                body =
                    "Recorded by Gallery, not stored in the file. After you share it, only the provider's own signals can identify it."
                evidence =
                    listOf(
                        Evidence(
                            "Gallery's record",
                            "Request ${a.requestAt?.let(::dateTime) ?: "time unknown"}, ${count(a.cutouts, "item cutout", "item cutouts")}",
                            EvidenceTier.Recorded,
                        ),
                        Evidence(
                            "Signals from the provider",
                            if (a.providerSignalsFound) "Found in the returned file"
                            else "None found in the returned file",
                            EvidenceTier.Checked,
                        ),
                    )
            }
            AiState.AI_WATERMARK_USER -> {
                title = "SynthID watermark found"
                body = "Gallery can't verify this itself. It records what you told it."
                evidence =
                    listOf(
                        Evidence(
                            "SynthID (${a.service})",
                            "Found, reported by you, ${a.userCheckedOn?.let(::shortDate)}",
                            EvidenceTier.YouChecked,
                        ),
                        Evidence("Content Credentials", "None in this file", EvidenceTier.Checked),
                    )
            }
            AiState.AI_TAGGED -> {
                title = "Labelled as AI-generated"
                body =
                    "${a.field} says ${a.value}. Metadata can be edited by anyone, so treat this as a label, not proof."
                evidence =
                    listOf(
                        Evidence("IPTC digital source type", a.value ?: "", EvidenceTier.Tagged),
                        Evidence("Content Credentials", "None in this file", EvidenceTier.Checked),
                    )
            }
            AiState.CAMERA_CREDENTIALED -> {
                title = "Captured by ${a.device}"
                body = "The camera signed this photo when it was taken."
                evidence =
                    listOf(
                        Evidence(
                            "Content Credentials (C2PA)",
                            "Signed by ${a.issuer}, valid, trusted",
                            EvidenceTier.Verified,
                        ),
                        Evidence("Recorded actions", "Capture only", EvidenceTier.Verified),
                    )
            }
            AiState.SIGNED_UNTRUSTED -> {
                title = "Has Content Credentials"
                body =
                    "The certificate isn't on Gallery's trust list, so its claims can't be confirmed. The claims are listed below as written."
                evidence =
                    listOf(
                        Evidence(
                            "Content Credentials (C2PA)",
                            "Signature intact, signer \"${a.issuer}\" not trusted",
                            EvidenceTier.Unverified,
                        ),
                        Evidence("Claimed tool", a.tool ?: "Not stated", EvidenceTier.Unverified),
                    )
            }
            AiState.NO_SIGNALS -> {
                title = "No AI information found"
                body =
                    "This doesn't mean it's real or unedited. Screenshots, edits and shared copies often lose this information. A watermark check needs Google or OpenAI."
                evidence =
                    listOf(
                        Evidence("Content Credentials", "None in this file", EvidenceTier.Checked),
                        Evidence("Metadata labels", "None", EvidenceTier.Checked),
                    )
            }
        }
        return AiRowCopy(
            title,
            body,
            evidence.toImmutableList(),
            checkedLine(a),
            a.state.offersCheck,
        )
    }

    /** Badge shown in the collapsed AI row: the strongest evidence tier. */
    fun aiRowBadge(a: AiInfo): EvidenceTier? =
        if (!a.checked) null
        else
            when (a.state) {
                AiState.AI_VERIFIED,
                AiState.AI_EDITED,
                AiState.CAMERA_CREDENTIALED -> EvidenceTier.Verified
                AiState.AI_LUMA -> EvidenceTier.Recorded
                AiState.AI_WATERMARK_USER -> EvidenceTier.YouChecked
                AiState.AI_TAGGED -> EvidenceTier.Tagged
                AiState.SIGNED_UNTRUSTED -> EvidenceTier.Unverified
                AiState.NO_SIGNALS -> EvidenceTier.Checked
            }

    fun tierLabel(t: EvidenceTier): String =
        when (t) {
            EvidenceTier.Verified -> "Verified"
            EvidenceTier.Recorded -> "Recorded"
            EvidenceTier.Tagged -> "Tagged"
            EvidenceTier.Unverified -> "Unverified"
            EvidenceTier.YouChecked -> "You checked"
            EvidenceTier.Checked -> "Checked"
        }

    fun checkedLine(a: AiInfo): String =
        "Checked on this phone on ${shortDate(a.checkedOn)} (reader ${a.readerVersion}, trust list ${a.trustList})."

    // ---------- §7 banners ----------

    fun banner(b: DetailsBanner): BannerCopy =
        when (b) {
            is DetailsBanner.Corrupt ->
                BannerCopy(
                    "Gallery can't fully open this photo",
                    "The file ends early: ${fileSize(b.readBytes)} of the ${fileSize(b.declaredBytes)} it declares. It may still be copying, or a copy was interrupted. Gallery hasn't changed it.",
                    persistentListOf("Try again", "Open with…", "Show in folder"),
                )
            is DetailsBanner.SourceNotConnected ->
                BannerCopy(
                    "SD card not connected",
                    "Showing details Gallery saved when it last saw this photo, ${ago(b.lastSeenDaysAgo)}. Reconnect the card to edit, share or move it.",
                    persistentListOf("Sources"),
                )
            is DetailsBanner.RemoteOnly ->
                BannerCopy(
                    "Stored in ${b.provider}",
                    "Only a preview is on this phone. Camera, location and AI details load when ${b.provider} downloads the original (${fileSize(b.originalBytes)}).",
                    persistentListOf("Download original"),
                )
        }

    fun footer(d: MediaDetails): String =
        if (d.origin is StoryOrigin.Cloud)
            "Everything here was read or worked out on this phone. Some details were reported by ${d.origin.provider}."
        else "Everything here was read or worked out on this phone."

    // ---------- formatting helpers ----------

    /** 5:00–11:59 morning, 12:00–16:59 afternoon, 17:00–20:59 evening, 21:00–4:59 night. */
    fun partOfDay(t: LocalTime): String =
        when (t.hour) {
            in 5..11 -> "morning"
            in 12..16 -> "afternoon"
            in 17..20 -> "evening"
            else -> "night"
        }

    fun weekday(d: LocalDate): String = d.dayOfWeek.getDisplayName(TextStyle.FULL, locale)

    private fun weekdayShort(d: LocalDate): String = d.dayOfWeek.shortName()

    private fun DayOfWeek.shortName(): String =
        getDisplayName(TextStyle.SHORT, locale).removeSuffix(".")

    /** "24 Aug 2026". */
    fun shortDate(d: LocalDate): String = "${d.dayOfMonth} ${month(d)} ${d.year}"

    private fun dayMonth(d: LocalDate): String = "${d.dayOfMonth} ${month(d)}"

    private fun month(d: LocalDate): String =
        d.month.getDisplayName(TextStyle.SHORT, locale).removeSuffix(".").let {
            if (it.length > 3 && locale.language == "en") it.take(3) else it
        }

    /** "6:27 pm": 12-hour, lower-case, no seconds. */
    fun clock(t: LocalTime): String {
        val h = if (t.hour % 12 == 0) 12 else t.hour % 12
        val m = t.minute.toString().padStart(2, '0')
        return "$h:$m ${if (t.hour < 12) "am" else "pm"}"
    }

    private fun dateTime(at: LocalDateTime): String =
        "${shortDate(at.toLocalDate())}, ${clock(at.toLocalTime())}"

    /** "UTC+5:30", "UTC−4", "UTC". */
    fun utc(offset: ZoneOffset): String {
        val total = offset.totalSeconds
        if (total == 0) return "UTC"
        val sign = if (total > 0) "+" else "−"
        val h = abs(total) / 3600
        val m = (abs(total) % 3600) / 60
        return if (m == 0) "UTC$sign$h" else "UTC$sign$h:${m.toString().padStart(2, '0')}"
    }

    private fun ago(days: Int): String =
        when (days) {
            0 -> "today"
            1 -> "yesterday"
            else -> "${integer.format(days)} days ago"
        }

    private fun count(n: Int, one: String, many: String): String =
        if (n == 1) "1 $one" else "${integer.format(n)} $many"

    private fun decimal(v: Double, places: Int): String {
        val f = NumberFormat.getNumberInstance(locale)
        f.minimumFractionDigits = places
        f.maximumFractionDigits = places
        return f.format(v)
    }

    /** Up to [places] decimals, trailing zeros dropped: 1.68, 2, 0.5. */
    private fun plain(v: Double, places: Int): String {
        val bd = BigDecimal(v).setScale(places, RoundingMode.HALF_UP).stripTrailingZeros()
        val f = NumberFormat.getNumberInstance(locale)
        f.maximumFractionDigits = places
        return f.format(bd)
    }
}

/**
 * True for sources that describe the moment of capture or creation (not added/provider fallbacks).
 */
val DetailsDate.isCapture: Boolean
    get() = source != DateSourceKind.Added && source != DateSourceKind.FileModified
