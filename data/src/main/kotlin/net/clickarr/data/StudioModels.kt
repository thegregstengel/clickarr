package net.clickarr.data

import io.ktor.http.HttpStatusCode
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Outcome
import net.clickarr.core.model.ChannelIcon
import net.clickarr.core.model.ChannelSchedule
import net.clickarr.core.model.DaypartBlock
import net.clickarr.core.model.FillerConfig
import net.clickarr.core.model.FillerMode
import net.clickarr.core.model.OrderingMode

/** Curated broadcast network badges and JSON helpers for Channel Studio (mirrors NetworkBadges). */
internal object StudioModels {
    const val KEEP_ICON_SENTINEL = "__keep__"
    private const val TWO_DIGIT_CUTOFF = 30
    private const val RGB_MASK = 0xFFFFFFL

    val badges: List<ChannelIcon.Badge> = listOf(
        ChannelIcon.Badge(code = "MTV", label = "Music TV", accentHex = 0xFFFF2E93L),
        ChannelIcon.Badge(code = "HBO", label = "Prestige", accentHex = 0xFF7B61FFL),
        ChannelIcon.Badge(code = "80s", label = "80s Retro", accentHex = 0xFFFF6B35L),
        ChannelIcon.Badge(code = "90s", label = "90s Classic", accentHex = 0xFF00D4A8L),
        ChannelIcon.Badge(code = "SCI-FI", label = "Sci-Fi", accentHex = 0xFF00C2FFL),
        ChannelIcon.Badge(code = "TOON", label = "Animation", accentHex = 0xFFFFC300L),
        ChannelIcon.Badge(code = "CINE", label = "Cinema", accentHex = 0xFFE53935L),
        ChannelIcon.Badge(code = "COMEDY", label = "Comedy", accentHex = 0xFFFF9F1CL),
        ChannelIcon.Badge(code = "DOCS", label = "Docs", accentHex = 0xFF2EC4B6L),
        ChannelIcon.Badge(code = "HORROR", label = "Horror", accentHex = 0xFFDC143CL),
        ChannelIcon.Badge(code = "RETRO", label = "Classic TV", accentHex = 0xFF5C7CFAL),
        ChannelIcon.Badge(code = "LIVE", label = "Live", accentHex = 0xFF0CE568L),
    )

    private val badgesByCode: Map<String, ChannelIcon.Badge> = badges.associateBy { it.code.uppercase() }

    fun badgeByCode(code: String): ChannelIcon.Badge? = badgesByCode[code.trim().uppercase()]

    fun hexColor(argb: Long): String = "#%06X".format(argb and RGB_MASK)

    fun defaultDaypartSchedule(timeZoneId: String): ChannelSchedule = ChannelSchedule(
        timeZoneId = timeZoneId,
        blocks = listOf(
            DaypartBlock(id = "morning", label = "Morning", startMinute = 360, endMinute = 720, order = OrderingMode.SHUFFLE),
            DaypartBlock(id = "afternoon", label = "Afternoon", startMinute = 720, endMinute = 1_080, order = OrderingMode.SHUFFLE),
            DaypartBlock(id = "primetime", label = "Prime Time", startMinute = 1_080, endMinute = 1_380, order = OrderingMode.SEQUENTIAL),
            DaypartBlock(id = "latenight-pm", label = "Late Night", startMinute = 1_380, endMinute = 1_440, order = OrderingMode.SHUFFLE),
            DaypartBlock(id = "latenight-am", label = "Late Night", startMinute = 0, endMinute = 360, order = OrderingMode.SHUFFLE),
        ),
    )

    fun parseOrder(raw: String?, default: OrderingMode): Outcome<OrderingMode> = when (raw?.trim()?.uppercase()) {
        null, "" -> Outcome.Success(default)
        "SHUFFLE" -> Outcome.Success(OrderingMode.SHUFFLE)
        "SEQUENTIAL" -> Outcome.Success(OrderingMode.SEQUENTIAL)
        else -> Outcome.Failure(ClickarrError.Invalid("Order must be Shuffle or In order"))
    }

    fun parseRounding(minutes: Int?): Outcome<Duration?> = when (minutes) {
        null, 0 -> Outcome.Success(null)
        15, 30, 60 -> Outcome.Success(minutes.minutes)
        else -> Outcome.Failure(ClickarrError.Invalid("Slot rounding must be None, 15, 30, or 60 minutes"))
    }

    fun parseDecades(raw: String?): Outcome<Set<Int>> {
        val tokens = raw?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val parsed = LinkedHashSet<Int>(tokens.size)
        for (token in tokens) {
            val cleaned = token.trimStart('\'').trimEnd('s', 'S')
            val num = cleaned.toIntOrNull()
            val normalized = when {
                num == null -> null
                num in 0..99 -> ((if (num >= TWO_DIGIT_CUTOFF) 1900 else 2000) + num) / 10 * 10
                num in 1900..2099 -> num / 10 * 10
                else -> null
            } ?: return Outcome.Failure(ClickarrError.Invalid("Invalid decade '$token'. Use e.g. 1980 or 1990s."))
            parsed.add(normalized)
        }
        return Outcome.Success(parsed)
    }

    fun parseIconUpdate(existing: ChannelIcon?, body: JsonObject): Outcome<ChannelIcon?> {
        if ("badgeCode" !in body) return Outcome.Success(existing)
        val code = body.str("badgeCode")?.trim()
        return when {
            code == KEEP_ICON_SENTINEL -> Outcome.Success(existing)
            code.isNullOrEmpty() -> Outcome.Success(null)
            else -> badgeByCode(code)?.let { Outcome.Success(it) }
                ?: Outcome.Failure(ClickarrError.Invalid("Unknown badge '$code'"))
        }
    }

    fun parseFillerUpdate(existing: FillerConfig?, body: JsonObject): Outcome<FillerConfig?> {
        if ("fillerMode" !in body) return Outcome.Success(existing)
        return when (body.str("fillerMode")?.trim()?.uppercase()) {
            null, "", "DEFAULT" -> Outcome.Success(null)
            "TRAILERS" -> Outcome.Success(FillerConfig(mode = FillerMode.TRAILERS))
            "PROMO_CARD" -> Outcome.Success(FillerConfig(mode = FillerMode.PROMO_CARD))
            "OFF" -> Outcome.Success(FillerConfig(mode = FillerMode.OFF))
            "CUSTOM_POOL", "KEEP" -> Outcome.Success(existing)
            else -> Outcome.Failure(ClickarrError.Invalid("Unknown filler mode"))
        }
    }

    fun errorResponse(status: HttpStatusCode, message: String): StudioResponse = StudioResponse(
        status = status,
        body = buildJsonObject {
            put("ok", false)
            put("error", message)
        }.toString(),
    )

    fun failureResponse(error: ClickarrError): StudioResponse {
        val status = when (error) {
            is ClickarrError.NotFound -> HttpStatusCode.NotFound
            is ClickarrError.Unauthorized -> HttpStatusCode.Forbidden
            is ClickarrError.Unreachable -> HttpStatusCode.Conflict
            is ClickarrError.Invalid,
            is ClickarrError.Unsupported,
            is ClickarrError.Unknown,
            -> HttpStatusCode.BadRequest
        }
        return errorResponse(status, error.message)
    }
}

/** HTTP response payload produced by [StudioApi] handlers. */
internal data class StudioResponse(val status: HttpStatusCode, val body: String)

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

internal fun JsonObject.intOrNull(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.boolOrNull(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

internal fun JsonObject.strList(key: String): List<String>? =
    (this[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
