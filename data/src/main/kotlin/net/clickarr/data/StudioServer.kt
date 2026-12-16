package net.clickarr.data

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import net.clickarr.core.common.Clock
import net.clickarr.core.common.Log
import net.clickarr.core.common.StudioHtml
import net.clickarr.core.scheduling.ScheduleStrategy

/**
 * Opt-in LAN web manager for Clickarr channels, network badges, dayparts, fillers, and channel groups.
 * Guards every route behind a per-session random token with constant-time verification and stays active
 * until stopped or [IDLE_TIMEOUT_MS] elapses without an authenticated request.
 */
@Singleton
class StudioServer @Inject constructor(
    channels: ChannelRepository,
    groups: ChannelGroupRepository,
    registry: ProviderRegistry,
    strategy: ScheduleStrategy,
    clock: Clock,
    private val prefs: DevicePrefs,
) {
    sealed interface State {
        data object Stopped : State
        data class Running(val url: String, val token: String) : State
        data class Failed(val message: String) : State
    }

    private val api = StudioApi(channels, groups, registry, strategy, clock, prefs)
    private val _state = MutableStateFlow<State>(State.Stopped)
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val random = SecureRandom()
    private val lock = Any()

    private var server: EmbeddedServer<*, *>? = null
    private var timeoutJob: Job? = null

    suspend fun start() {
        stop()
        val host = localIpv4()
        if (host == null) {
            _state.value = State.Failed("No local network address found. Connect this TV to Wi-Fi or Ethernet.")
            return
        }
        val token = newToken()
        val started = runCatching {
            val engine = embeddedServer(CIO, port = 0, host = "0.0.0.0") {
                routing { registerRoutes(token) }
            }
            withContext(Dispatchers.IO) { engine.startSuspend(wait = false) }
            val port = enginePort(engine) ?: run {
                engine.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS)
                error("Could not determine Channel Studio server port")
            }
            engine to port
        }
        started.fold(
            onSuccess = { (engine, port) ->
                val url = "http://$host:$port/$token"
                synchronized(lock) { server = engine }
                resetIdleTimer()
                Log.i(TAG) { "channel studio listening on port $port" }
                _state.value = State.Running(url = url, token = token)
            },
            onFailure = { err ->
                Log.w(TAG, err) { "could not start channel studio" }
                _state.value = State.Failed(err.message ?: "Could not start Channel Studio.")
            },
        )
    }

    fun stop() {
        val toStop: EmbeddedServer<*, *>?
        synchronized(lock) {
            timeoutJob?.cancel()
            timeoutJob = null
            toStop = server
            server = null
        }
        if (toStop != null) {
            scope.launch { runCatching { toStop.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS) } }
            Log.i(TAG) { "channel studio stopped" }
        }
        _state.value = State.Stopped
    }

    internal fun resetIdleTimer() {
        synchronized(lock) {
            if (server == null) return
            timeoutJob?.cancel()
            timeoutJob = scope.launch {
                delay(IDLE_TIMEOUT_MS)
                Log.i(TAG) { "channel studio timed out after 30 minutes of inactivity" }
                stop()
            }
        }
    }

    private fun Route.registerRoutes(token: String) {
        get("/{token}") {
            if (!call.validToken(token)) return@get
            call.applySecurityHeaders(withCsp = true)
            val name = prefs.deviceNameNow().ifBlank { "Clickarr TV" }
            call.respondText(StudioHtml.render(token, name), HTML_UTF8)
        }
        get("/{token}/api/state") {
            call.handleApi(token) { api.state() }
        }
        post("/{token}/api/channels") {
            call.handleJsonPost(token) { body -> api.createChannel(body) }
        }
        post("/{token}/api/channels/reorder") {
            call.handleJsonPost(token) { body -> api.reorderChannels(body) }
        }
        post("/{token}/api/channels/{id}/update") {
            val id = call.parameters["id"].orEmpty()
            call.handleJsonPost(token) { body -> api.updateChannel(id, body) }
        }
        post("/{token}/api/channels/{id}/favorite") {
            val id = call.parameters["id"].orEmpty()
            call.handleJsonPost(token) { body -> api.setFavorite(id, body) }
        }
        post("/{token}/api/channels/{id}/delete") {
            val id = call.parameters["id"].orEmpty()
            call.handleApi(token) { api.deleteChannel(id) }
        }
        post("/{token}/api/groups") {
            call.handleJsonPost(token) { body -> api.handleGroup(body) }
        }
    }

    private suspend fun ApplicationCall.handleApi(
        expectedToken: String,
        block: suspend () -> StudioResponse,
    ) {
        if (!validToken(expectedToken)) return
        applySecurityHeaders(withCsp = false)
        val response = try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: HouseholdWriteException) {
            StudioModels.errorResponse(HttpStatusCode.Conflict, e.error.message)
        } catch (e: IllegalArgumentException) {
            StudioModels.errorResponse(HttpStatusCode.BadRequest, e.message ?: "Invalid request")
        } catch (e: Throwable) {
            Log.w(TAG, e) { "channel studio request failed" }
            StudioModels.errorResponse(HttpStatusCode.BadRequest, e.message ?: "Request failed")
        }
        respondText(response.body, JSON_UTF8, response.status)
    }

    private suspend fun ApplicationCall.handleJsonPost(
        expectedToken: String,
        block: suspend (JsonObject) -> StudioResponse,
    ) {
        handleApi(expectedToken) {
            val body = parseBody()
                ?: return@handleApi StudioModels.errorResponse(HttpStatusCode.BadRequest, "Invalid JSON request body")
            block(body)
        }
    }

    private suspend fun ApplicationCall.parseBody(): JsonObject? {
        val raw = runCatching { receiveText() }.getOrNull()?.takeIf { it.length <= MAX_BODY_CHARS } ?: return null
        return if (raw.isBlank()) {
            JsonObject(emptyMap())
        } else {
            runCatching { json.parseToJsonElement(raw) as? JsonObject }.getOrNull()
        }
    }

    private suspend fun enginePort(engine: EmbeddedServer<*, *>): Int? = withTimeoutOrNull(CONNECTOR_TIMEOUT_MS) {
        withContext(Dispatchers.IO) { engine.engine.resolvedConnectors().firstOrNull()?.port }
    }

    private suspend fun ApplicationCall.validToken(expected: String): Boolean {
        val provided = parameters["token"].orEmpty()
        val ok = MessageDigest.isEqual(provided.toByteArray(Charsets.UTF_8), expected.toByteArray(Charsets.UTF_8))
        if (ok) {
            resetIdleTimer()
        } else {
            respondText("Not found", TEXT_UTF8, HttpStatusCode.NotFound)
        }
        return ok
    }

    private fun ApplicationCall.applySecurityHeaders(withCsp: Boolean) {
        response.headers.append(HttpHeaders.CacheControl, "no-store")
        response.headers.append("X-Content-Type-Options", "nosniff")
        if (withCsp) {
            response.headers.append(
                "Content-Security-Policy",
                "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'",
            )
        }
    }

    private fun newToken(): String = buildString(TOKEN_LENGTH) {
        repeat(TOKEN_LENGTH) { append(TOKEN_ALPHABET[random.nextInt(TOKEN_ALPHABET.length)]) }
    }

    private fun localIpv4(): String? {
        val ifaces = runCatching {
            NetworkInterface.getNetworkInterfaces()?.let { Collections.list(it) }
        }.getOrNull().orEmpty()
        val addresses = ifaces
            .filter { iface -> runCatching { iface.isUp && !iface.isLoopback && !iface.isVirtual }.getOrDefault(false) }
            .flatMap { iface -> runCatching { Collections.list(iface.inetAddresses) }.getOrDefault(emptyList()) }
            .filterIsInstance<Inet4Address>()
            .filter { !it.isLoopbackAddress && !it.isLinkLocalAddress }
        val chosen = addresses.firstOrNull { it.isSiteLocalAddress } ?: addresses.firstOrNull()
        return chosen?.hostAddress
    }

    companion object {
        private const val TAG = "Studio"
        private const val TOKEN_LENGTH = 8
        private const val TOKEN_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"
        private const val CONNECTOR_TIMEOUT_MS = 5_000L
        private const val IDLE_TIMEOUT_MS = 30L * 60_000L
        private const val STOP_GRACE_MS = 200L
        private const val STOP_TIMEOUT_MS = 500L
        private const val MAX_BODY_CHARS = 65_536
        private val json = Json { ignoreUnknownKeys = true }
        private val HTML_UTF8 = ContentType.parse("text/html; charset=utf-8")
        private val JSON_UTF8 = ContentType.parse("application/json; charset=utf-8")
        private val TEXT_UTF8 = ContentType.parse("text/plain; charset=utf-8")
    }
}
