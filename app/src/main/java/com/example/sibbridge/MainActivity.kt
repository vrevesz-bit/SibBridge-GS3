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
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var valueText: TextView
    private val uiHandler = Handler(Looper.getMainLooper())

    private val refreshRunnable = object : Runnable {
        override fun run() {
            updateUI()
            uiHandler.postDelayed(this, 1000L) // Másodpercenkénti élő frissítés
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestNotificationPermission()

        val rootScroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#1E1E1E"))
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad, pad, pad)
        }

        val titleLabel = TextView(this).apply {
            text = "Sibionics Follow (Companion) Bejelentkezés:"
            setTextColor(Color.LTGRAY)
            textSize = 18f
        }

        val emailInput = EditText(this).apply {
            hint = "E-mail cím"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            textSize = 18f
        }

        val passwordInput = EditText(this).apply {
            hint = "Jelszó vagy 64 karakteres SHA-256 hash"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            textSize = 18f
        }

        val startBtn = Button(this).apply {
            text = "MENTÉS ÉS SZINKRONIZÁLÁS INDÍTÁSA"
        }

        val stopBtn = Button(this).apply {
            text = "LEÁLLÍTÁS"
        }

        statusText = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            val topPad = (16 * resources.displayMetrics.density).toInt()
            setPadding(0, topPad, 0, 8)
        }

        valueText = TextView(this).apply {
            setTextColor(Color.parseColor("#80CBC4"))
            textSize = 18f
        }

        layout.addView(titleLabel)
        layout.addView(emailInput)
        layout.addView(passwordInput)
        layout.addView(startBtn)
        layout.addView(stopBtn)
        layout.addView(statusText)
        layout.addView(valueText)
        rootScroll.addView(layout)
        setContentView(rootScroll)

        val prefs = getSharedPreferences("SibPrefs", Context.MODE_PRIVATE)
        emailInput.setText(prefs.getString("user_email", ""))
        passwordInput.setText(prefs.getString("user_password", ""))

        startBtn.setOnClickListener {
            val email = emailInput.text.toString().trim()
            val password = passwordInput.text.toString().trim()

            prefs.edit()
                .putString("user_email", email)
                .putString("user_password", password)
                .remove("auth_token")
                .apply()

            SyncService.lastStatus = "Bejelentkezés folyamatban..."
            updateUI()

            val serviceIntent = Intent(this, SyncService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
        }

        stopBtn.setOnClickListener {
            stopService(Intent(this, SyncService::class.java))
            SyncService.lastStatus = "Szolgáltatás leállítva."
            updateUI()
        }

        updateUI()
    }

    override fun onResume() {
        super.onResume()
        uiHandler.post(refreshRunnable)
    }

    override fun onPause() {
        super.onPause()
        uiHandler.removeCallbacks(refreshRunnable)
    }

    private fun updateUI() {
        statusText.text = "Állapot: ${SyncService.lastStatus}"
        valueText.text = "Utolsó érték: ${SyncService.lastValue}"
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    101
                )
            }
        }
    }
}
