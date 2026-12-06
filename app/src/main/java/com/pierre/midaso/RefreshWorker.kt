package com.pierre.midaso

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/** Fetches prices for every placed widget, once per distinct range, and redraws them. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val ids = GlanceAppWidgetManager(applicationContext).getGlanceIds(MidasoWidget::class.java)
        val withEth = Settings.showEth(applicationContext)
        val fetched = mutableMapOf<Range, Snapshot?>()
        for (id in ids) {
            val range = rangeOf(getAppWidgetState(applicationContext, PreferencesGlanceStateDefinition, id))
            if (range !in fetched) fetched[range] = runCatching { Binance.fetch(range, withEth) }.getOrNull()
            val snapshot = fetched[range]
            updateAppWidgetState(applicationContext, id) { prefs ->
                if (snapshot != null) prefs[SnapshotKey] = snapshot.toJson()
                prefs[FailedKey] = snapshot == null
                prefs[RefreshingKey] = false
            }
            MidasoWidget().update(applicationContext, id)
        }
        return Result.success()
    }

    companion object {
        private const val PERIODIC = "refresh-periodic"

        fun refreshNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<RefreshWorker>()
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("refresh-now", ExistingWorkPolicy.REPLACE, request)
        }

        fun schedule(context: Context) {
            // No network constraint: offline runs must fail so the widget shows its stale state.
            val request = PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(PERIODIC)
        }
    }
}
