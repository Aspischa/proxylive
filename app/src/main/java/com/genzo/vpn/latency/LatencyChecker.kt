package com.genzo.vpn.latency

import android.content.Context
import com.genzo.vpn.core.CoreMode
import com.genzo.vpn.core.CoreServiceClient
import com.genzo.vpn.core.CoreStatus
import com.genzo.vpn.core.sanitizeCoreError
import com.genzo.vpn.data.GenzoRepository
import com.genzo.vpn.data.ProfileEntity
import com.genzo.vpn.diagnostics.Breadcrumbs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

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

/**
 * Measures server reachability as the TCP connect time to the server address.
 * No sing-box core is started, so checking thousands of profiles never restarts the native core.
 * This is a TCP latency, not a full proxy-protocol round trip.
 */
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
    private val progressLock = Mutex()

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
                val timeoutMs = repository.settings().latencyTimeoutMs.coerceIn(500, 30_000)
                Breadcrumbs.log("ping: tcp start count=${profiles.size}")
                _progress.value = LatencyProgress(running = true, total = profiles.size, message = "Проверка серверов…")
                val gate = Semaphore(MAX_PARALLEL)
                coroutineScope {
                    profiles.forEachIndexed { index, entity ->
                        launch {
                            gate.withPermit {
                                currentCoroutineContext().ensureActive()
                                try {
                                    repository.saveLatencyResult(entity.id, null, "TESTING")
                                    val result = tcpMeasure(entity.host, entity.port, timeoutMs)
                                    repository.saveLatencyResult(entity.id, result.latencyMs, result.status, result.error)
                                    progressLock.withLock {
                                        if (result.status != "SUCCESS") failed++
                                        completed++
                                        _progress.value = _progress.value.copy(
                                            running = true,
                                            currentIndex = index,
                                            currentProfileId = entity.id,
                                            completed = completed,
                                            message = "Завершено: $completed из ${profiles.size}",
                                        )
                                    }
                                } catch (cancellation: CancellationException) {
                                    withContext(NonCancellable) {
                                        runCatching { repository.saveLatencyResult(entity.id, null, "CANCELLED") }
                                    }
                                    throw cancellation
                                } catch (error: Throwable) {
                                    val message = sanitizeCoreError(error)
                                    runCatching { repository.saveLatencyResult(entity.id, null, "FAILED", message) }
                                    progressLock.withLock {
                                        failed++
                                        completed++
                                    }
                                }
                            }
                        }
                    }
                }
                _progress.value = _progress.value.copy(
                    running = false,
                    message = "Проверка завершена: $completed из ${profiles.size}; ошибок: $failed",
                )
                Breadcrumbs.log("ping: tcp done")
            } catch (cancellation: CancellationException) {
                _progress.value = _progress.value.copy(running = false, message = "Проверка отменена")
                throw cancellation
            } catch (error: Throwable) {
                _progress.value = _progress.value.copy(running = false, message = sanitizeCoreError(error))
            }
        }
    }

    @Synchronized
    fun cancel() {
        job?.cancel()
    }

    /** Connects to host:port and returns the connect time. Bounded by [timeoutMs] for the connect itself. */
    private fun tcpMeasure(host: String, port: Int, timeoutMs: Int): LatencyMeasure {
        if (host.isBlank() || port !in 1..65535) {
            return LatencyMeasure(null, "FAILED", "Некорректный адрес сервера")
        }
        return try {
            Socket().use { socket ->
                val started = System.nanoTime()
                socket.connect(InetSocketAddress(host, port), timeoutMs)
                val elapsed = ((System.nanoTime() - started) / 1_000_000).coerceAtLeast(1).toInt()
                LatencyMeasure(latencyMs = elapsed, status = "SUCCESS")
            }
        } catch (error: Exception) {
            LatencyMeasure(latencyMs = null, status = "FAILED", error = sanitizeCoreError(error))
        }
    }

    private companion object {
        const val MAX_PARALLEL = 16
    }
}
