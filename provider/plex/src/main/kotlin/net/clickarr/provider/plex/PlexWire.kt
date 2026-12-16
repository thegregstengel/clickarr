package net.clickarr.provider.plex

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Plex Media Server JSON shapes (with Accept: application/json). Only the fields Clickarr reads.
 * These never leave this module; PlexMapper turns them into core:model types.
 */
internal val plexJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
    explicitNulls = false
}

@Serializable
internal data class PlexResponse(@SerialName("MediaContainer") val container: PlexContainer = PlexContainer())

@Serializable
internal data class PlexContainer(
    val size: Int = 0,
    val totalSize: Int? = null,
    val offset: Int? = null,
    val machineIdentifier: String? = null,
    val version: String? = null,
    val friendlyName: String? = null,
    @SerialName("Directory") val directories: List<PlexDirectory> = emptyList(),
    @SerialName("Metadata") val metadata: List<PlexMetadata> = emptyList(),
)

@Serializable
internal data class PlexDirectory(
    val key: String,
    val type: String = "",
    val title: String = "",
    val uuid: String? = null,
    val agent: String? = null,
    val scanner: String? = null,
)

@Serializable
internal data class PlexTag(val tag: String = "")

@Serializable
internal data class PlexImage(
    val type: String? = null,
    val url: String? = null,
)

@Serializable
internal data class PlexMetadata(
    val ratingKey: String,
    val key: String? = null,
    val type: String = "",
    val subtype: String? = null,
    val title: String = "",
    val year: Int? = null,
    val studio: String? = null,
    /** Milliseconds. Metadata-level duration; prefer Media.duration when present. */
    val duration: Long? = null,
    val thumb: String? = null,
    val art: String? = null,
    val theme: String? = null,
    val grandparentArt: String? = null,
    val grandparentTheme: String? = null,
    val summary: String? = null,
    val index: Int? = null,
    val parentIndex: Int? = null,
    val parentRatingKey: String? = null,
    val parentTitle: String? = null,
    val grandparentRatingKey: String? = null,
    val grandparentTitle: String? = null,
    val leafCount: Int? = null,
    val childCount: Int? = null,
    val contentRating: String? = null,
    val originallyAvailableAt: String? = null,
    /** Unix time in seconds when the item was added, used to order a season's new episodes. */
    val addedAt: Long? = null,
    val playlistType: String? = null,
    @SerialName("Genre") val genres: List<PlexTag> = emptyList(),
    @SerialName("Label") val labels: List<PlexTag> = emptyList(),
    @SerialName("Media") val media: List<PlexMedia> = emptyList(),
    @SerialName("Image") val images: List<PlexImage> = emptyList(),
)

@Serializable
internal data class PlexMedia(
    val id: Long? = null,
    val duration: Long? = null,
    val bitrate: Int? = null,
    val width: Int? = null,
    val height: Int? = null,
    val container: String? = null,
    val videoCodec: String? = null,
    val audioCodec: String? = null,
    val deletedAt: Long? = null,
    @SerialName("Part") val parts: List<PlexPart> = emptyList(),
)

@Serializable
internal data class PlexPart(
    val id: Long? = null,
    val key: String? = null,
    val duration: Long? = null,
    val container: String? = null,
    val accessible: Boolean? = null,
    val exists: Boolean? = null,
    val deletedAt: Long? = null,
    @SerialName("Stream") val streams: List<PlexStream> = emptyList(),
)

internal fun PlexPart.isAvailable(): Boolean = accessible != false && exists != false && deletedAt == null

internal fun PlexMedia.isAvailable(): Boolean = deletedAt == null && parts.isNotEmpty() && parts.all { it.isAvailable() }

/** One track of a part. streamType 1 is video, 2 audio, 3 subtitle; a subtitle with a [key] is a separate file. */
@Serializable
internal data class PlexStream(
    val id: Long = 0,
    val streamType: Int = 0,
    val codec: String? = null,
    val languageCode: String? = null,
    val displayTitle: String? = null,
    val key: String? = null,
    val forced: Boolean = false,
    val selected: Boolean = false,
)

// plex.tv account API (api/v2)

@Serializable
internal data class PlexPin(
    val id: Long,
    val code: String,
    val authToken: String? = null,
    val expiresAt: String? = null,
)

@Serializable
internal data class PlexResource(
    val name: String = "",
    val provides: String = "",
    val clientIdentifier: String = "",
    val accessToken: String? = null,
    val owned: Boolean = true,
    val productVersion: String? = null,
    val connections: List<PlexConnection> = emptyList(),
)

@Serializable
internal data class PlexConnection(
    val protocol: String = "http",
    val address: String = "",
    val port: Int = 32400,
    val uri: String = "",
    val local: Boolean = false,
    val relay: Boolean = false,
)
