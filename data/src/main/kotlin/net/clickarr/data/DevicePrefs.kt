package net.clickarr.data

import android.content.Context
import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

internal val Context.deviceStore: DataStore<Preferences> by preferencesDataStore("device_prefs")

/**
 * Device-local state that is never synchronized (proposal 16.1): identity, last channel, UI knobs.
 * Preferences DataStore rather than Proto for now; the key set is tiny.
 */
@Suppress("TooManyFunctions")
class DevicePrefs(context: Context) {
    private val store = context.applicationContext.deviceStore

    /** Stable per install. Read once at startup, hence the single blocking read. */
    val deviceId: String by lazy {
        runBlocking {
            store.data.first()[DEVICE_ID] ?: UUID.randomUUID().toString().also { id -> store.edit { it[DEVICE_ID] = id } }
        }
    }

    val deviceName: Flow<String> = store.data.map { it[DEVICE_NAME] ?: defaultDeviceName() }

    suspend fun deviceNameNow(): String = deviceName.first()

    suspend fun setDeviceName(name: String) {
        store.edit { it[DEVICE_NAME] = name }
    }

    val lastChannelId: Flow<String?> = store.data.map { it[LAST_CHANNEL] }

    suspend fun setLastChannelId(id: String?) {
        store.edit { if (id == null) it.remove(LAST_CHANNEL) else it[LAST_CHANNEL] = id }
    }

    val overlayTimeoutMs: Flow<Int> = store.data.map { it[OVERLAY_TIMEOUT] ?: DEFAULT_OVERLAY_TIMEOUT_MS }

    suspend fun setOverlayTimeoutMs(ms: Int) {
        store.edit { it[OVERLAY_TIMEOUT] = ms.coerceIn(2_000, 10_000) }
    }

    /** Multiplies the display density for the whole UI (Settings, Appearance, Size). 1.0 is the design's 1080p scale. */
    val uiScale: Flow<Float> = store.data.map { it[UI_SCALE] ?: DEFAULT_UI_SCALE }

    suspend fun setUiScale(scale: Float) {
        store.edit { it[UI_SCALE] = scale.coerceIn(MIN_UI_SCALE, 1f) }
    }

    /** Settings, General, Time. A null zone means the device's. */
    val timeZoneId: Flow<String?> = store.data.map { it[TIME_ZONE] }
    val autoTime: Flow<Boolean> = store.data.map { it[AUTO_TIME] ?: true }

    suspend fun setTimeZoneId(id: String?) {
        store.edit { if (id == null) it.remove(TIME_ZONE) else it[TIME_ZONE] = id }
    }

    suspend fun setAutoTime(on: Boolean) {
        store.edit { it[AUTO_TIME] = on }
    }

    /** Settings, Sync: off, local (a LAN household), or drive (Google Drive, ADR 0020). */
    val syncMode: Flow<String> = store.data.map { it[SYNC_MODE] ?: SYNC_OFF }

    suspend fun setSyncMode(mode: String) {
        store.edit { it[SYNC_MODE] = mode }
    }

    /** Which builds the updater offers: nightly or release (Settings, About). */
    val updateChannel: Flow<String> = store.data.map { it[UPDATE_CHANNEL] ?: DEFAULT_UPDATE_CHANNEL }

    suspend fun setUpdateChannel(channel: String) {
        store.edit { it[UPDATE_CHANNEL] = channel }
    }

    /** Settings, Channels: re-read every channel's source from Plex once a day ([LineupRefresher]). */
    val autoRefresh: Flow<Boolean> = store.data.map { it[AUTO_REFRESH] ?: true }
    val lastAutoRefreshAt: Flow<Long?> = store.data.map { it[LAST_REFRESH_AT] }
    val lastAutoRefreshNote: Flow<String?> = store.data.map { it[LAST_REFRESH_NOTE] }

    suspend fun setAutoRefresh(on: Boolean) {
        store.edit { it[AUTO_REFRESH] = on }
    }

    suspend fun recordAutoRefresh(atEpochMs: Long, note: String) {
        store.edit {
            it[LAST_REFRESH_AT] = atEpochMs
            it[LAST_REFRESH_NOTE] = note
        }
    }

    /** Settings, Channels: show the Favorites tab in the shell. Stars in the guide work either way. */
    val favoritesTab: Flow<Boolean> = store.data.map { it[FAVORITES_TAB] ?: true }

    suspend fun setFavoritesTab(on: Boolean) {
        store.edit { it[FAVORITES_TAB] = on }
    }

    /** Settings, Playback, Between programs: the "Coming up next" promo (default) or the countdown card. */
    val betweenPrograms: Flow<String> = store.data.map { it[BETWEEN] ?: BETWEEN_PROMO }

    suspend fun setBetweenPrograms(mode: String) {
        store.edit { it[BETWEEN] = mode }
    }

    /** Settings, Playback, Captions; off until the viewer turns them on here or by holding OK in the player. */
    val captions: Flow<Boolean> = store.data.map { it[CAPTIONS] ?: false }

    suspend fun setCaptions(on: Boolean) {
        store.edit { it[CAPTIONS] = on }
    }

    /** Settings, Playback, Match frame rate: off (default), seamless, or always. */
    val frameRateMatch: Flow<String> = store.data.map { it[FRAME_RATE_MATCH] ?: FRAME_RATE_OFF }

    suspend fun setFrameRateMatch(mode: String) {
        store.edit { it[FRAME_RATE_MATCH] = mode }
    }

    /** Settings, General, Settings lock: the salted hash from [SettingsLock.record], or null when there is no code. */
    val settingsLock: Flow<String?> = store.data.map { it[SETTINGS_LOCK] }

    suspend fun setSettingsLock(record: String?) {
        store.edit { if (record == null) it.remove(SETTINGS_LOCK) else it[SETTINGS_LOCK] = record }
    }

    /** Settings, Plex or Jellyfin: off, watched (mark whole episodes), or progress (also the running position). */
    val watchReporting: Flow<String> = store.data.map { it[WATCH_REPORTING] ?: DEFAULT_WATCH_REPORTING }

    suspend fun setWatchReporting(mode: String) {
        store.edit { it[WATCH_REPORTING] = mode }
    }

    /** How far ahead the guide reaches, in hours (Settings, Channels). */
    val guideHours: Flow<Int> = store.data.map { it[GUIDE_HOURS] ?: DEFAULT_GUIDE_HOURS }

    suspend fun setGuideHours(hours: Int) {
        store.edit { it[GUIDE_HOURS] = hours.coerceIn(MIN_GUIDE_HOURS, MAX_GUIDE_HOURS) }
    }

    /** Palette name for Settings, General, Theme: default, dark, light, or dracula. */
    val theme: Flow<String> = store.data.map { it[THEME] ?: DEFAULT_THEME }

    suspend fun setTheme(name: String) {
        store.edit {
            it[THEME] = name
            it[CABLE_80S_MODE] = name == THEME_CABLE_80S
        }
    }

    /** Settings, General, 80s Cable mode switch: overrides the active theme with the classic 80s palette. */
    val cable80sMode: Flow<Boolean> = store.data.map {
        it[CABLE_80S_MODE] ?: (it[THEME] == THEME_CABLE_80S)
    }

    suspend fun setCable80sMode(on: Boolean) {
        store.edit {
            it[CABLE_80S_MODE] = on
            if (!on && it[THEME] == THEME_CABLE_80S) it[THEME] = DEFAULT_THEME
        }
    }

    /** Settings, Playback, Channel bug: off, fade (default), or always. */
    val watermarkMode: Flow<String> = store.data.map { it[WATERMARK_MODE] ?: WATERMARK_FADE }

    suspend fun setWatermarkMode(mode: String) {
        store.edit { it[WATERMARK_MODE] = mode }
    }

    /** Settings, Playback, Music video chyrons: lower-third title card on music videos. */
    val mtvChyrons: Flow<Boolean> = store.data.map { it[MTV_CHYRONS] ?: true }

    suspend fun setMtvChyrons(on: Boolean) {
        store.edit { it[MTV_CHYRONS] = on }
    }

    /** Settings, Playback, Filler trailers: play server trailers during padded gaps when available. */
    val fillerTrailers: Flow<Boolean> = store.data.map { it[FILLER_TRAILERS] ?: true }

    suspend fun setFillerTrailers(on: Boolean) {
        store.edit { it[FILLER_TRAILERS] = on }
    }

    companion object {
        private val DEVICE_ID = stringPreferencesKey("device_id")
        private val DEVICE_NAME = stringPreferencesKey("device_name")
        private val LAST_CHANNEL = stringPreferencesKey("last_channel")
        private val OVERLAY_TIMEOUT = intPreferencesKey("overlay_timeout_ms")
        const val DEFAULT_OVERLAY_TIMEOUT_MS = 5_000
        private val UI_SCALE = floatPreferencesKey("ui_scale")
        const val DEFAULT_UI_SCALE = 0.65f
        const val MIN_UI_SCALE = 0.5f
        private val THEME = stringPreferencesKey("theme")
        private val CABLE_80S_MODE = booleanPreferencesKey("cable_80s_mode")
        private val GUIDE_HOURS = intPreferencesKey("guide_hours")
        private val UPDATE_CHANNEL = stringPreferencesKey("update_channel")
        private val SYNC_MODE = stringPreferencesKey("sync_mode")
        private val TIME_ZONE = stringPreferencesKey("time_zone")
        private val AUTO_TIME = booleanPreferencesKey("auto_time")
        private val AUTO_REFRESH = booleanPreferencesKey("auto_refresh")
        private val LAST_REFRESH_AT = longPreferencesKey("last_auto_refresh_at")
        private val LAST_REFRESH_NOTE = stringPreferencesKey("last_auto_refresh_note")
        private val WATCH_REPORTING = stringPreferencesKey("watch_reporting")
        private val SETTINGS_LOCK = stringPreferencesKey("settings_lock")
        private val FAVORITES_TAB = booleanPreferencesKey("favorites_tab")
        private val CAPTIONS = booleanPreferencesKey("captions")
        private val FRAME_RATE_MATCH = stringPreferencesKey("frame_rate_match")
        private val BETWEEN = stringPreferencesKey("between_programs")
        private val WATERMARK_MODE = stringPreferencesKey("watermark_mode")
        private val MTV_CHYRONS = booleanPreferencesKey("mtv_chyrons")
        private val FILLER_TRAILERS = booleanPreferencesKey("filler_trailers")
        const val WATERMARK_OFF = "off"
        const val WATERMARK_FADE = "fade"
        const val WATERMARK_ALWAYS = "always"
        const val FRAME_RATE_OFF = "off"
        const val FRAME_RATE_SEAMLESS = "seamless"
        const val FRAME_RATE_ALWAYS = "always"
        const val BETWEEN_PROMO = "promo"
        const val BETWEEN_COUNTDOWN = "countdown"
        const val WATCH_OFF = "off"
        const val WATCH_WATCHED = "watched"
        const val WATCH_PROGRESS = "progress"
        const val DEFAULT_WATCH_REPORTING = WATCH_OFF
        const val SYNC_OFF = "off"
        const val SYNC_LOCAL = "local"
        const val SYNC_DRIVE = "drive"
        const val DEFAULT_UPDATE_CHANNEL = "release"
        const val DEFAULT_GUIDE_HOURS = 6
        const val MIN_GUIDE_HOURS = 3
        const val MAX_GUIDE_HOURS = 24
        const val DEFAULT_THEME = "default"
        const val THEME_CABLE_80S = "cable80s"

        fun defaultDeviceName(): String = Build.MODEL.ifBlank { "Clickarr TV" }
    }
}
