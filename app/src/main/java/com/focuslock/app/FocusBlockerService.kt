package com.focuslock.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.view.accessibility.AccessibilityEvent
import org.json.JSONArray

class FocusBlockerService : AccessibilityService() {

    private var lastRedirectTime = 0L

    // Phone Dialer packages (Emergency Call mode ON hone par allow honge)
    private val dialerKeywords = listOf(
        "dialer",
        "incallui",
        "telecom",
        "com.android.phone",
        "com.samsung.android.incallui",
        "com.google.android.dialer"
    )

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val openedPkg = event.packageName?.toString() ?: return

        // Kabhi bhi khud FocusLock ya System UI ko block na karein
        if (openedPkg == packageName || openedPkg == "com.android.systemui") return

        val prefs = getSharedPreferences("focuslock_native_prefs", Context.MODE_PRIVATE)
        val endTime = prefs.getLong("end_time", 0L)

        // Agar focus session active nahi hai ya time khatam ho chuka hai -> kuch mat roko
        if (endTime <= 0L || System.currentTimeMillis() >= endTime) return

        val emergencyCallsAllowed = prefs.getBoolean("emergency_calls_allowed", false)
        val isDialerApp = dialerKeywords.any { openedPkg.contains(it, ignoreCase = true) }

        // Emergency call enabled hone par dialer ko allow karein
        if (isDialerApp && emergencyCallsAllowed) return

        // Blocked packages list check karein
        val blockedJson = prefs.getString("blocked_packages", "[]") ?: "[]"
        val blockedSet = mutableSetOf<String>()
        try {
            val arr = JSONArray(blockedJson)
            for (i in 0 until arr.length()) {
                blockedSet.add(arr.getString(i))
            }
        } catch (_: Exception) {
            return
        }

        val shouldBlock = blockedSet.contains(openedPkg) || (isDialerApp && !emergencyCallsAllowed)
        if (!shouldBlock) return

        // Rapid loop protection (600ms cooldown)
        val now = System.currentTimeMillis()
        if (now - lastRedirectTime < 600L) return
        lastRedirectTime = now

        val appName = resolveAppLabel(openedPkg)

        // Turant FocusLock ke minimal Block Screen par wapas bhej dein
        val blockIntent = Intent(this, MainActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            putExtra("blocked_app_name", appName)
        }
        startActivity(blockIntent)
    }

    private fun resolveAppLabel(pkg: String): String {
        return try {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            "App"
        }
    }

    override fun onInterrupt() {
        // Required override
    }
}
