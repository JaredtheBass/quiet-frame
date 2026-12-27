package com.quietframe.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/** Shared background threads and main-thread handler. */
object Bg {
    val io: ExecutorService = Executors.newFixedThreadPool(3)
    val main = Handler(Looper.getMainLooper())
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpF(v: Float): Float = v * resources.displayMetrics.density
