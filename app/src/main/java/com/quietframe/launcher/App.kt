package com.quietframe.launcher

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.SystemClock
import android.util.Log

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Scheduler.scheduleNext(this)
        ArtPower.restoreIfPending(this)
        ArtLibrary.syncAsync(this, force = true)
        registerScreenOn()
    }

    /** Wake splash: SCREEN_ON can only be received by a running app, which a launcher always is. */
    private fun registerScreenOn() {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != Intent.ACTION_SCREEN_ON) return
                if (ArtActivity.current?.get() == null) ArtPower.restoreIfPending(context)
                val prefs = Prefs(context)
                val wokeForArt = SystemClock.elapsedRealtime() - ScheduleReceiver.lastWakeAt < 60_000L
                if (prefs.splashWake && !wokeForArt) {
                    try {
                        context.startActivity(
                            Intent(context, SplashActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } catch (e: Exception) {
                        Log.w("QF/App", "Wake splash blocked: ${e.message}")
                    }
                }
            }
        }
        val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, filter)
        }
    }
}
