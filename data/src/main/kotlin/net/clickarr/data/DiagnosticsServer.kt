package net.clickarr.data

import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton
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
import net.clickarr.core.common.DiagnosticsHtml
import net.clickarr.core.common.DiagnosticsReport
import net.clickarr.core.common.Log

/**
 * Short-lived, opt-in LAN HTTP viewer for Settings > Diagnostics.
 * Starts only when the user asks to view diagnostics in a browser, guards routes behind a random
 * per-session token, redacts all payloads, and stops automatically on exit or after [SESSION_TIMEOUT_MS].
 */
@Singleton
class DiagnosticsServer @Inject constructor() {
    sealed interface State {
        data object Stopped : State
        data class Running(val url: String, val token: String) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Stopped)
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val random = SecureRandom()
    private val lock = Any()

    private var server: EmbeddedServer<*, *>? = null
    private var timeoutJob: Job? = null

    suspend fun start(deviceName: String, report: suspend () -> DiagnosticsReport) {
        stop()
        val host = localIpv4()
        if (host == null) {
            _state.value = State.Failed("No local network address found. Connect this TV to Wi-Fi or Ethernet.")
            return
        }
        val token = newToken()
        val started = runCatching {
            val engine = embeddedServer(CIO, port = 0, host = "0.0.0.0") {
                routing {
                    get("/{token}") {
                        if (!call.validToken(token)) return@get
                        call.applySecurityHeaders(withCsp = true)
                        call.respondText(DiagnosticsHtml.render(token, deviceName), HTML_UTF8)
                    }
                    get("/{token}/data.json") {
                        if (!call.validToken(token)) return@get
                        call.applySecurityHeaders(withCsp = false)
                        call.respondText(report().toJson(), JSON_UTF8)
                    }
                    get("/{token}/clickarr-diagnostics.txt") {
                        if (!call.validToken(token)) return@get
                        call.applySecurityHeaders(withCsp = false)
                        call.response.headers.append(
                            HttpHeaders.ContentDisposition,
                            "attachment; filename=\"clickarr-diagnostics.txt\"",
                        )
                        call.respondText(report().toPlainText(), TEXT_UTF8)
                    }
                }
            }
            withContext(Dispatchers.IO) { engine.startSuspend(wait = false) }
            val port = enginePort(engine) ?: run {
                engine.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS)
                error("Could not determine diagnostics server port")
            }
            engine to port
        }
        started.fold(
            onSuccess = { (engine, port) ->
                val url = "http://$host:$port/$token"
                synchronized(lock) {
                    server = engine
                    timeoutJob?.cancel()
                    timeoutJob = scope.launch {
                        delay(SESSION_TIMEOUT_MS)
                        Log.i(TAG) { "diagnostics web viewer timed out and stopped" }
                        stop()
                    }
                }
                Log.i(TAG) { "diagnostics web viewer listening on port $port" }
                _state.value = State.Running(url = url, token = token)
            },
            onFailure = { err ->
                Log.w(TAG, err) { "could not start diagnostics web viewer" }
                _state.value = State.Failed(err.message ?: "Could not start the local diagnostics viewer.")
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
            scope.launch {
                runCatching { toStop.stop(STOP_GRACE_MS, STOP_TIMEOUT_MS) }
            }
            Log.i(TAG) { "diagnostics web viewer stopped" }
        }
        _state.value = State.Stopped
    }

    private suspend fun enginePort(engine: EmbeddedServer<*, *>): Int? = withTimeoutOrNull(CONNECTOR_TIMEOUT_MS) {
        withContext(Dispatchers.IO) { engine.engine.resolvedConnectors().firstOrNull()?.port }
    }

    private suspend fun ApplicationCall.validToken(expected: String): Boolean {
        val provided = parameters["token"].orEmpty()
        val ok = MessageDigest.isEqual(provided.toByteArray(Charsets.UTF_8), expected.toByteArray(Charsets.UTF_8))
        if (!ok) respondText("Not found", TEXT_UTF8, HttpStatusCode.NotFound)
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
        private const val TAG = "Diagnostics"
        private const val TOKEN_LENGTH = 8
        private const val TOKEN_ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"
        private const val CONNECTOR_TIMEOUT_MS = 5_000L
        private const val SESSION_TIMEOUT_MS = 15L * 60_000L
        private const val STOP_GRACE_MS = 200L
        private const val STOP_TIMEOUT_MS = 500L
        private val HTML_UTF8 = ContentType.parse("text/html; charset=utf-8")
        private val JSON_UTF8 = ContentType.parse("application/json; charset=utf-8")
        private val TEXT_UTF8 = ContentType.parse("text/plain; charset=utf-8")
    }
}
