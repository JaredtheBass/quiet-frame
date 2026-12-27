package com.quietframe.launcher

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import java.util.Calendar

/** Alarms at the start and end of art hours. */
object Scheduler {
    private const val TAG = "QF/Scheduler"

    fun scheduleNext(context: Context) {
        val app = context.applicationContext
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val p = Prefs(app)
        val start = pending(app, ScheduleReceiver.ACTION_START, 1)
        val end = pending(app, ScheduleReceiver.ACTION_END, 2)
        am.cancel(start)
        am.cancel(end)
        if (p.artStartMin == p.artEndMin) return // art allowed all day: nothing to switch
        set(am, nextOccurrence(p.artStartMin), start)
        set(am, nextOccurrence(p.artEndMin), end)
    }

    private fun pending(context: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getBroadcast(
            context, code,
            Intent(context, ScheduleReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun set(am: AlarmManager, atMillis: Long, pi: PendingIntent) {
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
            }
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
        }
    }

    private fun nextOccurrence(minuteOfDay: Int): Long {
        val c = Calendar.getInstance()
        val now = c.timeInMillis
        c.set(Calendar.HOUR_OF_DAY, minuteOfDay / 60)
        c.set(Calendar.MINUTE, minuteOfDay % 60)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        if (c.timeInMillis <= now + 1000) c.add(Calendar.DAY_OF_YEAR, 1)
        Log.d(TAG, "Next alarm for minute $minuteOfDay at ${c.time}")
        return c.timeInMillis
    }
}

class ScheduleReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_START = "com.quietframe.launcher.ART_START"
        const val ACTION_END = "com.quietframe.launcher.ART_END"
        /** Set when we wake the TV ourselves, so the wake splash doesn't cover art mode. */
        @Volatile var lastWakeAt = 0L
    }

    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val prefs = Prefs(app)
        when (intent.action) {
            ACTION_START -> handleStart(app, prefs)
            ACTION_END -> handleEnd(app, prefs)
        }
        Scheduler.scheduleNext(app)
    }

    private fun handleStart(app: Context, prefs: Prefs) {
        val pm = app.getSystemService(PowerManager::class.java) ?: return
        if (pm.isInteractive) {
            // TV is in use. Only take over if it's sitting on the home screen.
            if (HomeActivity.isShowing && prefs.idleMinutes > 0) launchArt(app)
            return
        }
        if (!prefs.wakeAtStart) return
        lastWakeAt = SystemClock.elapsedRealtime()
        val result = goAsync()
        Thread {
            try {
                try { BraviaClient(app).setPower(true) } catch (e: Exception) { /* fall back to wake lock */ }
                @Suppress("DEPRECATION")
                val wl = pm.newWakeLock(
                    PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                    "quietframe:wake",
                )
                wl.acquire(15_000)
                launchArt(app)
            } catch (e: Exception) {
                Log.w("QF/Schedule", "Wake failed: ${e.message}")
            } finally {
                result.finish()
            }
        }.start()
    }

    private fun handleEnd(app: Context, prefs: Prefs) {
        val art = ArtActivity.current?.get()
        if (art != null && !art.isFinishing) {
            art.endOfSchedule()
            return
        }
        val pm = app.getSystemService(PowerManager::class.java) ?: return
        if (prefs.outsideAction == "standby" && HomeActivity.isShowing && pm.isInteractive) {
            val result = goAsync()
            Thread {
                try { BraviaClient(app).setPower(false) } catch (e: Exception) { /* ignore */ }
                result.finish()
            }.start()
        }
    }

    private fun launchArt(app: Context) {
        try {
            app.startActivity(
                Intent(app, ArtActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(ArtActivity.EXTRA_SCHEDULED, true)
            )
        } catch (e: Exception) {
            Log.w("QF/Schedule", "Couldn't start art mode: ${e.message}")
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Scheduler.scheduleNext(context)
    }
}
