package com.bogjot.recomp

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var steps: StepsRepository
    private var pageReady = false

    private val stepsPermissionLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { granted: Set<String> ->
        val status = if (granted.containsAll(StepsRepository.PERMISSIONS)) "granted" else "denied"
        callJs("window.__onStepsStatus && window.__onStepsStatus(${JSONObject.quote(status)})")
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted: Boolean ->
        if (granted) Reminders.scheduleAll(this)
        callJs("window.__onNotifStatus && window.__onNotifStatus(${JSONObject.quote(notificationStatus())})")
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        steps = StepsRepository(applicationContext)
        Reminders.ensureChannel(this)

        webView = WebView(this)
        setContentView(webView)

        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        with(webView.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView,
                request: WebResourceRequest
            ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                if (url.host == APP_HOST) return false
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, url))
                } catch (_: Exception) {
                }
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                pageReady = true
            }
        }

        webView.addJavascriptInterface(Bridge(), "AndroidBridge")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript("(window.__onBack && window.__onBack()) ? '1' : '0'") { result ->
                    if (result == null || !result.contains("1")) {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        webView.loadUrl("https://$APP_HOST/assets/www/index.html")
    }

    override fun onResume() {
        super.onResume()
        if (pageReady) callJs("window.__onResume && window.__onResume()")
    }

    private fun callJs(script: String) {
        runOnUiThread {
            if (::webView.isInitialized) webView.evaluateJavascript(script, null)
        }
    }

    private fun notificationStatus(): String =
        if (NotificationManagerCompat.from(this).areNotificationsEnabled()) "granted" else "denied"

    private fun openNotificationSettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        } catch (_: Exception) {
            try {
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun openHealthConnectInstall() {
        val uri = Uri.parse("market://details?id=$HEALTH_CONNECT_PACKAGE&url=healthconnect%3A%2F%2Fonboarding")
        try {
            startActivity(
                Intent(Intent.ACTION_VIEW, uri)
                    .setPackage("com.android.vending")
                    .putExtra("overlay", true)
                    .putExtra("callerId", packageName)
            )
        } catch (_: Exception) {
            try {
                startActivity(
                    Intent(
                        Intent.ACTION_VIEW,
                        Uri.parse("https://play.google.com/store/apps/details?id=$HEALTH_CONNECT_PACKAGE")
                    )
                )
            } catch (_: Exception) {
            }
        }
    }

    private fun openHealthConnectSettings() {
        try {
            startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS))
        } catch (_: Exception) {
        }
    }

    /** Methods the diary page calls through window.AndroidBridge. They run on a background thread. */
    inner class Bridge {
        private val dataFile: File get() = File(filesDir, "diary.json")

        @JavascriptInterface
        fun loadData(): String = try {
            if (dataFile.exists()) dataFile.readText() else ""
        } catch (_: Exception) {
            ""
        }

        @JavascriptInterface
        fun saveData(json: String): Boolean = try {
            val tmp = File(filesDir, "diary.json.tmp")
            tmp.writeText(json)
            if (!tmp.renameTo(dataFile)) {
                dataFile.writeText(json)
                tmp.delete()
            }
            true
        } catch (_: Exception) {
            false
        }

        @JavascriptInterface
        fun stepsStatus(): String = runBlocking { steps.status() }

        @JavascriptInterface
        fun requestStepsPermission() {
            val status = runBlocking { steps.status() }
            runOnUiThread {
                when (status) {
                    "install" -> openHealthConnectInstall()
                    "unavailable" -> callJs("window.__onStepsStatus && window.__onStepsStatus('unavailable')")
                    "granted" -> callJs("window.__onStepsStatus && window.__onStepsStatus('granted')")
                    else -> try {
                        stepsPermissionLauncher.launch(StepsRepository.PERMISSIONS)
                    } catch (_: Exception) {
                        openHealthConnectSettings()
                    }
                }
            }
        }

        @JavascriptInterface
        fun openHealthConnect() {
            runOnUiThread { openHealthConnectSettings() }
        }

        @JavascriptInterface
        fun fetchSteps(from: String, to: String) {
            lifecycleScope.launch {
                val days = withContext(Dispatchers.IO) { steps.dailySteps(from, to) }
                val json = JSONObject()
                for ((date, count) in days) json.put(date, count)
                webView.evaluateJavascript("window.__onSteps && window.__onSteps($json)", null)
            }
        }

        @JavascriptInterface
        fun notificationsStatus(): String = notificationStatus()

        @JavascriptInterface
        fun requestNotifications() {
            runOnUiThread {
                val activity = this@MainActivity
                val needsRuntimePermission = Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(activity, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                if (needsRuntimePermission) {
                    val prefs = getSharedPreferences("app", MODE_PRIVATE)
                    val askedBefore = prefs.getBoolean("notif_asked", false)
                    if (!askedBefore || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
                        prefs.edit().putBoolean("notif_asked", true).apply()
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        openNotificationSettings()
                    }
                } else if (!NotificationManagerCompat.from(activity).areNotificationsEnabled()) {
                    openNotificationSettings()
                } else {
                    callJs("window.__onNotifStatus && window.__onNotifStatus('granted')")
                }
            }
        }

        @JavascriptInterface
        fun setReminders(json: String) {
            Reminders.save(this@MainActivity, json)
            Reminders.scheduleAll(this@MainActivity)
        }

        @JavascriptInterface
        fun appVersion(): String = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        } catch (_: Exception) {
            ""
        }
    }

    companion object {
        const val APP_HOST = "appassets.androidplatform.net"
        const val HEALTH_CONNECT_PACKAGE = "com.google.android.apps.healthdata"
    }
}
