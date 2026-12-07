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
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URL
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class SyncService : Service() {

    companion object {
        var lastStatus: String = "Várakozás..."
        var lastValue: String = "Nincs adat"
        @Volatile private var lastTimestamp: Long = 0L
        @Volatile private var latestMgdl: Int = 0
        @Volatile private var latestDirection: String = "Flat"
        private const val CHANNEL_ID = "SibBridgeChannel"
        private const val LOGIN_URL = "https://cgm.sibionics.io/center/app/companion/user/login"
        private const val DEFAULT_REGION = "https://cgm-ce.sisensing.com"
        private const val COMPANION_AGENT = "COMPANION&01.00.03.00&android&android 17&samsung SM-S938B"
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile private var shouldStop = false
    @Volatile private var serverRunning = false
    private var serverSocket: ServerSocket? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(1, buildNotification("Várakozás..."))
        ensureServerStarted()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        shouldStop = false
        ensureServerStarted()
        scope.coroutineContext.cancelChildren()
        scope.launch {
            while (isActive && !shouldStop) {
                fetchGlucoseData()
                if (shouldStop) break
                delay(60_000L)
            }
            if (shouldStop) {
                stopServer()
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun ensureServerStarted() {
        if (serverRunning && serverSocket != null && !serverSocket!!.isClosed) return
        serverRunning = true
        Thread {
            try {
                try { serverSocket?.close() } catch (_: Exception) {}
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(17580), 20)
                serverSocket = ss

                while (serverRunning && !shouldStop && !ss.isClosed) {
                    val client = ss.accept()
                    Thread {
                        try {
                            client.soTimeout = 3000
                            val reader = BufferedReader(InputStreamReader(client.getInputStream()))
                            val requestLine = reader.readLine() ?: ""
                            while (reader.ready()) {
                                val line = reader.readLine()
                                if (line.isNullOrEmpty()) break
                            }

                            val jsonBody = buildNightscoutJson(requestLine)
                            val bodyBytes = jsonBody.toByteArray(Charsets.UTF_8)
                            val header = "HTTP/1.0 200 OK\r\n" +
                                    "Content-Type: application/json; charset=utf-8\r\n" +
                                    "Content-Length: ${bodyBytes.size}\r\n" +
                                    "Connection: close\r\n\r\n"

                            val out = client.getOutputStream()
                            out.write(header.toByteArray(Charsets.UTF_8))
                            out.write(bodyBytes)
                            out.flush()
                            client.close()
                        } catch (_: Exception) {
                            try { client.close() } catch (_: Exception) {}
                        }
                    }.start()
                }
            } catch (e: Exception) {
                serverRunning = false
                lastStatus = "Szerver port hiba: ${e.message}"
            }
        }.start()
    }

    private fun stopServer() {
        serverRunning = false
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
    }

    private fun buildNightscoutJson(requestLine: String): String {
        if (requestLine.contains("/status")) {
            return JSONObject().apply {
                put("status", "ok")
                put("name", "SibBridge")
                put("version", "1.0.0")
                put("apiEnabled", true)
            }.toString()
        }

        val arr = JSONArray()
        if (latestMgdl > 0 && lastTimestamp > 0L) {
            val isoFormat = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
            val entry = JSONObject().apply {
                put("_id", "sib_$lastTimestamp")
                put("type", "sgv")
                put("sgv", latestMgdl)
                put("direction", latestDirection)
                put("date", lastTimestamp)
                put("dateString", isoFormat.format(Date(lastTimestamp)))
                put("device", "SibBridge-GS3")
            }
            arr.put(entry)
        }
        return arr.toString()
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
                lastStatus = "Belépési hiba: ${json.optString("msg", responseText.take(100))}"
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
            val startDate = endDate - 86_400_000L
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
                if ((code == 401 || code == 602) && !isRetry) {
                    prefs.edit().remove("auth_token").apply()
                    if (loginAndGetToken()) {
                        fetchGlucoseData(isRetry = true)
                    }
                } else {
                    lastStatus = "HTTP Hiba: $code"
                }
            }
        } catch (e: Exception) {
            lastStatus = "Hálózati hiba: ${e.message}"
        }
    }

    private fun parseAndSend(jsonStr: String) {
        try {
            val root = JSONObject(jsonStr)
            val glucoseObj = findGlucoseObject(root)

            if (glucoseObj == null) {
                val preview = jsonStr.take(180)
                lastStatus = "Nem található szenzoradat. Válasz: $preview"
                return
            }

            val valStr = if (glucoseObj.has("v")) glucoseObj.optString("v", "") else glucoseObj.optString("rv", "")
            val timeStr = glucoseObj.optString("t", "")
            val trendCode = if (glucoseObj.has("s")) glucoseObj.optInt("s", 0) else glucoseObj.optInt("rs", 0)

            val mmol = valStr.toDoubleOrNull()
            if (mmol == null) {
                lastStatus = "Hibás érték formátum: $valStr"
                return
            }

            val timestamp = timeStr.toLongOrNull() ?: System.currentTimeMillis()
            val mgdl = mmol * 18.0182

            latestMgdl = mgdl.toInt()
            latestDirection = when (trendCode) {
                0, 1 -> "Flat"
                2 -> "FortyFiveUp"
                3 -> "SingleUp"
                4 -> "DoubleUp"
                5 -> "FortyFiveDown"
                6 -> "SingleDown"
                7 -> "DoubleDown"
                else -> "Flat"
            }

            lastValue = "$mmol mmol/L (${latestMgdl} mg/dL)"
            lastStatus = "Sikeres lekérés (HTTP 200)"

            updateNotification("$mmol mmol/L")

            if (timestamp > lastTimestamp) {
                lastTimestamp = timestamp
            }
        } catch (e: Exception) {
            lastStatus = "JSON hiba: ${e.message}"
        }
    }

    private fun findGlucoseObject(node: Any?): JSONObject? {
        when (node) {
            is JSONObject -> {
                if (node.has("deviceGlucose") && !node.isNull("deviceGlucose")) {
                    val obj = node.optJSONObject("deviceGlucose")
                    if (obj != null && (obj.has("v") || obj.has("rv"))) return obj
                }
                if ((node.has("v") || node.has("rv")) && node.has("t")) {
                    return node
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    val found = findGlucoseObject(node.opt(keys.next()))
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findGlucoseObject(node.opt(i))
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "SibBridge Szinkronizálás",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(text)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setOngoing(true)
            .setOnlyAlertOnce(false)
            .build()
    }

    private fun updateNotification(text: String) {
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(1, buildNotification(text))
    }

    override fun onDestroy() {
        stopServer()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
