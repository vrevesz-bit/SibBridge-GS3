package com.example.sibbridge

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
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
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class SyncService : Service() {

    companion object {
        @Volatile var isRunning: Boolean = false
        @Volatile var lastStatus: String = "Várakozás az indításra..."
        @Volatile var lastMmolText: String = "--.-"
        @Volatile var lastMgdlText: String = "--- mg/dL"
        @Volatile var lastTrendArrow: String = "→"
        @Volatile var lastUpdateTime: String = "Még nincs adat"
        @Volatile var isConnectedOk: Boolean = false

        private val logLines = mutableListOf<String>()
        @Volatile var eventLogText: String = "Még nincs naplózott esemény."

        fun addLog(message: String) {
            val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            synchronized(logLines) {
                logLines.add(0, "[$ts] $message")
                while (logLines.size > 20) {
                    logLines.removeAt(logLines.lastIndex)
                }
                eventLogText = logLines.joinToString("\n")
            }
        }

        @Volatile private var lastTimestamp: Long = 0L
        @Volatile private var latestMgdl: Int = 0
        @Volatile private var latestDirection: String = "Flat"

        private val serverStarted = AtomicBoolean(false)
        private var serverSocket: ServerSocket? = null

        private const val LOCAL_PORT = 17585
        private const val CHANNEL_ID = "SibBridgeChannel"
        private const val ACTION_POLL_ALARM = "com.example.sibbridge.ACTION_POLL_ALARM"
        private const val LOGIN_URL = "https://cgm.sibionics.io/center/app/companion/user/login"
        private const val DEFAULT_REGION = "https://cgm-ce.sisensing.com"
        private const val COMPANION_AGENT = "COMPANION&01.00.03.00&android&android 17&samsung SM-S938B"
    }

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    @Volatile private var shouldStop = false
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        startForeground(1, buildNotification("Várakozás..."))
        acquireWakeLock()
        addLog("Háttérszolgáltatás elindult")
        ensureServerStarted()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        shouldStop = false
        isRunning = true
        acquireWakeLock()
        ensureServerStarted()

        scope.launch {
            fetchGlucoseData()
            if (!shouldStop) {
                scheduleNextAlarm()
            } else {
                cancelNextAlarm()
                isRunning = false
                isConnectedOk = false
                stopServer()
                stopSelf()
            }
        }
        return START_STICKY
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SibBridge::SyncWakeLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(10 * 60 * 1000L)
            }
        } catch (_: Exception) {}
    }

    private fun scheduleNextAlarm() {
        try {
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(this, SyncService::class.java).apply {
                action = ACTION_POLL_ALARM
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val pendingIntent = PendingIntent.getService(this, 1001, intent, flags)
            val triggerAt = SystemClock.elapsedRealtime() + 60_000L

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent)
            } else {
                alarmManager.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAt, pendingIntent)
            }
        } catch (e: Exception) {
            addLog("Időzítő figyelmeztetés: ${e.message}")
        }
    }

    private fun cancelNextAlarm() {
        try {
            val alarmManager = getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(this, SyncService::class.java).apply {
                action = ACTION_POLL_ALARM
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
            val pendingIntent = PendingIntent.getService(this, 1001, intent, flags)
            alarmManager.cancel(pendingIntent)
        } catch (_: Exception) {}
    }

    private fun ensureServerStarted() {
        if (serverSocket != null && !serverSocket!!.isClosed) return
        if (!serverStarted.compareAndSet(false, true)) return

        Thread {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress("127.0.0.1", LOCAL_PORT), 20)
                serverSocket = ss
                addLog("Helyi Nightscout szerver figyel a $LOCAL_PORT-ös porton")

                while (!shouldStop && !ss.isClosed) {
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
                serverStarted.set(false)
                lastStatus = "Szerver port hiba: ${e.message}"
                addLog("HIBA a $LOCAL_PORT-ös porton: ${e.message}")
                isConnectedOk = false
            }
        }.start()
    }

    private fun stopServer() {
        serverStarted.set(false)
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        addLog("Helyi Nightscout szerver leállítva")
    }

    private fun buildNightscoutJson(requestLine: String): String {
        if (requestLine.contains("/status")) {
            return JSONObject().apply {
                put("status", "ok")
                put("name", "SibBridge")
                put("version", "1.1.3")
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
            lastStatus = "Hiányzó e-mail vagy jelszó!"
            addLog("HIBA: Hiányzó e-mail vagy jelszó")
            isConnectedOk = false
            shouldStop = true
            return false
        }

        val isPreHashed = password.length == 64 && password.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
        val passwordHash = if (isPreHashed) password.lowercase() else sha256(password)

        try {
            addLog("Bejelentkezés a Sibionics szerverre...")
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
                        lastStatus = "Sikeres bejelentkezés"
                        addLog("Sikeres bejelentkezés (új token mentve)")
                        return true
                    }
                }
                val msg = json.optString("msg", responseText.take(60))
                lastStatus = "Újrapróbálás (Belépés): $msg"
                addLog("Belépési elutasítás: $msg (újrapróbálás 60 mp múlva)")
                isConnectedOk = false
                updateNotification("Újracsatlakozás...")
            } else {
                lastStatus = "Újrapróbálás (Login HTTP $code)..."
                addLog("Login szerver HTTP $code hiba (újrapróbálás 60 mp múlva)")
                isConnectedOk = false
                updateNotification("Szerver várakozás (HTTP $code)...")
            }
        } catch (e: Exception) {
            lastStatus = "Hálózati hiba (újrapróbálás): ${e.message}"
            addLog("Login hálózati hiba: ${e.message}")
            isConnectedOk = false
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
                    addLog("Token lejárt (API $apiCode), új belépés indítása...")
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
                    addLog("Token elutasítva (HTTP $code), új belépés indítása...")
                    prefs.edit().remove("auth_token").apply()
                    if (loginAndGetToken()) {
                        fetchGlucoseData(isRetry = true)
                    }
                } else {
                    lastStatus = "HTTP Hiba: $code (újrapróbálás...)"
                    addLog("Adatlekérés HTTP $code hiba")
                    isConnectedOk = false
                }
            }
        } catch (e: Exception) {
            lastStatus = "Hálózati hiba: ${e.message}"
            addLog("Adatlekérés hálózati hiba: ${e.message}")
            isConnectedOk = false
        }
    }

    private fun parseAndSend(jsonStr: String) {
        try {
            val root = JSONObject(jsonStr)
            val glucoseObj = findGlucoseObject(root)

            if (glucoseObj == null) {
                lastStatus = "Nincs elérhető szenzoradat"
                addLog("Figyelmeztetés: Üres szenzoradat érkezett")
                isConnectedOk = false
                return
            }

            val valStr = if (glucoseObj.has("v")) glucoseObj.optString("v", "") else glucoseObj.optString("rv", "")
            val timeStr = glucoseObj.optString("t", "")
            val trendCode = if (glucoseObj.has("s")) glucoseObj.optInt("s", 0) else glucoseObj.optInt("rs", 0)

            val mmol = valStr.toDoubleOrNull()
            if (mmol == null) {
                lastStatus = "Hibás érték: $valStr"
                addLog("HIBA: Érvénytelen érték ($valStr)")
                isConnectedOk = false
                return
            }

            val timestamp = timeStr.toLongOrNull() ?: System.currentTimeMillis()
            latestMgdl = (mmol * 18.0182).roundToInt()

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

            lastTrendArrow = when (trendCode) {
                0, 1 -> "→"
                2 -> "↗"
                3 -> "↑"
                4 -> "⇈"
                5 -> "↘"
                6 -> "↓"
                7 -> "⇊"
                else -> "→"
            }

            val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
            val sensorTimeStr = timeFormat.format(Date(timestamp))
            val pollTimeStr = timeFormat.format(Date(System.currentTimeMillis()))

            val wasDisconnected = !isConnectedOk
            lastMmolText = String.format(Locale.US, "%.1f", mmol)
            lastMgdlText = "$latestMgdl mg/dL"
            lastUpdateTime = "Szenzor: $sensorTimeStr  •  Lekérve: $pollTimeStr"
            lastStatus = "Aktív kapcsolat (HTTP 200)"
            isConnectedOk = true

            if (wasDisconnected || timestamp > lastTimestamp) {
                addLog("Új mérés: $lastMmolText mmol/L $lastTrendArrow (szenzor: $sensorTimeStr)")
            }

            updateNotification("$lastMmolText mmol/L $lastTrendArrow ($sensorTimeStr)")

            if (timestamp > lastTimestamp) {
                lastTimestamp = timestamp
            }
        } catch (e: Exception) {
            lastStatus = "JSON hiba: ${e.message}"
            addLog("JSON feldolgozási hiba: ${e.message}")
            isConnectedOk = false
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
            .setContentText("Helyi Nightscout szerver: 127.0.0.1:$LOCAL_PORT")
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
        isRunning = false
        isConnectedOk = false
        lastStatus = "Szolgáltatás leállítva"
        addLog("Háttérszolgáltatás leállítva")
        cancelNextAlarm()
        try { if (wakeLock?.isHeld == true) wakeLock?.release() } catch (_: Exception) {}
        stopServer()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
