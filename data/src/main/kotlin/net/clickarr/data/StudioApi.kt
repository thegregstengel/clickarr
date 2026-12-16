package net.clickarr.data

import io.ktor.http.HttpStatusCode
import kotlin.time.Duration
import kotlinx.coroutines.flow.first
import kotlinx.datetime.Instant
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import net.clickarr.core.common.AppTime
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Clock
import net.clickarr.core.common.Outcome
import net.clickarr.core.common.flatMap
import net.clickarr.core.model.Channel
import net.clickarr.core.model.ChannelGroupId
import net.clickarr.core.model.ChannelIcon
import net.clickarr.core.model.ChannelId
import net.clickarr.core.model.LibraryKind
import net.clickarr.core.model.MediaFilter
import net.clickarr.core.model.MediaRef
import net.clickarr.core.model.NativeItemId
import net.clickarr.core.model.OrderingMode
import net.clickarr.core.model.ProgrammingSource
import net.clickarr.core.model.ProviderId
import net.clickarr.core.scheduling.ScheduleStrategy
import net.clickarr.provider.api.MediaProvider

/** JSON API handlers backing [StudioServer]. */
internal class StudioApi(
    private val channels: ChannelRepository,
    private val groups: ChannelGroupRepository,
    private val registry: ProviderRegistry,
    private val strategy: ScheduleStrategy,
    private val clock: Clock,
    private val prefs: DevicePrefs,
) {
    private data class CreateSpec(
        val provider: MediaProvider,
        val libRef: MediaRef?,
        val recentlyAdded: Boolean,
        val filter: MediaFilter,
        val order: OrderingMode,
        val rounding: Duration?,
        val icon: ChannelIcon?,
    )

    suspend fun state(): StudioResponse {
        val now = clock.now()
        val deviceName = prefs.deviceNameNow().ifBlank { "Clickarr TV" }
        val favs = channels.favorites.first()
        val channelList = channels.all().sortedBy { it.number }
        val channelRows = channelList.map { ch -> channelJson(ch, ch.id in favs, now) }
        val groupList = groups.list()
        val libraryRows = librariesJson()
        val payload = buildJsonObject {
            put("ok", true)
            put("deviceName", deviceName)
            putJsonArray("channels") { channelRows.forEach(::add) }
            putJsonArray("groups") {
                groupList.forEach { grp ->
                    add(
                        buildJsonObject {
                            put("id", grp.id.value)
                            put("name", grp.name)
                            putJsonArray("channelIds") { grp.channelIds.forEach { add(JsonPrimitive(it.value)) } }
                        },
                    )
                }
            }
            putJsonArray("libraries") { libraryRows.forEach(::add) }
            putJsonArray("badges") {
                StudioModels.badges.forEach { badge ->
                    add(
                        buildJsonObject {
                            put("code", badge.code)
                            put("label", badge.label)
                            put("accentHex", StudioModels.hexColor(badge.accentHex))
                        },
                    )
                }
            }
        }
        return StudioResponse(HttpStatusCode.OK, payload.toString())
    }

    suspend fun createChannel(body: JsonObject): StudioResponse {
        val spec = when (val parsed = parseCreate(body)) {
            is Outcome.Success -> parsed.value
            is Outcome.Failure -> return StudioModels.failureResponse(parsed.error)
        }
        val number = body.intOrNull("number")?.takeIf { it > 0 } ?: channels.nextFreeNumber()
        val explicitName = body.str("name")?.trim().orEmpty()
        val name = explicitName.ifEmpty { defaultChannelName(spec, number) }
        val source = if (spec.recentlyAdded) {
            ProgrammingSource.RecentlyAdded(providerId = spec.provider.id, library = spec.libRef)
        } else {
            ProgrammingSource.Library(library = requireNotNull(spec.libRef), filter = spec.filter)
        }
        return when (
            val created = channels.create(
                number = number,
                name = name,
                source = source,
                order = spec.order,
                slotRounding = spec.rounding,
                icon = spec.icon,
            )
        ) {
            is Outcome.Success -> okJson {
                put("id", created.value.id.value)
                put("number", created.value.number)
                put("name", created.value.name)
            }
            is Outcome.Failure -> StudioModels.failureResponse(created.error)
        }
    }

    suspend fun updateChannel(id: String, body: JsonObject): StudioResponse {
        val existing = channels.byId(ChannelId(id))
            ?: return StudioModels.errorResponse(HttpStatusCode.NotFound, "Channel not found")
        val updated = when (val edited = applyEdits(existing, body)) {
            is Outcome.Success -> edited.value
            is Outcome.Failure -> return StudioModels.failureResponse(edited.error)
        }
        return outcomeUnit(channels.update(updated).map { Unit })
    }

    suspend fun setFavorite(id: String, body: JsonObject): StudioResponse {
        val fav = body.boolOrNull("favorite")
            ?: return StudioModels.errorResponse(HttpStatusCode.BadRequest, "Missing favorite flag")
        channels.setFavorite(ChannelId(id), fav)
        return okJson()
    }

    suspend fun deleteChannel(id: String): StudioResponse {
        channels.delete(ChannelId(id))
        return okJson()
    }

    suspend fun reorderChannels(body: JsonObject): StudioResponse {
        val orderedIds = body.strList("orderedIds")?.map(::ChannelId)
            ?: return StudioModels.errorResponse(HttpStatusCode.BadRequest, "Missing orderedIds")
        return outcomeUnit(channels.reorderRegulars(orderedIds))
    }

    suspend fun handleGroup(body: JsonObject): StudioResponse = when (body.str("action")?.trim()) {
        "create" -> when (val created = groups.create(body.str("name").orEmpty())) {
            is Outcome.Success -> okJson {
                put("id", created.value.id.value)
                put("name", created.value.name)
            }
            is Outcome.Failure -> StudioModels.failureResponse(created.error)
        }
        "rename" -> {
            val id = body.str("id")?.trim().orEmpty()
            if (id.isEmpty()) {
                StudioModels.errorResponse(HttpStatusCode.BadRequest, "Missing group id")
            } else {
                outcomeUnit(groups.rename(ChannelGroupId(id), body.str("name").orEmpty()))
            }
        }
        "delete" -> {
            val id = body.str("id")?.trim().orEmpty()
            if (id.isEmpty()) {
                StudioModels.errorResponse(HttpStatusCode.BadRequest, "Missing group id")
            } else {
                outcomeUnit(groups.delete(ChannelGroupId(id)))
            }
        }
        "setMembers" -> {
            val id = body.str("id")?.trim().orEmpty()
            val memberIds = body.strList("channelIds")?.map(::ChannelId)?.toSet()
            if (id.isEmpty() || memberIds == null) {
                StudioModels.errorResponse(HttpStatusCode.BadRequest, "Missing group id or channelIds")
            } else {
                outcomeUnit(groups.setMembers(ChannelGroupId(id), memberIds))
            }
        }
        else -> StudioModels.errorResponse(HttpStatusCode.BadRequest, "Unknown group action")
    }

    private suspend fun channelJson(ch: Channel, isFav: Boolean, now: Instant): JsonObject {
        val lineup = channels.lineup(ch.lineup)
        val extras = channels.extraLineups(ch)
        val airing = lineup?.let { strategy.airingAt(ch, it, now, extras) }
        val onNow = airing?.let { slot ->
            listOfNotNull(
                slot.entry.title.takeIf { it.isNotBlank() },
                slot.entry.subtitle?.takeIf { it.isNotBlank() },
            ).joinToString(" — ")
        }
        val badge = ch.icon as? ChannelIcon.Badge
        val glyph = ch.icon as? ChannelIcon.Glyph
        return buildJsonObject {
            put("id", ch.id.value)
            put("number", ch.number)
            put("name", ch.name)
            put("favorite", isFav)
            put("order", ch.order.name)
            put("slotRoundingMinutes", ch.slotRounding?.inWholeMinutes?.toInt())
            put("badgeCode", badge?.code)
            put("badgeAccent", badge?.accentHex?.let(StudioModels::hexColor))
            put("glyphName", glyph?.name)
            put("hasCustomIcon", ch.icon is ChannelIcon.Glyph || ch.icon is ChannelIcon.Art)
            put("fillerMode", ch.filler?.mode?.name)
            put("hasDayparts", ch.schedule?.blocks?.isNotEmpty() == true)
            put("holiday", ch.holiday?.label)
            put("onNow", onNow)
        }
    }

    private suspend fun librariesJson(): List<JsonObject> {
        val rows = ArrayList<JsonObject>()
        for (provider in registry.providers.value.values) {
            val libs = provider.libraries().getOrNull().orEmpty().filter { it.kind != LibraryKind.OTHER }
            for (lib in libs) {
                rows.add(
                    buildJsonObject {
                        put("providerId", lib.ref.provider.value)
                        put("itemId", lib.ref.id.value)
                        put("name", lib.name)
                        put("kind", lib.kind.name)
                        put("serverName", provider.server.name)
                    },
                )
            }
        }
        return rows
    }

    private fun parseCreate(body: JsonObject): Outcome<CreateSpec> {
        val provider = body.str("libraryProviderId")?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { registry.get(ProviderId(it)) }
            ?: return Outcome.Failure(ClickarrError.Invalid("Select a connected server library first"))
        val recentlyAdded = body.boolOrNull("recentlyAdded") == true
        val itemId = body.str("libraryItemId")?.trim().orEmpty()
        if (!recentlyAdded && itemId.isEmpty()) {
            return Outcome.Failure(ClickarrError.Invalid("Select a library first"))
        }
        val libRef = itemId.takeIf { it.isNotEmpty() }?.let { MediaRef(provider.id, NativeItemId(it)) }
        val genres = body.str("genre")?.split(",")?.map { it.trim() }?.filter { it.isNotEmpty() }?.toSet().orEmpty()
        return StudioModels.parseDecades(body.str("decade")).flatMap { decades ->
            StudioModels.parseOrder(body.str("order"), OrderingMode.SHUFFLE).flatMap { order ->
                StudioModels.parseRounding(body.intOrNull("slotRoundingMinutes")).flatMap { rounding ->
                    StudioModels.parseIconUpdate(null, body).map { icon ->
                        CreateSpec(
                            provider = provider,
                            libRef = libRef,
                            recentlyAdded = recentlyAdded,
                            filter = MediaFilter(genres = genres, decades = decades),
                            order = order,
                            rounding = rounding,
                            icon = icon,
                        )
                    }
                }
            }
        }
    }

    private suspend fun defaultChannelName(spec: CreateSpec, number: Int): String {
        val libName = spec.libRef?.let { ref ->
            spec.provider.libraries().getOrNull()?.firstOrNull { it.ref == ref }?.name
        }
        if (spec.recentlyAdded) {
            return if (libName != null) "$libName Recently Added" else "Recently Added"
        }
        val parts = buildList {
            spec.filter.decades.firstOrNull()?.let { add("${it}s") }
            spec.filter.genres.firstOrNull()?.let(::add)
            libName?.let(::add)
        }
        return parts.joinToString(" ").ifBlank { "Channel $number" }
    }

    private fun applyEdits(existing: Channel, body: JsonObject): Outcome<Channel> {
        val name = if ("name" in body) body.str("name")?.trim().orEmpty() else existing.name
        if (name.isEmpty()) return Outcome.Failure(ClickarrError.Invalid("Channel name cannot be blank"))
        val number = if ("number" in body) body.intOrNull("number") ?: 0 else existing.number
        if (number <= 0) return Outcome.Failure(ClickarrError.Invalid("Channel number must be at least 1"))
        val schedule = when (body.boolOrNull("hasDayparts")) {
            true -> existing.schedule?.takeIf { it.blocks.isNotEmpty() }
                ?: StudioModels.defaultDaypartSchedule(AppTime.zone.id)
            false -> null
            null -> existing.schedule
        }
        val roundingOut = if ("slotRoundingMinutes" in body) {
            StudioModels.parseRounding(body.intOrNull("slotRoundingMinutes"))
        } else {
            Outcome.Success(existing.slotRounding)
        }
        return StudioModels.parseOrder(body.str("order"), existing.order).flatMap { order ->
            roundingOut.flatMap { rounding ->
                StudioModels.parseIconUpdate(existing.icon, body).flatMap { icon ->
                    StudioModels.parseFillerUpdate(existing.filler, body).map { filler ->
                        existing.copy(
                            name = name,
                            number = number,
                            order = order,
                            slotRounding = rounding,
                            icon = icon,
                            filler = filler,
                            schedule = schedule,
                        )
                    }
                }
            }
        }
    }

    private fun outcomeUnit(outcome: Outcome<Unit>): StudioResponse = when (outcome) {
        is Outcome.Success -> okJson()
        is Outcome.Failure -> StudioModels.failureResponse(outcome.error)
    }

    private fun okJson(extra: JsonObjectBuilder.() -> Unit = {}): StudioResponse =
        StudioResponse(
            status = HttpStatusCode.OK,
            body = buildJsonObject {
                put("ok", true)
                extra()
            }.toString(),
        )
}
