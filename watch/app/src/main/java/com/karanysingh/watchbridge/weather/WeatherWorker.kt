package com.karanysingh.watchbridge.weather

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.wear.tiles.TileService
import com.karanysingh.watchbridge.AppSettings
import java.util.concurrent.TimeUnit

/** Refreshes the weather in the background when the watch has a network. */
class WeatherWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = when (WeatherRepository.refresh(applicationContext)) {
        WeatherRepository.Outcome.NETWORK_ERROR -> if (runAttemptCount < 3) Result.retry() else Result.success()
        else -> Result.success() // no location: retrying won't help until the user changes something
    }

    companion object {
        private val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** Every hour (each run takes a Wi-Fi location fix). Safe to call repeatedly. Does nothing if weather is off. */
        fun schedule(context: Context) {
            if (!AppSettings.get(context).current.weather) return
            val request = PeriodicWorkRequestBuilder<WeatherWorker>(60, TimeUnit.MINUTES)
                .setConstraints(network)
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork("weather", ExistingPeriodicWorkPolicy.UPDATE, request)
        }

        fun refreshNow(context: Context) {
            if (!AppSettings.get(context).current.weather) return
            WeatherStore.get(context).setRefreshing(true)
            val request = OneTimeWorkRequestBuilder<WeatherWorker>().setConstraints(network).build()
            WorkManager.getInstance(context)
                .enqueueUniqueWork("weather-now", ExistingWorkPolicy.KEEP, request)
        }

        /** Weather turned off: stop refreshing and redraw the tile. */
        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork("weather")
            WorkManager.getInstance(context).cancelUniqueWork("weather-now")
            WeatherStore.get(context).setRefreshing(false)
            runCatching { TileService.getUpdater(context).requestUpdate(WeatherTileService::class.java) }
        }
    }
}
