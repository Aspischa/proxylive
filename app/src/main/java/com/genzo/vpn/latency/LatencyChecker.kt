package com.genzo.vpn.latency

import android.content.Context
import com.genzo.vpn.core.CoreMode
import com.genzo.vpn.core.CoreServiceClient
import com.genzo.vpn.core.CoreStatus
import com.genzo.vpn.core.sanitizeCoreError
import com.genzo.vpn.data.GenzoRepository
import com.genzo.vpn.data.ProfileEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

data class LatencyProgress(
    val running: Boolean = false,
    val currentIndex: Int = 0,
    val total: Int = 0,
    val completed: Int = 0,
    val currentProfileId: String? = null,
    val message: String = "",
)

data class LatencyMeasure(
    val latencyMs: Int?,
    val status: String,
    val error: String? = null,
)

class LatencyChecker(
    context: Context,
    private val repository: GenzoRepository,
    private val core: CoreServiceClient,
    private val scope: CoroutineScope,
) {
    private val appContext = context.applicationContext
    private val _progress = MutableStateFlow(LatencyProgress())
    val progress = _progress.asStateFlow()
    private var job: Job? = null
    @Volatile private var activeCall: Call? = null
    private var currentProfileId: String? = null

    @Synchronized
    fun start(profiles: List<ProfileEntity>) {
        if (job?.isActive == true) return
        if (core.state.value.mode == CoreMode.VPN && core.state.value.status == CoreStatus.CONNECTED) {
            _progress.value = LatencyProgress(message = "Остановите VPN перед проверкой задержки")
            return
        }
        if (profiles.isEmpty()) {
            _progress.value = LatencyProgress(message = "Добавьте профили перед проверкой")
            return
        }
        job = scope.launch(Dispatchers.IO) {
            var completed = 0
            var failed = 0
            try {
                val settings = repository.settings()
                validateLatencyUrl(settings.latencyUrl)
                _progress.value = LatencyProgress(running = true, total = profiles.size, message = "Подготовка прокси…")
                com.genzo.vpn.diagnostics.Breadcrumbs.log("ping: start count=${profiles.size}")
                profiles.forEachIndexed { index, entity ->
                    currentProfileId = entity.id
                    _progress.value = _progress.value.copy(
                        running = true,
                        currentIndex = index,
                        currentProfileId = entity.id,
                        completed = completed,
                        message = "Тестирование ${entity.name}",
                    )
                    try {
                        repository.saveLatencyResult(entity.id, null, "TESTING")
                        com.genzo.vpn.diagnostics.Breadcrumbs.log("ping: profile ${index + 1} startProxy")
                        core.startProxy(entity.id)
                        val port = core.awaitReady(entity.id)
                        com.genzo.vpn.diagnostics.Breadcrumbs.log("ping: profile ${index + 1} ready")
                        val result = measure(settings.latencyUrl, settings.latencyTimeoutMs, port)
                        repository.saveLatencyResult(entity.id, result.latencyMs, result.status, result.error)
                        if (result.status != "SUCCESS") failed++
                        // Fully stop the native core before the next profile: restarting a core that is
                        // still shutting down is the suspected cause of the native abort during ping.
                        core.disconnect()
                        com.genzo.vpn.diagnostics.Breadcrumbs.log("ping: profile ${index + 1} waiting for stop")
                        val stopped = core.awaitServiceStopped()
                        com.genzo.vpn.diagnostics.Breadcrumbs.log("ping: profile ${index + 1} stopped=$stopped")
                        if (!stopped) error("Ядро не остановилось за отведённое время")
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Throwable) {
                        failed++
                        val message = sanitizeCoreError(error)
                        runCatching { repository.saveLatencyResult(entity.id, null, "FAILED", message) }
                    } finally {
                        activeCall = null
                    }
                    completed++
                    _progress.value = _progress.value.copy(
                        completed = completed,
                        message = "Завершено: ${entity.name}",
                    )
                }
                _progress.value = _progress.value.copy(
                    running = false,
                    message = "Проверка завершена: $completed из ${profiles.size}; ошибок: $failed",
                )
                if (core.state.value.mode == CoreMode.PROXY) core.disconnect()
            } catch (cancellation: CancellationException) {
                currentProfileId?.let { repository.saveLatencyResult(it, null, "CANCELLED") }
                _progress.value = _progress.value.copy(running = false, message = "Проверка отменена")
                if (core.state.value.mode == CoreMode.PROXY) core.disconnect()
            } catch (error: Throwable) {
                val message = sanitizeCoreError(error)
                currentProfileId?.let { id ->
                    runCatching { repository.saveLatencyResult(id, null, "FAILED", message) }
                }
                _progress.value = _progress.value.copy(running = false, message = message)
                if (core.state.value.mode == CoreMode.PROXY) core.disconnect()
            } finally {
                activeCall = null
                currentProfileId = null
            }
        }
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
        activeCall?.cancel()
        if (core.state.value.mode == CoreMode.PROXY) core.disconnect()
    }

    private suspend fun measure(url: String, timeoutMs: Int, port: Int): LatencyMeasure {
        val client = OkHttpClient.Builder()
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", port)))
            .socketFactory(ProtectedSocketFactory())
            .connectTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .writeTimeout(timeoutMs.toLong(), TimeUnit.MILLISECONDS)
            .callTimeout((timeoutMs * 2).toLong(), TimeUnit.MILLISECONDS)
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Cache-Control", "no-cache")
            .get()
            .build()
        val call = client.newCall(request)
        activeCall = call
        val started = System.nanoTime()
        return suspendCancellableCoroutine { continuation ->
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, error: IOException) {
                    activeCall = null
                    if (continuation.isActive) {
                        continuation.resume(LatencyMeasure(null, "FAILED", sanitizeCoreError(error)))
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    activeCall = null
                    val elapsed = ((System.nanoTime() - started) / 1_000_000).coerceAtLeast(1).toInt()
                    val success = response.code in 200..399
                    response.close()
                    if (continuation.isActive) {
                        continuation.resume(
                            LatencyMeasure(
                                latencyMs = if (success) elapsed else null,
                                status = if (success) "SUCCESS" else "FAILED",
                                error = if (success) null else "HTTP ${response.code}",
                            ),
                        )
                    }
                }
            })
            continuation.invokeOnCancellation { call.cancel() }
        }
    }

    private fun validateLatencyUrl(value: String) {
        val uri = runCatching { URI(value) }.getOrNull()
            ?: throw IllegalArgumentException("Укажите корректный HTTP(S) URL для проверки")
        require(uri.scheme in setOf("http", "https") && !uri.host.isNullOrBlank()) {
            "Укажите корректный HTTP(S) URL для проверки"
        }
        require(uri.userInfo == null) { "URL проверки не должен содержать учётные данные" }
    }
}
