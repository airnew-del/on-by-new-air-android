package com.example

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import com.example.notifications.OnNotificationHelper
import com.example.notifications.OneSignalManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException
import java.lang.ref.WeakReference

class MainActivity : ComponentActivity() {

    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermissionRequest: PermissionRequest? = null
    private var usingLocalAssets: Boolean = false
    private var webPageLoaded: Boolean = false
    private var pendingOpenNotificationJson: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val localAssetHost = "appassets.androidplatform.net"
    private val localEntryUrl = "https://$localAssetHost/assets/www/index.html"
    private val hostedFallbackUrl = OnNotificationHelper.WEB_APP_URL

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            scope.launch {
                OneSignalManager.requestNotificationPermission(true)
            }
        }
    }

    private val mediaPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val request = pendingWebPermissionRequest ?: return@registerForActivityResult
        pendingWebPermissionRequest = null

        val grantedResources = mutableListOf<String>()
        request.resources.forEach { resource ->
            when (resource) {
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> {
                    val hasMic = results[Manifest.permission.RECORD_AUDIO] == true ||
                        isPermissionGranted(Manifest.permission.RECORD_AUDIO)
                    if (hasMic) grantedResources += resource
                }
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> {
                    val hasCam = results[Manifest.permission.CAMERA] == true ||
                        isPermissionGranted(Manifest.permission.CAMERA)
                    if (hasCam) grantedResources += resource
                }
                else -> grantedResources += resource
            }
        }

        if (grantedResources.isNotEmpty()) {
            request.grant(grantedResources.toTypedArray())
        } else {
            request.deny()
        }
    }

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val callback = filePathCallback ?: return@registerForActivityResult
        filePathCallback = null

        if (result.resultCode != Activity.RESULT_OK || result.data == null) {
            callback.onReceiveValue(null)
            return@registerForActivityResult
        }

        val data = result.data!!
        val uris = mutableListOf<Uri>()
        val clipData = data.clipData
        if (clipData != null && clipData.itemCount > 0) {
            for (i in 0 until clipData.itemCount) {
                clipData.getItemAt(i).uri?.let { uris += it }
            }
        } else {
            data.data?.let { uris += it }
        }

        callback.onReceiveValue(if (uris.isNotEmpty()) uris.toTypedArray() else null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        val darkBarColor = Color.parseColor("#0B0B10")
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(darkBarColor),
            navigationBarStyle = SystemBarStyle.dark(darkBarColor),
        )
        super.onCreate(savedInstanceState)

        activeInstance = WeakReference(this)

        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.statusBarColor = darkBarColor
            window.navigationBarColor = darkBarColor
        }

        OnNotificationHelper.ensureNotificationChannel(this)
        usingLocalAssets = hasBundledWebApp()

        val assetLoader = WebViewAssetLoader.Builder()
            .setDomain(localAssetHost)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView = WebView(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(darkBarColor)
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false

            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                @Suppress("DEPRECATION")
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = false
                allowContentAccess = true
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                cacheMode = WebSettings.LOAD_DEFAULT
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(false)
            }

            addJavascriptInterface(AndroidBridge(applicationContext), "AndroidBridge")

            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    webPageLoaded = true
                    flushPendingNotificationOpen()
                }

                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? {
                    val response = assetLoader.shouldInterceptRequest(request.url)
                    if (response != null) return response

                    if (usingLocalAssets &&
                        request.url.host == localAssetHost &&
                        request.isForMainFrame &&
                        !request.url.path.orEmpty().contains('.')
                    ) {
                        return assetLoader.shouldInterceptRequest(Uri.parse(localEntryUrl))
                    }
                    return null
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    val url = request.url
                    val scheme = url.scheme.orEmpty().lowercase()
                    if (scheme != "http" && scheme != "https") {
                        return openExternalUri(url)
                    }
                    val host = url.host.orEmpty().lowercase()
                    val keepInsideApp = host == localAssetHost ||
                        host == "on-newair.web.app" ||
                        host.endsWith(".on-newair.web.app") ||
                        host.endsWith("firebaseapp.com") ||
                        host.endsWith("googleapis.com") ||
                        host.endsWith("accounts.google.com") ||
                        host.endsWith("supabase.co")
                    return if (keepInsideApp) false else openExternalUri(url)
                }
            }

            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    runOnUiThread {
                        handleWebPermissionRequest(request)
                    }
                }

                override fun onShowFileChooser(
                    webView: WebView?,
                    filePathCallback: ValueCallback<Array<Uri>>?,
                    fileChooserParams: FileChooserParams?,
                ): Boolean {
                    this@MainActivity.filePathCallback?.onReceiveValue(null)
                    this@MainActivity.filePathCallback = filePathCallback

                    val intent = buildFilePickerIntent(fileChooserParams)
                    return try {
                        fileChooserLauncher.launch(intent)
                        true
                    } catch (_: Exception) {
                        this@MainActivity.filePathCallback?.onReceiveValue(null)
                        this@MainActivity.filePathCallback = null
                        false
                    }
                }
            }
        }

        val container = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(darkBarColor)
            addView(
                webView,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT,
                ),
            )
        }

        ViewCompat.setOnApplyWindowInsetsListener(container) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime(),
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            WindowInsetsCompat.CONSUMED
        }

        setContentView(container)
        ViewCompat.requestApplyInsets(container)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (this@MainActivity::webView.isInitialized && webView.canGoBack()) {
                        webView.goBack()
                    } else {
                        moveTaskToBack(true)
                    }
                }
            },
        )

        requestNotificationPermissionIfNeeded()
        captureNotificationDeepLink(intent)

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
        } else {
            webView.loadUrl(if (usingLocalAssets) localEntryUrl else hostedFallbackUrl)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureNotificationDeepLink(intent)
    }

    private fun captureNotificationDeepLink(intent: Intent?) {
        val chatId = intent?.getStringExtra(OnNotificationHelper.EXTRA_CHAT_ID).orEmpty()
        val kind = intent?.getStringExtra(OnNotificationHelper.EXTRA_KIND).orEmpty()
        if (chatId.isBlank() && kind.isBlank()) return

        if (chatId.isNotBlank()) {
            OnNotificationHelper.clearHistory(this, chatId)
        }

        val payload = JSONObject().apply {
            put("chatId", chatId)
            put("kind", kind)
            put("messageId", intent?.getStringExtra(OnNotificationHelper.EXTRA_MESSAGE_ID).orEmpty())
            put("channelId", intent?.getStringExtra(OnNotificationHelper.EXTRA_CHANNEL_ID).orEmpty())
            put("statusId", intent?.getStringExtra(OnNotificationHelper.EXTRA_STATUS_ID).orEmpty())
            put("senderUid", intent?.getStringExtra(OnNotificationHelper.EXTRA_SENDER_UID).orEmpty())
        }.toString()

        pendingOpenNotificationJson = payload
        if (webPageLoaded) {
            flushPendingNotificationOpen()
        }
    }

    private fun flushPendingNotificationOpen() {
        val json = pendingOpenNotificationJson ?: return
        pendingOpenNotificationJson = null
        val quoted = JSONObject.quote(json)
        evaluateJsSafely("window.__onOpenNotification && window.__onOpenNotification(JSON.parse($quoted));")
    }

    private fun evaluateJsSafely(script: String) {
        if (!this::webView.isInitialized) return
        webView.post {
            try {
                webView.evaluateJavascript(script, null)
            } catch (_: Exception) {
                // Ignore if WebView was detached
            }
        }
    }

    private fun hasBundledWebApp(): Boolean {
        return try {
            assets.list("www")?.contains("index.html") == true
        } catch (_: IOException) {
            false
        }
    }

    private fun handleWebPermissionRequest(request: PermissionRequest) {
        val needed = mutableListOf<String>()
        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources &&
            !isPermissionGranted(Manifest.permission.RECORD_AUDIO)
        ) {
            needed += Manifest.permission.RECORD_AUDIO
        }
        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in request.resources &&
            !isPermissionGranted(Manifest.permission.CAMERA)
        ) {
            needed += Manifest.permission.CAMERA
        }

        if (needed.isEmpty()) {
            request.grant(request.resources)
        } else {
            pendingWebPermissionRequest?.deny()
            pendingWebPermissionRequest = request
            mediaPermissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun buildFilePickerIntent(params: WebChromeClient.FileChooserParams?): Intent {
        val rawTypes = params?.acceptTypes
            ?.filter { it.isNotBlank() }
            ?.flatMap { it.split(",") }
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        val mimeTypes = rawTypes.mapNotNull { token ->
            when {
                token.contains("/") -> token
                token.equals(".pdf", ignoreCase = true) -> "application/pdf"
                token.equals(".doc", ignoreCase = true) -> "application/msword"
                token.equals(".docx", ignoreCase = true) ->
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                token.equals(".jpg", ignoreCase = true) || token.equals(".jpeg", ignoreCase = true) -> "image/jpeg"
                token.equals(".png", ignoreCase = true) -> "image/png"
                token.equals(".mp4", ignoreCase = true) -> "video/mp4"
                token.equals(".mp3", ignoreCase = true) || token.equals(".m4a", ignoreCase = true) -> "audio/*"
                else -> null
            }
        }.distinct()

        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (mimeTypes.size == 1) mimeTypes.first() else "*/*"
            if (mimeTypes.size > 1) {
                putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
            }
            if (params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !isPermissionGranted(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            scope.launch {
                OneSignalManager.requestNotificationPermission(false)
            }
        }
    }

    private fun isPermissionGranted(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun openExternalUri(uri: Uri): Boolean {
        return try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (this::webView.isInitialized) {
            webView.saveState(outState)
        }
    }

    override fun onResume() {
        super.onResume()
        activeInstance = WeakReference(this)
        if (this::webView.isInitialized) webView.onResume()
    }

    override fun onPause() {
        if (this::webView.isInitialized) webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        pendingWebPermissionRequest?.deny()
        pendingWebPermissionRequest = null
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        if (this::webView.isInitialized) {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private val mainHandler = Handler(Looper.getMainLooper())
        @Volatile
        private var activeInstance: WeakReference<MainActivity>? = null

        fun dispatchNotificationAction(jsonPayload: String) {
            mainHandler.post {
                val quoted = JSONObject.quote(jsonPayload)
                activeInstance?.get()?.evaluateJsSafely(
                    "window.__onNotificationAction && window.__onNotificationAction(JSON.parse($quoted));",
                )
            }
        }

        fun dispatchFcmToken(token: String) {
            mainHandler.post {
                val quoted = JSONObject.quote(token)
                activeInstance?.get()?.evaluateJsSafely(
                    "window.__onFcmToken && window.__onFcmToken($quoted);",
                )
            }
        }

        fun dispatchOneSignalSubscriptionId(subscriptionId: String) {
            mainHandler.post {
                val quoted = JSONObject.quote(subscriptionId)
                activeInstance?.get()?.evaluateJsSafely(
                    "window.__onOneSignalRegistered && window.__onOneSignalRegistered($quoted);",
                )
            }
        }
    }
}
