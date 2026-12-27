package com.quietframe.launcher

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URL
import java.util.Collections

/**
 * Minimal client for Sony's BRAVIA IP control REST API (JSON-RPC over HTTP).
 * Requires on the TV: Settings > Network & Internet > Home network > IP control >
 * Authentication = "Normal and Pre-Shared Key", plus a key that matches [Prefs.psk].
 * All calls block: never call on the main thread.
 */
class BraviaClient(context: Context) {
    class BraviaException(msg: String) : Exception(msg)

    private val prefs = Prefs(context)

    fun call(
        service: String,
        method: String,
        params: JSONArray = JSONArray(),
        version: String = "1.0",
        host: String? = null,
        timeoutMs: Int = 4000,
    ): JSONArray {
        val h = host ?: resolveHost() ?: throw BraviaException(
            "TV not reachable. Turn on IP control on the TV, or enter its IP address."
        )
        val conn = URL("http://$h/sony/$service").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = minOf(timeoutMs, 2500)
            conn.readTimeout = timeoutMs
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            val psk = prefs.psk
            if (psk.isNotEmpty()) conn.setRequestProperty("X-Auth-PSK", psk)
            val body = JSONObject()
                .put("method", method)
                .put("id", 1)
                .put("params", params)
                .put("version", version)
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code == 403) throw BraviaException("TV refused the request: check the pre-shared key.")
            if (text.isEmpty()) throw BraviaException("HTTP $code from TV")
            val json = JSONObject(text)
            if (json.has("error")) {
                val err = json.optJSONArray("error")
                throw BraviaException("Sony API error ${err?.optInt(0)}: ${err?.optString(1)}")
            }
            return json.optJSONArray("result") ?: JSONArray()
        } finally {
            conn.disconnect()
        }
    }

    /** Finds a host that answers the API. Tries the saved IP, loopback, then the TV's own addresses. */
    fun resolveHost(): String? {
        cachedHost?.let { return it }
        for (h in candidateHosts()) {
            try {
                call("system", "getPowerStatus", host = h, timeoutMs = 1500)
                cachedHost = h
                return h
            } catch (e: Exception) {
                Log.d(TAG, "Host $h not usable: ${e.message}")
            }
        }
        return null
    }

    private fun candidateHosts(): List<String> {
        val out = mutableListOf<String>()
        prefs.tvHost.trim().takeIf { it.isNotEmpty() }?.let { out.add(it) }
        // The TV's own LAN address first (same path a phone/PC uses), loopback last.
        try {
            for (ni in Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in Collections.list(ni.inetAddresses)) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        addr.hostAddress?.let { out.add(it) }
                    }
                }
            }
        } catch (e: Exception) {
            Log.d(TAG, "Interface scan failed: ${e.message}")
        }
        out.add("127.0.0.1")
        return out.distinct()
    }

    // ---- Picture ----

    /** Raw "brightness" entry: target, currentValue, isAvailable, candidate[min/max/step]. */
    fun getBrightnessSetting(): JSONObject {
        val r = call("video", "getPictureQualitySettings", JSONArray().put(JSONObject().put("target", "brightness")))
        val list = r.getJSONArray(0)
        for (i in 0 until list.length()) {
            val o = list.getJSONObject(i)
            if (o.optString("target") == "brightness") return o
        }
        throw BraviaException("TV doesn't offer a brightness setting here")
    }

    fun getBrightnessOrThrow(): Int = getBrightnessSetting().getString("currentValue").toInt()

    fun getBrightness(): Int? = try { getBrightnessOrThrow() } catch (e: Exception) { Log.w(TAG, "getBrightness: ${e.message}"); null }

    fun setBrightness(value: Int) {
        val setting = JSONObject().put("target", "brightness").put("value", value.toString())
        call("video", "setPictureQualitySettings", JSONArray().put(JSONObject().put("settings", JSONArray().put(setting))))
    }

    // ---- Power ----

    fun getPowerSaving(): String? = try {
        call("system", "getPowerSavingMode").getJSONObject(0).getString("mode")
    } catch (e: Exception) { Log.w(TAG, "getPowerSaving: ${e.message}"); null }

    /** mode: "off", "low", "high" or "pictureOff". */
    fun setPowerSaving(mode: String) {
        call("system", "setPowerSavingMode", JSONArray().put(JSONObject().put("mode", mode)))
    }

    /** true = on, false = standby. */
    fun setPower(on: Boolean) {
        call("system", "setPowerStatus", JSONArray().put(JSONObject().put("status", on)))
    }

    // ---- Inputs ----

    fun switchToHdmi(port: Int) {
        call("avContent", "setPlayContent", JSONArray().put(JSONObject().put("uri", "extInput:hdmi?port=$port")))
    }

    companion object {
        private const val TAG = "QF/Bravia"
        @Volatile private var cachedHost: String? = null
        fun clearCache() { cachedHost = null }
        val currentHost: String? get() = cachedHost
    }
}
