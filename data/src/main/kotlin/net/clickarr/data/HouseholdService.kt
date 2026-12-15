package net.clickarr.data

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.ktor.server.engine.EmbeddedServer
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.map
import net.clickarr.core.database.HouseholdDeviceEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.Clock as KxClock
import kotlinx.datetime.Instant
import net.clickarr.core.common.AppTime
import net.clickarr.core.common.ClickarrError
import net.clickarr.core.common.Clock
import net.clickarr.core.common.Log
import net.clickarr.core.common.OffsetClock
import net.clickarr.core.common.Outcome
import net.clickarr.core.common.flatMap
import net.clickarr.core.database.ClickarrDatabase
import net.clickarr.core.database.HouseholdEntity
import net.clickarr.core.database.toModel
import net.clickarr.core.model.DeviceId
import net.clickarr.core.model.HouseholdDevice
import net.clickarr.core.model.HouseholdState
import net.clickarr.core.scheduling.SCHEDULER_VERSION
import net.clickarr.core.secrets.SecretStore
import net.clickarr.household.client.HouseholdClient
import net.clickarr.household.coordinator.TlsFrontDoor
import net.clickarr.household.client.pinnedTo
import net.clickarr.household.client.TrustOnFirstUse
import net.clickarr.household.client.HouseholdJoin
import net.clickarr.household.coordinator.Coordinator
import net.clickarr.household.discovery.DeviceIdentity
import net.clickarr.household.discovery.DiscoveredCoordinator
import net.clickarr.household.discovery.HouseholdDiscovery
import net.clickarr.household.protocol.Command
import net.clickarr.household.protocol.Event
import net.clickarr.household.protocol.HouseholdReducer
import net.clickarr.household.protocol.MIN_PAIRING_VERSION
import net.clickarr.household.protocol.PROTOCOL_VERSION
import net.clickarr.household.protocol.PairCompleteResponse
import net.clickarr.household.protocol.Pairing
import okhttp3.OkHttpClient

/**
 * This install's place in a Clickarr Household (proposal 14, 15). One of three roles:
 *
 *  - None: channels are local; edits write the database directly.
 *  - Coordinator: runs the HTTP server, owns the canonical state, advertises on the LAN.
 *  - Member: keeps a cached copy, follows the coordinator's events, sends edits as commands.
 *
 * Transport is TLS from the device certificate (ADR 0013): a TlsFrontDoor on the LAN port in front of a
 * loopback-only engine. Members pin the coordinator's certificate fingerprint on first use. Plain HTTP is
 * the fallback only when the device cannot start TLS, and it is advertised as such.
 */
@Singleton
@Suppress("TooManyFunctions")
class HouseholdService @Inject constructor(
    @ApplicationContext context: Context,
    private val db: ClickarrDatabase,
    private val secrets: SecretStore,
    private val prefs: DevicePrefs,
    private val okHttp: OkHttpClient,
    private val registry: ProviderRegistry,
    private val googleOAuth: GoogleOAuthConfig,
    @net.clickarr.di.ApplicationScope private val scope: CoroutineScope,
) {
    sealed interface Role {
        data object None : Role
        data class Coordinator(
            val port: Int,
            val pin: net.clickarr.household.coordinator.Coordinator.ActivePin?,
            val tls: Boolean = true,
        ) : Role
        data class Member(val baseUrl: String, val connected: Boolean, val lastSync: Instant?) : Role

        /** Google Drive holds the household document (ADR 0020). */
        data object Drive : Role
    }

    private val rawClock = Clock { KxClock.System.now() }
    /** SNTP-corrected clock used by coordinator & Drive so members never drift off the coordinator's own UI clock. */
    private val sntpClock = OffsetClock(rawClock) { AppTime.networkOffsetMs }
    private val store = RoomCoordinatorStore(db, secrets) { sntpClock.now() }
    private val discovery = HouseholdDiscovery(context)

    val driveConfigured: Boolean get() = googleOAuth.configured
    val drive: DriveSync by lazy {
        val auth = GoogleDeviceAuth(googleOAuth, okHttp, secrets)
        DriveSync(auth, DriveAppData(okHttp, token = { auth.accessToken() }), store, db, registry, sntpClock, scope)
    }

    private val _role = MutableStateFlow<Role>(Role.None)
    val role: StateFlow<Role> = _role.asStateFlow()

    val household: Flow<HouseholdEntity?> = db.household().observe()
    val devices: Flow<List<HouseholdDevice>> = db.household().observeDevices().map { list -> list.map { it.toModel() } }

    private var coordinator: Coordinator? = null
    private var server: EmbeddedServer<*, *>? = null
    private var frontDoor: TlsFrontDoor? = null
    private var tickJob: Job? = null
    private var memberJob: Job? = null
    private var client: HouseholdClient? = null
    private val syncMutex = Mutex()
    @Volatile
    private var memberToken: String? = null

    private val selfId get() = DeviceId(prefs.deviceId)

    suspend fun start() {
        val h = db.household().get()
        when {
            h?.role == RoomCoordinatorStore.ROLE_COORDINATOR -> startCoordinator()
            h?.role == RoomCoordinatorStore.ROLE_MEMBER -> startMember(h)
            prefs.syncMode.first() == DevicePrefs.SYNC_DRIVE && googleOAuth.configured -> startDrive()
            else -> _role.value = Role.None
        }
    }

    // ---- Google Drive ----

    /** Drive mode needs a household row to hang the state on; make one on first use. */
    suspend fun startDrive() {
        if (db.household().get() == null) {
            val now = sntpClock.now().toEpochMilliseconds()
            db.household().upsert(
                HouseholdEntity(
                    householdId = UUID.randomUUID().toString(), name = "My Clickarr", coordinatorDeviceId = selfId.value,
                    createdAtEpochMs = now, role = ROLE_DRIVE, revision = 1, schedulerVersion = SCHEDULER_VERSION,
                    coordinatorBaseUrl = null, coordinatorFingerprint = null, lastSyncEpochMs = null,
                ),
            )
            db.household().replaceDevices(listOf(HouseholdDeviceEntity(selfId.value, prefs.deviceNameNow(), now, now)))
        }
        prefs.setSyncMode(DevicePrefs.SYNC_DRIVE)
        _role.value = Role.Drive
        drive.start()
    }

    // ---- Coordinator ----

    suspend fun createHousehold(name: String): Outcome<Unit> {
        if (_role.value !is Role.None) return Outcome.Failure(ClickarrError.Invalid("Already in a household"))
        val now = sntpClock.now()
        db.household().upsert(
            HouseholdEntity(
                householdId = UUID.randomUUID().toString(),
                name = name.ifBlank { "Home" },
                coordinatorDeviceId = selfId.value,
                createdAtEpochMs = now.toEpochMilliseconds(),
                role = RoomCoordinatorStore.ROLE_COORDINATOR,
                revision = 1,
                schedulerVersion = SCHEDULER_VERSION,
                coordinatorBaseUrl = null,
                coordinatorFingerprint = null,
                lastSyncEpochMs = now.toEpochMilliseconds(),
            ),
        )
        val self = HouseholdDeviceEntity(
            selfId.value, prefs.deviceNameNow(), now.toEpochMilliseconds(), now.toEpochMilliseconds(),
        )
        db.household().replaceDevices(listOf(self))
        return startCoordinator()
    }

    private suspend fun startCoordinator(): Outcome<Unit> {
        val loaded = store.loadState() ?: return Outcome.Failure(ClickarrError.Invalid("No household to coordinate"))
        val initial = if (loaded.schedulerVersion < SCHEDULER_VERSION) {
            loaded.copy(schedulerVersion = SCHEDULER_VERSION).also { store.saveState(it) }
        } else {
            loaded
        }
        Log.d(TAG) { "starting coordinator for ${initial.household.name} (rev ${initial.revision})" }
        val c = Coordinator(initial, store, sntpClock, fingerprint = { DeviceIdentity.fingerprint() })
        c.start()
        coordinator = c
        val listening = CoordinatorListener.start(c)
            ?: return Outcome.Failure(ClickarrError.Unknown("Could not start the household server"))
        server = listening.server
        frontDoor = listening.door
        val port = listening.port
        HouseholdClockOffset.reset()
        _role.value = Role.Coordinator(port, null, listening.tls)
        Log.d(TAG) { "coordinator listening on $port, tls=${listening.tls}" }
        val fingerprint = runCatching { DeviceIdentity.fingerprint() }.getOrElse {
            Log.w(TAG, it) { "device identity unavailable" }
            ""
        }
        discovery.advertise(
            HouseholdDiscovery.Advertisement(
                serviceName = "Clickarr ${prefs.deviceNameNow()}",
                port = port,
                householdId = initial.household.id.value,
                householdName = initial.household.name,
                deviceId = selfId.value,
                fingerprint = fingerprint,
                role = "coordinator",
                tls = listening.tls,
            ),
        )
        tickJob?.cancel()
        tickJob = scope.launch {
            while (true) {
                delay(1.minutes)
                c.tick()
                _role.update { r -> if (r is Role.Coordinator) r.copy(pin = r.pin?.takeIf { it.expiresAt > sntpClock.now() }) else r }
            }
        }
        Log.i(TAG) { "coordinator up on $port" }
        // Record this TV's media server, so a TV signed in to another server is refused when it joins (ADR 0022).
        registry.primary?.server?.takeUnless { ServerMatch.listed(it, initial.servers) }
            ?.let { c.apply(Command.RegisterServer(ServerMatch.location(it)), selfId) }
        return Outcome.Success(Unit)
    }

    fun beginAddDevice(): Coordinator.ActivePin? {
        val pin = coordinator?.beginAcceptingJoins() ?: return null
        _role.update { r -> if (r is Role.Coordinator) r.copy(pin = pin) else r }
        return pin
    }

    fun stopAddDevice() {
        coordinator?.stopAcceptingJoins()
        _role.update { r -> if (r is Role.Coordinator) r.copy(pin = null) else r }
    }

    suspend fun removeDevice(id: DeviceId): Outcome<Unit> = apply(Command.RemoveDevice(id)).map { }

    // ---- Member ----

    /** Only coordinators advertising TLS are offered; a `tls=0` advertisement is not joinable. */
    fun discover(): Flow<List<DiscoveredCoordinator>> = discovery.browse().map { list -> list.filter { it.tls } }

    suspend fun join(baseUrl: String, coordinatorFingerprint: String?, pin: String): Outcome<Unit> {
        if (_role.value !is Role.None) return Outcome.Failure(ClickarrError.Invalid("Already in a household"))
        val typed = baseUrl.trim().trimEnd('/')
        // TLS only. A typed address gets https; an http:// address is refused rather than silently downgraded.
        if (typed.startsWith("http://", ignoreCase = true)) {
            return Outcome.Failure(ClickarrError.Invalid("Households talk over TLS only; enter the address without http://"))
        }
        val candidates = listOf(if ("://" in typed) typed else "https://$typed")
        // Refuse a household whose lineup is on another media server; nothing is saved, so this TV stays as it was.
        val checked = pairAny(candidates, coordinatorFingerprint, pin).flatMap { p ->
            ServerMatch.mismatch(registry.primary?.server, p.response.state.servers, "household")
                ?.let { Outcome.Failure(ClickarrError.Invalid("${it.message} Sign in to the same server to join.")) }
                ?: Outcome.Success(p)
        }
        val p = when (val r = checked) {
            is Outcome.Success -> r.value
            is Outcome.Failure -> return r
        }
        val paired = p.response
        Log.i(TAG) { "paired with ${paired.householdId.value} (rev ${paired.state.revision}) at ${p.url}" }
        secrets.put(MEMBER_TOKEN, paired.deviceToken)
        memberToken = paired.deviceToken
        store.saveState(paired.state)
        Log.d(TAG) { "member state saved" }
        val now = sntpClock.now().toEpochMilliseconds()
        db.household().get()?.let {
            db.household().upsert(
                it.copy(
                    role = RoomCoordinatorStore.ROLE_MEMBER,
                    coordinatorBaseUrl = p.url,
                    coordinatorFingerprint = p.fingerprint,
                    lastSyncEpochMs = now,
                ),
            )
        }
        db.household().get()?.let { startMember(it) }
        Log.i(TAG) { "joined as member; role=${_role.value::class.simpleName}" }
        return Outcome.Success(Unit)
    }

    private class Paired(val response: PairCompleteResponse, val url: String, val fingerprint: String)

    /** Tries each address in turn, moving on only when the coordinator was unreachable there. */
    private suspend fun pairAny(urls: List<String>, coordinatorFingerprint: String?, pin: String): Outcome<Paired> {
        var last: Outcome<Paired> = Outcome.Failure(ClickarrError.Unreachable("No address to try"))
        for (url in urls) {
            last = pairWith(url, coordinatorFingerprint, pin)
            if (last is Outcome.Success || (last as Outcome.Failure).error !is ClickarrError.Unreachable) break
        }
        return last
    }

    /**
     * Probe the coordinator, check versions, and run the pairing exchange. Over TLS the certificate seen on the
     * wire is the coordinator's identity and the pairing proof binds it; a device in the middle presenting its
     * own certificate cannot finish pairing. Over plain HTTP the only identity is what the coordinator states.
     */
    private suspend fun pairWith(url: String, coordinatorFingerprint: String?, pin: String): Outcome<Paired> {
        val advertised = coordinatorFingerprint?.takeIf { it.isNotBlank() }
        val trust = TrustOnFirstUse(advertised)
        val probe = HouseholdClient(okHttp.pinnedTo(trust), url) { null }
        val info = when (val r = probe.info()) {
            is Outcome.Success -> r.value
            is Outcome.Failure -> return r
        }
        // The pairing proof binds the certificate this TV actually saw; a claimed fingerprint is never a substitute.
        val observed = trust.observed
        val problem = when {
            info.protocolVersion > PROTOCOL_VERSION -> ClickarrError.Unsupported("Update Clickarr on this TV to join")
            info.protocolVersion < MIN_PAIRING_VERSION -> ClickarrError.Unsupported("Update Clickarr on the other TV first")
            observed == null -> ClickarrError.Unauthorized("No TLS identity was observed for that TV")
            advertised != null && info.fingerprint.isNotBlank() && advertised != info.fingerprint ->
                ClickarrError.Unauthorized("That TV's identity does not match what was advertised")
            else -> null
        }
        if (problem != null || observed == null) return Outcome.Failure(problem ?: ClickarrError.Unauthorized("No TLS identity"))
        return HouseholdJoin.join(probe, selfId, prefs.deviceNameNow(), DeviceIdentity.fingerprint(), observed, pin)
            .map { Paired(it, url, observed) }
    }

    private suspend fun startMember(h: HouseholdEntity) {
        val url = h.coordinatorBaseUrl ?: return
        val fingerprint = h.coordinatorFingerprint?.takeIf { it.isNotBlank() }
        if (fingerprint == null) {
            Log.e(TAG) { "refusing to connect member without pinned coordinator fingerprint" }
            _role.value = Role.Member(url, connected = false, lastSync = h.lastSyncEpochMs?.let(Instant::fromEpochMilliseconds))
            return
        }
        memberToken = secrets.get(MEMBER_TOKEN)
        val pinned = okHttp.pinnedTo(TrustOnFirstUse(fingerprint))
        val c = HouseholdClient(pinned, url) { memberToken }
        client = c
        _role.value = Role.Member(url, connected = false, lastSync = h.lastSyncEpochMs?.let(Instant::fromEpochMilliseconds))
        Log.d(TAG) { "member of ${h.name} via $url" }
        memberJob?.cancel()
        memberJob = scope.launch { memberLoop(c) }
    }

    private suspend fun memberLoop(c: HouseholdClient) {
        var backoff = 5.seconds
        while (true) {
            val ok = syncOnce(c)
            if (ok) {
                backoff = 5.seconds
                _role.update { r -> if (r is Role.Member) r.copy(connected = true, lastSync = sntpClock.now()) else r }
                // Follow events until the socket drops, with a safety poll every five minutes.
                val watcher = scope.launch { while (true) { delay(5.minutes); syncOnce(c) } }
                try {
                    c.events()
                        .catch { e -> Log.w(TAG, e) { "events socket closed; will reconnect" } }
                        .onEach { ev -> if (ev is Event.RevisionChanged) syncOnce(c) }
                        .collect()
                } finally {
                    watcher.cancel()
                }
            }
            _role.update { r -> if (r is Role.Member) r.copy(connected = false) else r }
            delay(backoff)
            backoff = minOf(backoff * 2, 60.seconds)
        }
    }

    /**
     * Pull the coordinator's state. Serialized via [syncMutex] so overlapping polls/events cannot apply older
     * state on top of newer state. Skips the second /v1/state RTT when /v1/info already proves revisions match.
     */
    private suspend fun syncOnce(c: HouseholdClient, force: Boolean = false): Boolean = syncMutex.withLock {
        val local = db.household().get()?.revision
        val remote = syncRemoteRevision(c) ?: return@withLock false
        if (!force && local != null && remote <= local) {
            _role.update { role -> if (role is Role.Member) role.copy(connected = true, lastSync = sntpClock.now()) else role }
            return@withLock true
        }
        val known = if (force || local == null || remote > local) null else local
        when (val r = c.state(known)) {
            is Outcome.Success -> {
                if (!syncApplyFetch(c, r.value, local, remote)) return@withLock false
                _role.update { role -> if (role is Role.Member) role.copy(connected = true, lastSync = sntpClock.now()) else role }
                true
            }
            is Outcome.Failure -> {
                Log.w(TAG) { "sync failed: ${r.error.message}" }
                false
            }
        }
    }

    private suspend fun syncRemoteRevision(c: HouseholdClient): Long? = when (val info = c.info()) {
        is Outcome.Success -> {
            HouseholdClockOffset.observe(info.value.now.toEpochMilliseconds(), rawClock.now().toEpochMilliseconds())
            info.value.revision
        }
        is Outcome.Failure -> {
            Log.w(TAG) { "sync: info failed: ${info.error.message}" }
            null
        }
    }

    private suspend fun syncApplyFetch(
        c: HouseholdClient,
        fetch: HouseholdClient.StateFetch,
        local: Long?,
        remote: Long,
    ): Boolean {
        when (fetch) {
            is HouseholdClient.StateFetch.Fresh -> applyRemote(fetch.state)
            is HouseholdClient.StateFetch.NotModified -> {
                if (remote <= (local ?: -1L)) return true
                // Info said we were behind but state returned 304; force an unconditional pull once.
                Log.w(TAG) { "sync: info revision $remote ahead of local $local after 304; forcing pull" }
                when (val again = c.state(null)) {
                    is Outcome.Success -> {
                        val forced = again.value
                        if (forced is HouseholdClient.StateFetch.Fresh) applyRemote(forced.state)
                    }
                    is Outcome.Failure -> {
                        Log.w(TAG) { "sync forced pull failed: ${again.error.message}" }
                        return false
                    }
                }
            }
        }
        return true
    }

    private suspend fun applyRemote(state: HouseholdState) {
        if (state.schedulerVersion > SCHEDULER_VERSION) {
            Log.w(TAG) { "coordinator runs scheduler v${state.schedulerVersion}; this build has v$SCHEDULER_VERSION, not applying" }
            return
        }
        ServerMatch.mismatch(registry.primary?.server, state.servers, "household")?.let {
            Log.w(TAG) { "not applying the household state: ${it.message}" }
            return
        }
        HouseholdReducer().validateState(state)?.let {
            Log.w(TAG) { "rejected invalid household state: ${it.message}" }
            return
        }
        store.saveState(state)
    }

    /** Settings, Sync now: always download the coordinator document, even when the ETag matches. */
    suspend fun syncNow() {
        client?.let { syncOnce(it, force = true) }
    }

    /**
     * Manual coordinator migration (proposal Phase 4): this member becomes the coordinator from its cached
     * copy of the state. The old coordinator should be dissolved; the other TVs leave and join this one.
     */
    suspend fun promoteToCoordinator(): Outcome<Unit> {
        if (_role.value !is Role.Member) return Outcome.Failure(ClickarrError.Invalid("Only a member can take over"))
        val state = store.loadState() ?: return Outcome.Failure(ClickarrError.Invalid("No household state to take over"))
        memberJob?.cancel(); memberJob = null
        client = null
        memberToken = null
        secrets.remove(MEMBER_TOKEN)
        store.saveState(state.copy(household = state.household.copy(coordinator = selfId), revision = state.revision + 1))
        db.household().get()?.let {
            db.household().upsert(
                it.copy(
                    role = RoomCoordinatorStore.ROLE_COORDINATOR,
                    coordinatorDeviceId = selfId.value,
                    coordinatorBaseUrl = null,
                    coordinatorFingerprint = null,
                ),
            )
        }
        Log.i(TAG) { "promoted to coordinator" }
        return startCoordinator()
    }

    // ---- Shared ----

    /**
     * Route a write through the household. Returns Success(true) when the household handled it,
     * Success(false) when this device is not in a household (caller writes locally), or the failure.
     */
    suspend fun apply(command: Command): Outcome<Boolean> = when (val r = _role.value) {
        is Role.None -> Outcome.Success(false)
        is Role.Drive -> drive.apply(command).map { true }
        is Role.Coordinator -> coordinator?.apply(command, selfId)?.map { true }
            ?: Outcome.Failure(ClickarrError.Unreachable("Household coordinator is not running"))
        is Role.Member -> {
            val c = client ?: return Outcome.Failure(ClickarrError.Unreachable("Not connected to the household"))
            when (val sent = c.send(command)) {
                is Outcome.Success -> {
                    syncOnce(c)
                    Outcome.Success(true)
                }
                is Outcome.Failure -> Outcome.Failure(offlineMessage(r, sent.error))
            }
        }
    }

    suspend fun leave() {
        if (_role.value is Role.Drive) {
            drive.stop()
            drive.forget()
            prefs.setSyncMode(DevicePrefs.SYNC_OFF)
        }
        memberJob?.cancel(); memberJob = null
        tickJob?.cancel(); tickJob = null
        discovery.stopAdvertising()
        frontDoor?.stop()
        frontDoor = null
        withContext(Dispatchers.IO) { server?.stop(200, 1000) }
        server = null
        coordinator = null
        client = null
        memberToken = null
        secrets.remove(MEMBER_TOKEN)
        db.household().clear()
        db.household().clearDevices()
        db.household().clearServers()
        HouseholdClockOffset.reset()
        _role.value = Role.None
    }

    companion object {
        private const val TAG = "Household"
        const val ROLE_DRIVE = "DRIVE"
        private const val MEMBER_TOKEN = "household:member-token"
        val PIN_LIFETIME = Pairing.PIN_LIFETIME_SECONDS.seconds
    }
}

private fun offlineMessage(role: HouseholdService.Role.Member, error: ClickarrError): ClickarrError {
    if (error !is ClickarrError.Unreachable) return error
    val host = role.baseUrl.removePrefix("https://").removePrefix("http://")
    return ClickarrError.Unreachable("$host (household coordinator) is offline. You can still watch; changes need it online.")
}
