package com.nightline.ng

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nightline.ng.data.store.NightLineStore
import com.nightline.ng.engines.api.LogBus
import java.util.concurrent.TimeUnit

/**
 * Periodic subscription refresh (WorkManager).
 *
 * Semantics, exactly as the UI states them: the user's chosen period is the
 * WorkManager period and every run refreshes every subscription (ETag makes
 * unchanged ones cheap). A shorter panel interval is therefore not honoured
 * precisely; the manual "refresh due" button still follows panel intervals.
 * WorkManager is inexact: Doze and battery managers may delay a run, and no
 * exact time is promised.
 *
 * Errors stay where they already live: refreshSubscription stores lastError
 * per subscription and never wipes nodes on a bad answer. A run with any
 * failure retries with backoff, capped, so a permanently broken URL cannot
 * loop forever; the next period tries again.
 */
class SubscriptionUpdateWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        LogBus.init(applicationContext)
        val store = NightLineStore.get(applicationContext)
        if (store.settings.value.subscriptionUpdateIntervalHours <= 0) return Result.success()
        val ids = store.subscriptions.value.map { it.id }
        if (ids.isEmpty()) return Result.success()
        var failures = 0
        for (id in ids) {
            // One broken subscription is one failure, never the whole run:
            // the rest still refresh and the log says which count failed.
            val refreshed = runCatching { store.refreshSubscription(id) }
                .onFailure { err ->
                    if (err is kotlinx.coroutines.CancellationException) throw err
                    LogBus.log(
                        "Subscriptions",
                        "Background refresh of one subscription failed " +
                            "(${err.javaClass.simpleName}: ${err.message}).",
                        "ERROR"
                    )
                }.isSuccess
            if (!refreshed || store.subscriptions.value.find { it.id == id }?.lastError != null) failures++
        }
        LogBus.log(
            "Subscriptions",
            "Background refresh: ${ids.size - failures}/${ids.size} ok.",
            if (failures == 0) "INFO" else "ERROR"
        )
        return if (failures > 0 && runAttemptCount < MAX_ATTEMPTS) Result.retry()
        else Result.success()
    }

    private companion object { const val MAX_ATTEMPTS = 2 }
}

object SubscriptionScheduler {
    private const val WORK_NAME = "nightline-subscription-update"

    /** Apply the stored setting now: enqueue/update, or cancel when off. */
    fun apply(context: Context) {
        val settings = NightLineStore.get(context).settings.value
        val hours = settings.subscriptionUpdateIntervalHours
        val manager = WorkManager.getInstance(context.applicationContext)
        if (hours <= 0) {
            manager.cancelUniqueWork(WORK_NAME)
            return
        }
        val request = PeriodicWorkRequestBuilder<SubscriptionUpdateWorker>(
            hours.coerceAtLeast(1).toLong(), TimeUnit.HOURS
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(
                        if (settings.subscriptionUpdateUnmeteredOnly) NetworkType.UNMETERED
                        else NetworkType.CONNECTED
                    )
                    .build()
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        // UPDATE keeps a running execution and replaces the spec; KEEP would
        // silently ignore a changed period or network constraint.
        manager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }
}
