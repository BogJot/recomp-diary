package com.bogjot.recomp

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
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
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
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
    private var captureUri: Uri? = null

    private val stepsPermissionLauncher = registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { granted: Set<String> ->
        val status = if (granted.containsAll(StepsRepository.PERMISSIONS)) "granted" else "denied"
        callJs("window.__onStepsStatus && window.__onStepsStatus(${JSONObject.quote(status)})")
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted: Boolean ->
        if (granted) {
            Reminders.scheduleAll(this)
            DailyStatus.schedule(this)
            DailyStatus.show(this)
        }
        callJs("window.__onNotifStatus && window.__onNotifStatus(${JSONObject.quote(notificationStatus())})")
    }

    private val takePictureLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { saved: Boolean ->
        val uri = captureUri
        if (saved && uri != null) preparePhoto(uri)
    }

    private val pickPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        if (uri != null) preparePhoto(uri)
    }

    private val pickFoodFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) deliverFoodFile(uri)
    }

    // Access to the hidden app folder in the user's Google Drive, used to sync the diary between devices.
    private val driveConsentLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        try {
            val auth = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(result.data)
            reportDriveResult(auth)
        } catch (_: Exception) {
            driveReply(error = "access_denied")
        }
    }

    private fun driveReply(token: String? = null, error: String? = null) {
        val json = JSONObject()
        if (token != null) json.put("token", token) else json.put("error", error ?: "failed")
        callJs("window.__onDriveToken && window.__onDriveToken($json)")
    }

    private fun reportDriveResult(auth: AuthorizationResult) {
        val token = auth.accessToken
        if (token.isNullOrEmpty()) driveReply(error = "failed") else driveReply(token = token)
    }

    private fun requestDriveToken(interactive: Boolean) {
        val request = AuthorizationRequest.Builder()
            .setRequestedScopes(listOf(Scope(DRIVE_APPDATA_SCOPE)))
            .build()
        try {
            Identity.getAuthorizationClient(this)
                .authorize(request)
                .addOnSuccessListener { auth ->
                    if (auth.hasResolution()) {
                        val pending = auth.pendingIntent
                        if (!interactive || pending == null) {
                            driveReply(error = "needs_consent")
                        } else {
                            try {
                                driveConsentLauncher.launch(IntentSenderRequest.Builder(pending.intentSender).build())
                            } catch (_: Exception) {
                                driveReply(error = "failed")
                            }
                        }
                    } else {
                        reportDriveResult(auth)
                    }
                }
                .addOnFailureListener { driveReply(error = "failed") }
        } catch (_: Exception) {
            driveReply(error = "unavailable")
        }
    }

    // A dish file that arrived before the page was ready is kept here and delivered after load.
    private var pendingFood: String? = null

    private fun readFoodText(uri: Uri): String? = try {
        contentResolver.openInputStream(uri)?.use { input ->
            val bytes = input.readBytes()
            if (bytes.size > MAX_FOOD_FILE) null else String(bytes, Charsets.UTF_8)
        }
    } catch (_: Exception) {
        null
    }

    private fun deliverFoodFile(uri: Uri) {
        val text = readFoodText(uri) ?: ""
        pendingFood = text
        flushPendingFood()
    }

    private fun flushPendingFood() {
        val text = pendingFood ?: return
        if (!pageReady) return
        pendingFood = null
        callJs("window.__onFoodFile && window.__onFoodFile(${JSONObject.quote(text)})")
    }

    private fun handleIncoming(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val stream = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
                stream
            }
            else -> null
        }
        if (uri != null) {
            deliverFoodFile(uri)
        } else if (intent.action == Intent.ACTION_SEND) {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                pendingFood = shared
                flushPendingFood()
            }
        }
        // Do not process the same intent again after a rotation or resume.
        intent.action = null
        intent.data = null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncoming(intent)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        steps = StepsRepository(applicationContext)
        Reminders.ensureChannel(this)
        DailyStatus.schedule(this)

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
                flushPendingFood()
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
        if (savedInstanceState == null) handleIncoming(intent)
    }

    override fun onResume() {
        super.onResume()
        if (pageReady) callJs("window.__onResume && window.__onResume()")
    }

    override fun onDestroy() {
        // the torch was switched on from the app: do not leave it burning when the app is closed
        if (torchOn) setTorch(false)
        torchCallback?.let { cameraManager()?.unregisterTorchCallback(it) }
        super.onDestroy()
    }

    // ----- torch -----

    private var torchOn = false
    private var torchCallback: CameraManager.TorchCallback? = null

    private fun cameraManager(): CameraManager? = getSystemService(CAMERA_SERVICE) as? CameraManager

    private fun torchCameraId(): String? {
        val cm = cameraManager() ?: return null
        return try {
            val ids = cm.cameraIdList.filter {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            ids.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            } ?: ids.firstOrNull()
        } catch (_: Exception) {
            null
        }
    }

    private fun setTorch(on: Boolean): Boolean {
        val cm = cameraManager() ?: return false
        val id = torchCameraId() ?: return false
        if (torchCallback == null) {
            val cb = object : CameraManager.TorchCallback() {
                override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                    if (cameraId != id) return
                    torchOn = enabled
                    callJs("window.__onTorch && window.__onTorch($enabled)")
                }

                override fun onTorchModeUnavailable(cameraId: String) {
                    if (cameraId != id) return
                    torchOn = false
                    callJs("window.__onTorch && window.__onTorch(false, 'busy')")
                }
            }
            torchCallback = cb
            cm.registerTorchCallback(cb, null)
        }
        return try {
            cm.setTorchMode(id, on)
            torchOn = on
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun callJs(script: String) {
        runOnUiThread {
            if (::webView.isInitialized) webView.evaluateJavascript(script, null)
        }
    }

    private fun callJs(function: String, payload: JSONObject) {
        callJs("window.$function && window.$function($payload)")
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

    private fun preparePhoto(uri: Uri) {
        lifecycleScope.launch {
            val preview = withContext(Dispatchers.IO) {
                try {
                    PhotoStore.prepare(applicationContext, uri)
                } catch (_: Throwable) {
                    null
                }
            }
            val result = JSONObject()
            if (preview != null) result.put("ok", true).put("preview", preview)
            else result.put("ok", false).put("error", "unreadable")
            callJs("__onPhoto", result)
        }
    }

    private fun aiPrefs() = getSharedPreferences("ai", MODE_PRIVATE)

    private fun isInstalled(pkg: String): Boolean = try {
        packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: Exception) {
        false
    }

    private fun lookupAndReport(code: String) {
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { FoodFacts.lookup(code) }
            callJs("__onBarcode", result)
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
        fun appVersion(): String = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: ""
        } catch (_: Exception) {
            ""
        }

        // ----- steps -----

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
                callJs("__onSteps", json)
            }
        }

        // ----- reminders -----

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
        fun getReminders(): String = Reminders.raw(this@MainActivity)

        // ----- day summary in the notification shade -----

        @JavascriptInterface
        fun updateStatus(json: String) {
            DailyStatus.update(applicationContext, json)
        }

        @JavascriptInterface
        fun statusEnabled(): Boolean = DailyStatus.enabled(applicationContext)

        @JavascriptInterface
        fun setStatusEnabled(on: Boolean) {
            DailyStatus.setEnabled(applicationContext, on)
        }

        // ----- photo -----

        @JavascriptInterface
        fun pickPhoto(source: String) {
            runOnUiThread {
                try {
                    if (source == "camera") {
                        val file = PhotoStore.captureFile(this@MainActivity)
                        val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file)
                        captureUri = uri
                        takePictureLauncher.launch(uri)
                    } else {
                        pickPhotoLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                } catch (_: Exception) {
                    callJs("__onPhoto", JSONObject().put("ok", false).put("error", if (source == "camera") "no_camera" else "unreadable"))
                }
            }
        }

        @JavascriptInterface
        fun foodModelAvailable(): Boolean = FoodRecognizer.available(this@MainActivity)

        @JavascriptInterface
        fun recognizeFood() {
            runOnUiThread {
                FoodRecognizer.recognize(this@MainActivity) { result -> callJs("__onRecognize", result) }
            }
        }

        @JavascriptInterface
        fun hasApiKey(): Boolean = !aiPrefs().getString("key", "").isNullOrBlank()

        @JavascriptInterface
        fun setApiKey(key: String) {
            aiPrefs().edit().putString("key", key.trim()).apply()
        }

        @JavascriptInterface
        fun analyzePhoto(prompt: String) {
            val key = aiPrefs().getString("key", "")?.trim().orEmpty()
            val photo = PhotoStore.currentFile(this@MainActivity)
            if (key.isEmpty()) {
                callJs("__onPhotoResult", JSONObject().put("ok", false).put("error", "no_key"))
                return
            }
            if (!PhotoStore.hasCurrent(this@MainActivity)) {
                callJs("__onPhotoResult", JSONObject().put("ok", false).put("error", "no_photo"))
                return
            }
            lifecycleScope.launch {
                val result = withContext(Dispatchers.IO) { ClaudeApi.analyzePhoto(key, photo, prompt) }
                callJs("__onPhotoResult", result)
            }
        }

        @JavascriptInterface
        fun claudeInstalled(): Boolean = isInstalled(CLAUDE_PACKAGE)

        @JavascriptInterface
        fun sharePhotoToClaude(prompt: String) {
            runOnUiThread {
                val activity = this@MainActivity
                val file = PhotoStore.currentFile(activity)
                if (!file.exists()) return@runOnUiThread
                getSystemService(ClipboardManager::class.java)
                    ?.setPrimaryClip(ClipData.newPlainText("Запрос для Claude", prompt))
                val uri = FileProvider.getUriForFile(activity, "$packageName.files", file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_TEXT, prompt)
                    clipData = ClipData.newRawUri("photo", uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                try {
                    startActivity(Intent(send).setPackage(CLAUDE_PACKAGE))
                } catch (_: Exception) {
                    try {
                        startActivity(Intent.createChooser(send, "Отправить фото"))
                    } catch (_: Exception) {
                    }
                }
            }
        }

        @JavascriptInterface
        fun getDriveToken(interactive: Boolean) {
            runOnUiThread { requestDriveToken(interactive) }
        }

        @JavascriptInterface
        fun pickFoodFile() {
            runOnUiThread {
                try {
                    pickFoodFileLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "*/*"))
                } catch (_: Exception) {
                    callJs("window.__onFoodFile && window.__onFoodFile('')")
                }
            }
        }

        @JavascriptInterface
        fun readClipboard() {
            runOnUiThread {
                val clip = getSystemService(ClipboardManager::class.java)?.primaryClip
                val text = if (clip != null && clip.itemCount > 0) {
                    clip.getItemAt(0).coerceToText(this@MainActivity)?.toString() ?: ""
                } else {
                    ""
                }
                callJs("window.__onClipboard && window.__onClipboard(${JSONObject.quote(text)})")
            }
        }

        // ----- barcode -----

        @JavascriptInterface
        fun scanBarcode() {
            runOnUiThread {
                val options = GmsBarcodeScannerOptions.Builder()
                    .setBarcodeFormats(
                        Barcode.FORMAT_EAN_13,
                        Barcode.FORMAT_EAN_8,
                        Barcode.FORMAT_UPC_A,
                        Barcode.FORMAT_UPC_E
                    )
                    .build()
                try {
                    GmsBarcodeScanning.getClient(this@MainActivity, options)
                        .startScan()
                        .addOnSuccessListener { barcode ->
                            val code = barcode.rawValue.orEmpty()
                            if (code.isEmpty()) {
                                callJs("window.__onBarcodeScanError && window.__onBarcodeScanError('failed')")
                            } else {
                                callJs("window.__onBarcodeScanned && window.__onBarcodeScanned(${JSONObject.quote(code)})")
                            }
                        }
                        .addOnFailureListener {
                            callJs("window.__onBarcodeScanError && window.__onBarcodeScanError('failed')")
                        }
                } catch (_: Exception) {
                    callJs("window.__onBarcodeScanError && window.__onBarcodeScanError('unavailable')")
                }
            }
        }

        @JavascriptInterface
        fun lookupBarcode(code: String) {
            lookupAndReport(code)
        }

        // ----- extras in the profile -----

        @JavascriptInterface
        fun hasTorch(): Boolean = torchCameraId() != null

        @JavascriptInterface
        fun toggleTorch(): String {
            val want = !torchOn
            return if (setTorch(want)) (if (want) "on" else "off") else "error"
        }

        @JavascriptInterface
        fun uninstallApp() {
            runOnUiThread {
                val uri = Uri.parse("package:$packageName")
                try {
                    startActivity(Intent(Intent.ACTION_DELETE, uri))
                } catch (_: Exception) {
                    // no uninstall dialog: open the app's page in system settings instead
                    try {
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                    } catch (_: Exception) {
                        callJs("window.__onUninstallError && window.__onUninstallError()")
                    }
                }
            }
        }
    }

    companion object {
        const val APP_HOST = "appassets.androidplatform.net"
        const val HEALTH_CONNECT_PACKAGE = "com.google.android.apps.healthdata"
        const val CLAUDE_PACKAGE = "com.anthropic.claude"
        const val MAX_FOOD_FILE = 1_000_000
        const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
    }
}
