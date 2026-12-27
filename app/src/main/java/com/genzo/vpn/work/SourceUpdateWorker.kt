package com.genzo.vpn.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.genzo.vpn.data.GenzoRepository
import com.genzo.vpn.data.SourceTypes
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class SourceUpdateWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val repository = GenzoRepository.get(applicationContext)
        val now = System.currentTimeMillis()
        val due = repository.sources.first().filter { source ->
            source.enabled && source.type != SourceTypes.MANUAL &&
                (source.lastAttemptAt == null || now - source.lastAttemptAt >= source.scheduleMinutes * 60_000L)
        }
        due.forEach { repository.updateSource(it.id) }
        // Individual failures are recorded in Room; a failed source never deletes its snapshot.
        return Result.success()
    }

    companion object {
        const val PERIODIC_NAME = "genzo_sources_periodic"
        const val STARTUP_NAME = "genzo_sources_startup"

        fun schedule(context: Context) {
            val workManager = androidx.work.WorkManager.getInstance(context)
            val periodic = androidx.work.PeriodicWorkRequestBuilder<SourceUpdateWorker>(15, TimeUnit.MINUTES).build()
            workManager.enqueueUniquePeriodicWork(
                PERIODIC_NAME,
                androidx.work.ExistingPeriodicWorkPolicy.UPDATE,
                periodic,
            )
            val startup = androidx.work.OneTimeWorkRequestBuilder<SourceUpdateWorker>().build()
            workManager.enqueueUniqueWork(
                STARTUP_NAME,
                androidx.work.ExistingWorkPolicy.KEEP,
                startup,
            )
        }

        fun updateNow(context: Context) {
            val request = androidx.work.OneTimeWorkRequestBuilder<SourceUpdateWorker>().build()
            androidx.work.WorkManager.getInstance(context).enqueueUniqueWork(
                "genzo_sources_manual",
                androidx.work.ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}
