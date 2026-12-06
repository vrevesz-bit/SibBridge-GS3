package com.example.sibbridge

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var emailInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var logText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

        val prefs = getSharedPreferences("SibPrefs", Context.MODE_PRIVATE)
        val savedEmail = prefs.getString("user_email", "") ?: ""
        val savedPass = prefs.getString("user_password", "") ?: ""

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        val title = TextView(this).apply {
            text = "Sibionics Follow (Companion) Bejelentkezés:"
            textSize = 16f
            setPadding(0, 0, 0, 16)
        }

        emailInput = EditText(this).apply {
            setText(savedEmail)
            hint = "Follow E-mail cím"
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        }

        passwordInput = EditText(this).apply {
            setText(savedPass)
            hint = "Follow Jelszó"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }

        val startBtn = Button(this).apply {
            text = "Mentés és Szinkronizálás Indítása"
            setOnClickListener {
                val email = emailInput.text.toString().trim()
                val pass = passwordInput.text.toString().trim()

                // Új adatok mentésekor töröljük a régi tokent, hogy frissen jelentkezzen be
                prefs.edit()
                    .putString("user_email", email)
                    .putString("user_password", pass)
                    .remove("auth_token")
                    .apply()

                val serviceIntent = Intent(this@MainActivity, SyncService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    startForegroundService(serviceIntent)
                } else {
                    startService(serviceIntent)
                }
                SyncService.lastStatus = "Bejelentkezés folyamatban..."
                updateLog()
            }
        }

        val stopBtn = Button(this).apply {
            text = "Leállítás"
            setOnClickListener {
                stopService(Intent(this@MainActivity, SyncService::class.java))
                SyncService.lastStatus = "Szolgáltatás leállítva"
                updateLog()
            }
        }

        logText = TextView(this).apply {
            textSize = 15f
            setPadding(0, 36, 0, 0)
        }

        layout.addView(title)
        layout.addView(emailInput)
        layout.addView(passwordInput)
        layout.addView(startBtn)
        layout.addView(stopBtn)
        layout.addView(logText)
        setContentView(layout)
    }

    override fun onResume() {
        super.onResume()
        updateLog()
    }

    private fun updateLog() {
        logText.text = "Állapot: ${SyncService.lastStatus}\nUtolsó érték: ${SyncService.lastValue}"
    }
}
