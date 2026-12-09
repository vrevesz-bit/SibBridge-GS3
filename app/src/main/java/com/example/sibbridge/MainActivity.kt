package com.example.sibbridge

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvGlucoseValue: TextView
    private lateinit var tvTrendArrow: TextView
    private lateinit var tvMgdlValue: TextView
    private lateinit var tvLastUpdate: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvEventLog: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val updateRunnable = object : Runnable {
        override fun run() {
            refreshUi()
            handler.postDelayed(this, 1000)
        }
    }

    private fun resId(name: String, defType: String): Int {
        return resources.getIdentifier(name, defType, packageName)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(resId("activity_main", "layout"))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    100
                )
            }
        }

        val etEmail = findViewById<EditText>(resId("etEmail", "id"))
        val etPassword = findViewById<EditText>(resId("etPassword", "id"))
        val btnStart = findViewById<Button>(resId("btnStart", "id"))
        val btnStop = findViewById<Button>(resId("btnStop", "id"))

        tvGlucoseValue = findViewById(resId("tvGlucoseValue", "id"))
        tvTrendArrow = findViewById(resId("tvTrendArrow", "id"))
        tvMgdlValue = findViewById(resId("tvMgdlValue", "id"))
        tvLastUpdate = findViewById(resId("tvLastUpdate", "id"))
        tvStatus = findViewById(resId("tvStatus", "id"))
        tvEventLog = findViewById(resId("tvEventLog", "id"))

        val prefs = getSharedPreferences("SibPrefs", Context.MODE_PRIVATE)
        etEmail.setText(prefs.getString("user_email", ""))
        etPassword.setText(prefs.getString("user_password", ""))

        btnStart.setOnClickListener {
            val email = etEmail.text.toString().trim()
            val password = etPassword.text.toString().trim()

            if (email.isEmpty() || password.isEmpty()) {
                Toast.makeText(this, "Add meg az e-mail címet és a jelszót!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            prefs.edit()
                .putString("user_email", email)
                .putString("user_password", password)
                .remove("auth_token")
                .apply()

            SyncService.addLog("Kézi indítás a felhasználói felületről")
            val intent = Intent(this, SyncService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
            Toast.makeText(this, "Szinkronizálás elindítva", Toast.LENGTH_SHORT).show()
            refreshUi()
        }

        btnStop.setOnClickListener {
            SyncService.addLog("Kézi leállítás a felhasználói felületről")
            stopService(Intent(this, SyncService::class.java))
            SyncService.lastStatus = "Szolgáltatás leállítva"
            SyncService.isConnectedOk = false
            refreshUi()
        }
    }

    private fun refreshUi() {
        tvGlucoseValue.text = SyncService.lastMmolText
        tvTrendArrow.text = SyncService.lastTrendArrow
        tvMgdlValue.text = SyncService.lastMgdlText
        tvLastUpdate.text = SyncService.lastUpdateTime
        tvStatus.text = "Állapot: ${SyncService.lastStatus}"
        tvEventLog.text = SyncService.eventLogText

        if (SyncService.isConnectedOk) {
            tvGlucoseValue.setTextColor(Color.parseColor("#2DD4BF"))
            tvTrendArrow.setTextColor(Color.parseColor("#2DD4BF"))
            tvStatus.setTextColor(Color.parseColor("#34D399"))
        } else {
            tvGlucoseValue.setTextColor(Color.parseColor("#94A3B8"))
            tvTrendArrow.setTextColor(Color.parseColor("#94A3B8"))
            tvStatus.setTextColor(Color.parseColor("#F87171"))
        }
    }

    override fun onResume() {
        super.onResume()
        handler.post(updateRunnable)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(updateRunnable)
    }
}
