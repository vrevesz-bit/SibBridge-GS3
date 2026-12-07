package com.example.sibbridge

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class SyncService : Service() {

    companion object {
        var lastStatus: String = "Várakozás..."
        var lastValue: String = "Nincs adat"
        private var lastTimestamp: Long = 0L
        private const val CHANNEL_ID = "SibBridgeChannel"
        private const val LOGIN_URL = "https://cgm.sibionics.io/center/app/companion/user/login"
        private const val DEFAULT_REGION = "https://cgm-ce.sisensing.com"
        private const val COMPANION_AGENT = "COMPANION&01.00.03.00&android&android 17&samsung SM-S938B"
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var shouldStop = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(1, buildNotification("Várakozás..."))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        shouldStop = false
        lastTimestamp = 0L
        scope.coroutineContext.cancelChildren()
        scope.launch {
            while (isActive && !shouldStop) {
                fetchGlucoseData()
                if (shouldStop) break
                delay(60_000L) // GS3 percenkénti frissítés
            }
            if (shouldStop) {
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun sha256(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun loginAndGetToken(): Boolean {
        val prefs = getSharedPreferences("SibPrefs", Context.MODE_PRIVATE)
        val email = prefs.getString("user_email", "") ?: ""
        val password = prefs.getString("user_password", "") ?: ""

        if (email.isEmpty() || password.isEmpty()) {
            lastStatus = "Hiányzó e-mail vagy jelszó! (Leállítva)"
            shouldStop = true
            return false
        }

        val isPreHashed = password.length == 64 && password.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        val passwordHash = if (isPreHashed) password.lowercase() else sha256(password)

        try {
            val url = URL(LOGIN_URL)
            val payload = JSONObject().apply {
                put("email", email)
                put("loginType", 0)
                put("password", passwordHash)
            }.toString()

            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("sib-agent", COMPANION_AGENT)
                setRequestProperty("lang", "hu_HU")
                setRequestProperty("timezone", "Europe/Budapest")
            }

            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val responseText = if (code == 200) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                conn.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
            }
            conn.disconnect()

            if (code == 200) {
                val json = JSONObject(responseText)
                if (json.optInt("code") == 200 && json.optBoolean("success")) {
                    val data = json.optJSONObject("data")
                    val token = data?.optString("access_token", "") ?: ""
                    val region = data?.optString("regionDomain", DEFAULT_REGION) ?: DEFAULT_REGION

                    if (token.isNotEmpty()) {
                        prefs.edit()
                            .putString("auth_token", token)
                            .putString("region_domain", region)
                            .apply()
                        lastStatus = "Sikeres bejelentkezés!"
                        return true
                    }
                }
                lastStatus = "Belépési hiba (1 próba után leállítva): ${json.optString("msg", responseText.take(100))}"
                updateNotification("Belépési hiba")
                shouldStop = true
            } else {
                lastStatus = "Login HTTP Hiba: $code (Leállítva)"
                updateNotification("HTTP hiba")
                shouldStop = true
            }
        } catch (e: Exception) {
            lastStatus = "Login hálózati hiba: ${e.message}"
        }
        return false
    }

    private fun fetchGlucoseData(isRetry: Boolean = false) {
        val prefs = getSharedPreferences("SibPrefs", Context.MODE_PRIVATE)
        var token = prefs.getString("auth_token", "") ?: ""
        val regionDomain = prefs.getString("region_domain", DEFAULT_REGION) ?: DEFAULT_REGION

        if (token.isEmpty()) {
            if (!loginAndGetToken()) return
            token = prefs.getString("auth_token", "") ?: ""
        }

        try {
            val endDate = System.currentTimeMillis()
            val startDate = endDate - 86_400_000L // Elmúlt 24 óra
            val url = URL("$regionDomain/companion/share/list?startDate=$startDate&endDate=$endDate")

            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15000
                readTimeout = 15000
                setRequestProperty("authorization", token)
                setRequestProperty("sib-agent", COMPANION_AGENT)
                setRequestProperty("lang", "hu_HU")
                setRequestProperty("timezone", "Europe/Budapest")
            }

            val code = conn.responseCode
            if (code == 200) {
                val response = conn.inputStream.bufferedReader().use { it.readText() }
                conn.disconnect()

                val root = JSONObject(response)
                val apiCode = root.optInt("code", 200)

                if ((apiCode == 602 || apiCode == 401) && !isRetry) {
                    prefs.edit().remove("auth_token").apply()
                    if (loginAndGetToken()) {
                        fetchGlucoseData(isRetry = true)
                    }
                    return
                }

                parseAndSend(response)
            } else {
                conn.disconnect()
                if ((code == 401 || code == 60
