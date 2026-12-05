package app.layby.tv

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.layby.Prefs
import app.layby.R
import java.util.concurrent.TimeUnit

/**
 * Every 6 hours, even with the app closed: checks each source, and sends a phone notification
 * 7 days and 1 day before one expires, and when one has failed 3 checks in a row.
 */
class TvHealthWorker(ctx: Context, params: WorkerParameters) : Worker(ctx, params) {

    override fun doWork(): Result {
        val c = applicationContext
        TvSources.all(c).forEachIndexed { i, s ->
            val letter = 'A' + i
            val old = TvSources.status(c)[s.id]
            val st = try {
                TvSources.checkXtream(s) ?: run {
                    TvNet.open(s.url, 30_000) { it.read() }   // reachable?
                    SourceStatus(true, "Working", System.currentTimeMillis())
                }
            } catch (e: Exception) {
                SourceStatus(false, "Not reachable", System.currentTimeMillis())
            }
            val failures = if (st.ok) 0 else (old?.failures ?: 0) + 1
            TvSources.setStatus(c, s.id, st.copy(failures = failures, channels = old?.channels ?: 0, hasEpg = old?.hasEpg ?: false))

            if (failures == 3) notify(c, "fail-${s.id}", "Source $letter (${s.name}) isn't working",
                "It failed 3 checks in a row. mg3Yaz is using your other sources meanwhile.")
            if (st.expiresAt > 0) {
                val days = ((st.expiresAt - System.currentTimeMillis()) / 86_400_000L).toInt()
                for (threshold in listOf(7, 1)) {
                    val flag = "exp-${s.id}-$threshold-${st.expiresAt}"
                    if (days in 0..threshold && !Prefs.sp(c).getBoolean(flag, false)) {
                        Prefs.sp(c).edit().putBoolean(flag, true).apply()
                        notify(c, flag, "Source $letter (${s.name}) expires in ${if (days == 0) "less than a day" else "$days days"}",
                            "Renew it to keep your backups. When it expires, the next source takes over.")
                        break
                    }
                }
            }
        }
        return Result.success()
    }

    companion object {
        private const val CHANNEL = "tv_sources"

        fun schedule(c: Context) {
            val req = PeriodicWorkRequestBuilder<TvHealthWorker>(6, TimeUnit.HOURS).build()
            WorkManager.getInstance(c).enqueueUniquePeriodicWork("tv-health", ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun notify(c: Context, tag: String, title: String, body: String) {
            val nm = c.getSystemService(NotificationManager::class.java)
            if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "TV sources", NotificationManager.IMPORTANCE_DEFAULT))
            val open = PendingIntent.getActivity(c, 0, Intent(c, PhoneTvActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
            val n = NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_tv)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            try { NotificationManagerCompat.from(c).notify(tag.hashCode(), n) } catch (e: SecurityException) { /* notifications not allowed */ }
        }
    }
}
