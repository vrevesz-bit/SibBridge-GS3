package com.example.sibbridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            val prefs = context.getSharedPreferences("SibPrefs", Context.MODE_PRIVATE)
            val email = prefs.getString("user_email", "") ?: ""
            val password = prefs.getString("user_password", "") ?: ""

            if (email.isNotEmpty() && password.isNotEmpty()) {
                SyncService.addLog("Automatikus indítás rendszeresemény miatt ($action)")
                val serviceIntent = Intent(context, SyncService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    context.startService(serviceIntent)
                }
            }
        }
    }
}
