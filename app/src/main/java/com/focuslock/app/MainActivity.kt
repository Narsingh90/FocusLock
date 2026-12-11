package com.focuslock.app

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private var pendingBlockedApp: String? = null
    private var isPageLoaded = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        webView = WebView(this)
        setContentView(webView)

        // Match Sky Blue Light status bar on launch
        window.statusBarColor = Color.parseColor("#F3F9FF")
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            allowFileAccess = true
            allowContentAccess = true
        }

        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(AndroidBridge(), "AndroidBridge")

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val uri = request?.url ?: return false
                // Handle tel: links natively so WebView never shows ERR_UNKNOWN_URL_SCHEME
                if (uri.scheme == "tel") {
                    try {
                        val dialIntent = Intent(Intent.ACTION_DIAL, uri).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        startActivity(dialIntent)
                    } catch (_: Exception) {
                        // Ignore if device has no dialer
                    }
                    return true
                }
                return false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                isPageLoaded = true
                pendingBlockedApp?.let { appName ->
                    triggerWebBlockOverlay(appName)
                    pendingBlockedApp = null
                }
            }
        }

        // Back button press karne par active session destroy na ho
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                moveTaskToBack(true)
            }
        })

        webView.loadUrl("file:///android_asset/index.html")
        handleBlockIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleBlockIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    private fun handleBlockIntent(intent: Intent?) {
        val blockedApp = intent?.getStringExtra("blocked_app_name") ?: return
        intent.removeExtra("blocked_app_name")
        if (isPageLoaded) {
            triggerWebBlockOverlay(blockedApp)
        } else {
            pendingBlockedApp = blockedApp
        }
    }

    private fun triggerWebBlockOverlay(appName: String) {
        val safeName = JSONObject.quote(appName)
        runOnUiThread {
            webView.evaluateJavascript(
                "window.onNativeAppBlocked && window.onNativeAppBlocked($safeName);",
                null
            )
        }
    }

    inner class AndroidBridge {

        @JavascriptInterface
        fun isAccessibilityEnabled(): Boolean {
            val expectedComponent = ComponentName(this@MainActivity, FocusBlockerService::class.java)
            val enabledServices = Settings.Secure.getString(
                contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false

            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val service = splitter.next()
                val enabledComponent = ComponentName.unflattenFromString(service)
                if (enabledComponent == expectedComponent) return true
            }
            return false
        }

        @JavascriptInterface
        fun openAccessibilitySettings() {
            runOnUiThread {
                val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                startActivity(intent)
            }
        }

        @JavascriptInterface
        fun getInstalledApps(): String {
            val pm = packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolveInfos = pm.queryIntentActivities(mainIntent, 0)
            val seen = mutableSetOf<String>()
            val result = JSONArray()

            for (ri in resolveInfos) {
                val pkg = ri.activityInfo.packageName ?: continue
                if (pkg == packageName || seen.contains(pkg)) continue
                if (pkg == "com.android.settings" || pkg.contains("dialer", true)) continue
                seen.add(pkg)

                val label = ri.loadLabel(pm)?.toString()?.trim() ?: pkg
                val obj = JSONObject().apply {
                    put("packageName", pkg)
                    put("name", label)
                }
                result.put(obj)
            }
            return result.toString()
        }

        @JavascriptInterface
        fun startFocusLock(endTimeMillis: Long, blockedPackagesJson: String) {
            val prefs = getSharedPreferences("focuslock_native_prefs", Context.MODE_PRIVATE)
            prefs.edit()
                .putLong("end_time", endTimeMillis)
                .putString("blocked_packages", blockedPackagesJson)
                .putBoolean("emergency_calls_allowed", false)
                .apply()
        }

        @JavascriptInterface
        fun stopFocusLock() {
            val prefs = getSharedPreferences("focuslock_native_prefs", Context.MODE_PRIVATE)
            prefs.edit()
                .putLong("end_time", 0L)
                .putBoolean("emergency_calls_allowed", false)
                .apply()
        }

        @JavascriptInterface
        fun setEmergencyCallsAllowed(allowed: Boolean) {
            val prefs = getSharedPreferences("focuslock_native_prefs", Context.MODE_PRIVATE)
            prefs.edit()
                .putBoolean("emergency_calls_allowed", allowed)
                .apply()
        }

        @JavascriptInterface
        fun openDialer(number: String) {
            runOnUiThread {
                try {
                    val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    startActivity(dialIntent)
                } catch (_: Exception) {
                    // Ignore if no dialer app exists
                }
            }
        }

        @JavascriptInterface
        fun setDarkStatusBar(isDark: Boolean) {
            runOnUiThread {
                window.statusBarColor = Color.parseColor(if (isDark) "#08101A" else "#F3F9FF")
                WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = !isDark
            }
        }
    }
}
