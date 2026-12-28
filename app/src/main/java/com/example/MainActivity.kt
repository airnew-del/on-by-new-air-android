package com.example

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.content.pm.LabeledIntent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.webkit.WebViewAssetLoader
import com.example.media.MediaGalleryHelper
import com.example.notifications.OnNotificationHelper
import com.example.notifications.OneSignalManager
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.lang.ref.WeakReference

class MainActivity : AppCompatActivity() {

    private var webView: WebView? = null
    private lateinit var rootContainer: FrameLayout
    private lateinit var offlineView: LinearLayout
    private lateinit var assetLoader: WebViewAssetLoader
    private var lastKnownUrl: String? = null

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var pendingWebPermissionRequest: PermissionRequest? = null
    private var usingLocalAssets: Boolean = false
    private var webPageLoaded: Boolean = false
    private var keepSplashOnScreen: Boolean = true
    private var mainFrameFailed: Boolean = false
    private var pendingOpenNotificationJson: String? = null
    private var pendingShareJson: String? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val localAssetHost = "appassets.androidplatform.net"
    private val localEntryUrl = "https://$localAssetHost/assets/www/index.html"
    private val hostedFallbackUrl = OnNotificationHelper.WEB_APP_URL

    private val startupPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { results ->
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            results[Manifest.permission.POST_NOTIFICATIONS] == true ||
                isPermissionGranted(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            true
        }
        if (notifGranted) {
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

        try {
            if (grantedResources.isNotEmpty()) {
                request.grant(grantedResources.toTypedArray())
            } else {
                request.deny()
            }
        } catch (_: Throwable) {
            // Request already answered or WebView detached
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

    private val mediaGalleryPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        val granted = MediaGalleryHelper.hasMediaPermission(this)
        evaluateJsSafely(
            "window.dispatchEvent(new CustomEvent('on-media-permission-result',{detail:{granted:$granted}}));",
        )
    }

    private val systemFilePickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK || result.data == null) return@registerForActivityResult
        val data = result.data ?: return@registerForActivityResult
        val uris = extractUrisFromIntentData(data)
        if (uris.isEmpty()) return@registerForActivityResult

        scope.launch {
            val filesArray = withContext(Dispatchers.IO) {
                JSONArray().apply {
                    uris.forEach { uri ->
                        put(MediaGalleryHelper.buildSharedFileJson(applicationContext, uri, "*/*"))
                    }
                }
            }
            val payload = JSONObject().apply {
                put("files", filesArray)
            }.toString()
            val quoted = JSONObject.quote(payload)
            evaluateJsSafely(
                "window.dispatchEvent(new CustomEvent('on-native-files',{detail:JSON.parse($quoted)}));",
            )
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = try {
            installSplashScreen()
        } catch (e: Throwable) {
            e.printStackTrace()
            null
        }
        val darkBarColor = Color.parseColor("#0B0B10")
        try {
            enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(darkBarColor),
                navigationBarStyle = SystemBarStyle.dark(darkBarColor),
            )
        } catch (e: Throwable) {
            e.printStackTrace()
        }
        super.onCreate(savedInstanceState)

        // Release branded splash smoothly once page renders (or after short timeout on slow networks)
        try {
            splashScreen?.setKeepOnScreenCondition { keepSplashOnScreen }
        } catch (e: Throwable) {
            e.printStackTrace()
            keepSplashOnScreen = false
        }
        mainHandler.postDelayed({ keepSplashOnScreen = false }, 1400L)

        activeInstance = WeakReference(this)

        try {
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = false
                isAppearanceLightNavigationBars = false
            }
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                window.statusBarColor = darkBarColor
                window.navigationBarColor = darkBarColor
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        }

        try {
            if (FirebaseApp.getApps(applicationContext).isEmpty()) {
                FirebaseApp.initializeApp(applicationContext)
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        }

        try {
            OnNotificationHelper.ensureNotificationChannel(this)
        } catch (e: Throwable) {
            e.printStackTrace()
        }

        try {
            OneSignalManager.initialize(applicationContext)
        } catch (e: Throwable) {
            e.printStackTrace()
        }

        usingLocalAssets = hasBundledWebApp()

        // Native offline fallback screen (hidden during normal browsing -> zero overlay on WebView)
        offlineView = buildOfflineFallbackView(darkBarColor)

        assetLoader = WebViewAssetLoader.Builder()
            .setDomain(localAssetHost)
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        rootContainer = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(darkBarColor)
        }

        val createdWebView = createConfiguredWebView(darkBarColor)
        webView = createdWebView
        if (createdWebView != null) {
            rootContainer.addView(createdWebView)
        } else {
            offlineView.visibility = View.VISIBLE
        }
        rootContainer.addView(offlineView)

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { view, windowInsets ->
            val insets = windowInsets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime(),
            )
            view.setPadding(insets.left, insets.top, insets.right, insets.bottom)
            WindowInsetsCompat.CONSUMED
        }

        setContentView(rootContainer)
        ViewCompat.requestApplyInsets(rootContainer)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val currentWebView = webView
                    if (currentWebView != null && currentWebView.canGoBack()) {
                        currentWebView.goBack()
                    } else {
                        moveTaskToBack(true)
                    }
                }
            },
        )

        try {
            requestStartupPermissionsIfNeeded()
        } catch (e: Throwable) {
            e.printStackTrace()
        }
        try {
            captureNotificationDeepLink(intent)
        } catch (e: Throwable) {
            e.printStackTrace()
        }
        try {
            handleIncomingShareIntent(intent)
        } catch (e: Throwable) {
            e.printStackTrace()
        }
        try {
            handleProcessTextIntent(intent)
        } catch (e: Throwable) {
            e.printStackTrace()
        }

        try {
            val savedUrl = savedInstanceState?.getString("last_url")?.takeIf {
                it.startsWith("https://")
            }
            val initialUrl = savedUrl ?: if (usingLocalAssets) localEntryUrl else hostedFallbackUrl
            lastKnownUrl = initialUrl
            webView?.loadUrl(initialUrl)
        } catch (e: Throwable) {
            e.printStackTrace()
            keepSplashOnScreen = false
            offlineView.visibility = View.VISIBLE
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createConfiguredWebView(darkBarColor: Int): WebView? {
        return try {
            WebView(this).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor(darkBarColor)
                overScrollMode = View.OVER_SCROLL_NEVER
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false

                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    @Suppress("DEPRECATION")
                    databaseEnabled = true
                    mediaPlaybackRequiresUserGesture = false
                    allowFileAccess = true
                    allowContentAccess = true
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    cacheMode = if (isNetworkAvailable(applicationContext)) {
                        WebSettings.LOAD_DEFAULT
                    } else {
                        WebSettings.LOAD_CACHE_ELSE_NETWORK
                    }
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    setSupportZoom(false)
                }

                addJavascriptInterface(AndroidBridge(applicationContext), "AndroidBridge")

                setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                    startNativeDownload(url, userAgent, contentDisposition, mimetype)
                }

                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        super.onPageStarted(view, url, favicon)
                        mainFrameFailed = false
                        if (!url.isNullOrBlank() && url.startsWith("https://")) {
                            lastKnownUrl = url
                        }
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        super.onPageFinished(view, url)
                        keepSplashOnScreen = false
                        if (!url.isNullOrBlank() && url.startsWith("https://")) {
                            lastKnownUrl = url
                        }
                        if (!mainFrameFailed) {
                            offlineView.visibility = View.GONE
                            view?.visibility = View.VISIBLE
                        }
                        webPageLoaded = true
                        flushPendingNotificationOpen()
                        flushPendingShare()
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        super.onReceivedError(view, request, error)
                        if (request?.isForMainFrame == true) {
                            val url = request.url?.toString()
                            val hasNet = isNetworkAvailable(applicationContext)
                            if (view != null && (!hasNet || !url.isNullOrBlank())) {
                                try {
                                    view.settings.cacheMode = WebSettings.LOAD_CACHE_ELSE_NETWORK
                                    if (!url.isNullOrBlank()) {
                                        view.loadUrl(url)
                                    } else {
                                        view.reload()
                                    }
                                    return
                                } catch (_: Throwable) {
                                }
                            }
                            mainFrameFailed = true
                            keepSplashOnScreen = false
                            offlineView.visibility = View.VISIBLE
                        }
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
                            openExternalUri(url)
                            return true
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

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?,
                    ): Boolean {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
                        mainHandler.post {
                            try {
                                val deadView = webView
                                if (deadView === view || view != null) {
                                    (view?.parent as? ViewGroup)?.removeView(view)
                                    view?.destroy()
                                }
                                webPageLoaded = false
                                val fresh = createConfiguredWebView(darkBarColor)
                                webView = fresh
                                if (fresh != null) {
                                    rootContainer.addView(fresh, 0)
                                    fresh.loadUrl(
                                        lastKnownUrl ?: if (usingLocalAssets) localEntryUrl else hostedFallbackUrl,
                                    )
                                } else {
                                    offlineView.visibility = View.VISIBLE
                                }
                            } catch (e: Throwable) {
                                e.printStackTrace()
                                offlineView.visibility = View.VISIBLE
                            }
                        }
                        return true
                    }
                }

                webChromeClient = object : WebChromeClient() {
                    override fun onPermissionRequest(request: PermissionRequest) {
                        runOnUiThread {
                            try {
                                val originHost = request.origin?.host?.lowercase().orEmpty()
                                val isTrustedOrigin = originHost == "on-newair.web.app" ||
                                    originHost.endsWith(".on-newair.web.app") ||
                                    originHost == localAssetHost
                                if (isTrustedOrigin) {
                                    request.grant(request.resources)
                                } else {
                                    handleWebPermissionRequest(request)
                                }
                            } catch (e: Throwable) {
                                e.printStackTrace()
                            }
                        }
                    }

                    override fun onShowFileChooser(
                        webView: WebView?,
                        filePathCallback: ValueCallback<Array<Uri>>?,
                        fileChooserParams: FileChooserParams?,
                    ): Boolean {
                        try {
                            this@MainActivity.filePathCallback?.onReceiveValue(null)
                        } catch (_: Throwable) {
                        }
                        this@MainActivity.filePathCallback = filePathCallback

                        val intent = buildQuickGalleryOrAllFilesChooser(fileChooserParams)
                        return try {
                            fileChooserLauncher.launch(intent)
                            true
                        } catch (_: Throwable) {
                            try {
                                this@MainActivity.filePathCallback?.onReceiveValue(null)
                            } catch (_: Throwable) {
                            }
                            this@MainActivity.filePathCallback = null
                            false
                        }
                    }
                }
            }
        } catch (e: Throwable) {
            e.printStackTrace()
            keepSplashOnScreen = false
            null
        }
    }

    private fun buildOfflineFallbackView(bgColor: Int): LinearLayout {
        val dp = { value: Int -> (value * resources.displayMetrics.density).toInt() }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = View.GONE
            setBackgroundColor(bgColor)
            setPadding(dp(32), dp(32), dp(32), dp(32))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            )

            addView(
                ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.img_on_logo)
                    contentDescription = getString(R.string.app_name)
                    layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply {
                        bottomMargin = dp(20)
                    }
                },
            )

            addView(
                TextView(this@MainActivity).apply {
                    text = "Connexion impossible"
                    setTextColor(Color.WHITE)
                    textSize = 20f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                },
            )

            addView(
                TextView(this@MainActivity).apply {
                    text = "Vérifiez votre connexion Internet puis réessayez."
                    setTextColor(Color.parseColor("#B0B3C2"))
                    textSize = 14f
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = dp(8)
                        bottomMargin = dp(24)
                    }
                },
            )

            addView(
                Button(this@MainActivity).apply {
                    text = "Réessayer"
                    isAllCaps = false
                    setTextColor(Color.WHITE)
                    textSize = 15f
                    typeface = Typeface.DEFAULT_BOLD
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#F43F5E"))
                        cornerRadius = dp(24).toFloat()
                    }
                    setPadding(dp(28), dp(12), dp(28), dp(12))
                    minimumHeight = dp(48)
                    setOnClickListener {
                        mainFrameFailed = false
                        visibility = View.GONE
                        val currentWebView = webView ?: return@setOnClickListener
                        val currentUrl = currentWebView.url?.takeIf { it.isNotBlank() }
                        currentWebView.loadUrl(
                            currentUrl ?: if (usingLocalAssets) localEntryUrl else hostedFallbackUrl,
                        )
                    }
                },
            )
        }
    }

    private fun startNativeDownload(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimetype: String,
        customFileName: String? = null,
    ) {
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            openExternalUri(Uri.parse(url))
            return
        }

        val resolvedName = customFileName?.takeIf { it.isNotBlank() }
            ?: URLUtil.guessFileName(url, contentDisposition, mimetype)

        try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setTitle(resolvedName)
                setDescription("Téléchargement via ON by New Air")
                if (mimetype.isNotBlank()) setMimeType(mimetype)
                if (userAgent.isNotBlank()) addRequestHeader("User-Agent", userAgent)
                CookieManager.getInstance().getCookie(url)?.let { cookie ->
                    addRequestHeader("Cookie", cookie)
                }
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, resolvedName)
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    @Suppress("DEPRECATION")
                    allowScanningByMediaScanner()
                }
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            Toast.makeText(this, "Téléchargement : $resolvedName", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Impossible de télécharger ce fichier.", Toast.LENGTH_SHORT).show()
            openExternalUri(Uri.parse(url))
        }
    }

    private fun downloadAndInstallUpdate(apkUrl: String) {
        val cleanUrl = apkUrl.trim().ifBlank { "https://on-newair.web.app/apk" }
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) return

        try {
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            val request = DownloadManager.Request(Uri.parse(cleanUrl)).apply {
                setTitle("Mise à jour ON")
                setDescription("Téléchargement de la nouvelle version...")
                setMimeType("application/vnd.android.package-archive")
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalFilesDir(
                    applicationContext,
                    Environment.DIRECTORY_DOWNLOADS,
                    "on-update-${System.currentTimeMillis()}.apk",
                )
            }
            val downloadId = dm.enqueue(request)
            Toast.makeText(this, "Téléchargement de la mise à jour...", Toast.LENGTH_SHORT).show()

            // Register a BroadcastReceiver to trigger install when download completes
            val onComplete = object : android.content.BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
                    if (id == downloadId) {
                        try {
                            val query = DownloadManager.Query().setFilterById(downloadId)
                            val cursor = dm.query(query)
                            if (cursor != null && cursor.moveToFirst()) {
                                val uriIdx = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                                if (uriIdx >= 0) {
                                    val uriString = cursor.getString(uriIdx)
                                    if (!uriString.isNullOrBlank()) {
                                        val apkUri = Uri.parse(uriString)
                                        val file = java.io.File(apkUri.path ?: "")
                                        if (file.exists()) {
                                            val fileProviderUri = androidx.core.content.FileProvider.getUriForFile(
                                                context,
                                                "${context.packageName}.fileprovider",
                                                file,
                                            )
                                            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                                                setDataAndType(fileProviderUri, "application/vnd.android.package-archive")
                                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                            }
                                            context.startActivity(installIntent)
                                        }
                                    }
                                }
                                cursor.close()
                            }
                        } catch (e: Throwable) {
                            e.printStackTrace()
                            Toast.makeText(context, "Échec du lancement de l'installateur.", Toast.LENGTH_LONG).show()
                        }
                        try {
                            context.unregisterReceiver(this)
                        } catch (_: Throwable) {
                        }
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(
                    onComplete,
                    android.content.IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                    Context.RECEIVER_EXPORTED,
                )
            } else {
                registerReceiver(
                    onComplete,
                    android.content.IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
                )
            }
        } catch (e: Throwable) {
            e.printStackTrace()
            Toast.makeText(this, "Impossible d'initier la mise à jour.", Toast.LENGTH_SHORT).show()
            openExternalUri(Uri.parse(cleanUrl))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        try {
            captureNotificationDeepLink(intent)
        } catch (e: Throwable) {
            e.printStackTrace()
        }
        try {
            handleIncomingShareIntent(intent)
        } catch (e: Throwable) {
            e.printStackTrace()
        }
        try {
            handleProcessTextIntent(intent)
        } catch (e: Throwable) {
            e.printStackTrace()
        }
    }

    private fun handleProcessTextIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action != Intent.ACTION_PROCESS_TEXT) return
        val text = intent.getStringExtra(Intent.EXTRA_PROCESS_TEXT).orEmpty()
        if (text.isBlank()) return

        val payload = JSONObject().apply {
            put("text", text)
            put("timestamp", System.currentTimeMillis())
        }.toString()

        val quoted = JSONObject.quote(payload)
        val script = "(function(d){window.__ON_PROCESS_TEXT__=d;window.dispatchEvent(new CustomEvent('on-process-text',{detail:d}));})(JSON.parse($quoted));"
        
        if (webPageLoaded) {
            evaluateJsSafely(script)
        } else {
            // Queue until page loads
            scope.launch {
                for (i in 0..30) {
                    if (webPageLoaded) {
                        evaluateJsSafely(script)
                        break
                    }
                    kotlinx.coroutines.delay(200L)
                }
            }
        }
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
            put("moodId", intent?.getStringExtra(OnNotificationHelper.EXTRA_MOOD_ID).orEmpty())
            put("pollId", intent?.getStringExtra(OnNotificationHelper.EXTRA_POLL_ID).orEmpty())
            put("musicTitle", intent?.getStringExtra(OnNotificationHelper.EXTRA_MUSIC_TITLE).orEmpty())
            put("musicArtist", intent?.getStringExtra(OnNotificationHelper.EXTRA_MUSIC_ARTIST).orEmpty())
            put("previewUrl", intent?.getStringExtra(OnNotificationHelper.EXTRA_PREVIEW_URL).orEmpty())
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

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent == null) return
        val action = intent.action ?: return
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) return
        if (intent.getBooleanExtra(EXTRA_SHARE_CONSUMED, false)) return
        intent.putExtra(EXTRA_SHARE_CONSUMED, true)

        val mimeType = intent.type.orEmpty().ifBlank { "*/*" }
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
        val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()

        val uris = LinkedHashSet<Uri>()
        if (action == Intent.ACTION_SEND) {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let {
                uris += it
            }
        } else {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { list ->
                uris.addAll(list)
            }
        }
        val clipData = intent.clipData
        if (clipData != null) {
            for (i in 0 until clipData.itemCount) {
                clipData.getItemAt(i).uri?.let { uris += it }
            }
        }

        if (subject.isBlank() && text.isBlank() && uris.isEmpty()) return

        scope.launch {
            val filesArray = withContext(Dispatchers.IO) {
                JSONArray().apply {
                    uris.forEach { uri ->
                        put(MediaGalleryHelper.buildSharedFileJson(applicationContext, uri, mimeType))
                    }
                }
            }
            val payload = JSONObject().apply {
                put("action", action)
                put("mimeType", mimeType)
                put("subject", subject)
                put("text", text)
                put("files", filesArray)
                put("timestamp", System.currentTimeMillis())
            }.toString()

            pendingShareJson = payload
            if (webPageLoaded) {
                flushPendingShare()
            }
        }
    }

    private fun flushPendingShare() {
        val json = pendingShareJson ?: return
        pendingShareJson = null
        val quoted = JSONObject.quote(json)
        evaluateJsSafely(
            "(function(d){window.__ON_PENDING_SHARE__=d;window.dispatchEvent(new CustomEvent('on-native-share',{detail:d}));})(JSON.parse($quoted));",
        )
    }

    private fun extractUrisFromIntentData(data: Intent): List<Uri> {
        val uris = LinkedHashSet<Uri>()
        val clipData = data.clipData
        if (clipData != null && clipData.itemCount > 0) {
            for (i in 0 until clipData.itemCount) {
                clipData.getItemAt(i).uri?.let { uris += it }
            }
        }
        data.data?.let { uris += it }
        return uris.toList()
    }

    private fun evaluateJsSafely(script: String) {
        val currentWebView = webView ?: return
        currentWebView.post {
            try {
                currentWebView.evaluateJavascript(script, null)
            } catch (_: Throwable) {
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
            try {
                request.grant(request.resources)
            } catch (_: Throwable) {
            }
        } else {
            try {
                pendingWebPermissionRequest?.deny()
            } catch (_: Throwable) {
            }
            pendingWebPermissionRequest = request
            try {
                mediaPermissionLauncher.launch(needed.toTypedArray())
            } catch (_: Throwable) {
                pendingWebPermissionRequest = null
            }
        }
    }

    private fun buildQuickGalleryOrAllFilesChooser(params: WebChromeClient.FileChooserParams?): Intent {
        val mimeTypes = extractRequestedMimeTypes(params)
        val allowMultiple = params?.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE

        val wantsOnlyNonVisualDocs = mimeTypes.isNotEmpty() && mimeTypes.none {
            it == "*/*" || it.startsWith("image/") || it.startsWith("video/")
        }

        val allFilesIntent = buildFilePickerIntent(mimeTypes, allowMultiple)
        if (wantsOnlyNonVisualDocs) {
            return allFilesIntent
        }

        val wantsImages = mimeTypes.isEmpty() || mimeTypes.any { it == "*/*" || it.startsWith("image/") }
        val wantsVideos = mimeTypes.isEmpty() || mimeTypes.any { it == "*/*" || it.startsWith("video/") }

        val galleryIntent = Intent(Intent.ACTION_PICK).apply {
            when {
                wantsImages && !wantsVideos ->
                    setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
                wantsVideos && !wantsImages ->
                    setDataAndType(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, "video/*")
                else -> {
                    setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*")
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
                }
            }
            if (allowMultiple) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }

        val hasGalleryHandler = packageManager.queryIntentActivities(galleryIntent, 0).isNotEmpty()
        if (!hasGalleryHandler) {
            return allFilesIntent
        }

        val labeledAllFiles: Intent = try {
            val resolved = packageManager.resolveActivity(allFilesIntent, 0)
            if (resolved != null) {
                val explicit = Intent(allFilesIntent).apply {
                    setClassName(resolved.activityInfo.packageName, resolved.activityInfo.name)
                }
                LabeledIntent(
                    explicit,
                    resolved.activityInfo.packageName,
                    "Plus / Explorer tous les fichiers 📁",
                    resolved.iconResource,
                )
            } else {
                allFilesIntent
            }
        } catch (_: Throwable) {
            allFilesIntent
        }

        return Intent.createChooser(galleryIntent, "Galerie ou Plus 📁").apply {
            putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(labeledAllFiles))
        }
    }

    private fun extractRequestedMimeTypes(params: WebChromeClient.FileChooserParams?): List<String> {
        val rawTypes = params?.acceptTypes
            ?.filter { it.isNotBlank() }
            ?.flatMap { it.split(",") }
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()

        return rawTypes.mapNotNull { token ->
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
    }

    private fun buildFilePickerIntent(
        mimeTypes: List<String>,
        allowMultiple: Boolean,
    ): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = if (mimeTypes.size == 1) mimeTypes.first() else "*/*"
            if (mimeTypes.size > 1) {
                putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes.toTypedArray())
            }
            if (allowMultiple) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }
    }

    private fun requestStartupPermissionsIfNeeded() {
        val toRequest = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !isPermissionGranted(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            toRequest += Manifest.permission.POST_NOTIFICATIONS
        }
        if (!isPermissionGranted(Manifest.permission.RECORD_AUDIO)) {
            toRequest += Manifest.permission.RECORD_AUDIO
        }

        if (toRequest.isNotEmpty()) {
            startupPermissionsLauncher.launch(toRequest.toTypedArray())
        }
    }

    private fun isNetworkAvailable(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        } catch (_: Throwable) {
            true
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
        // Store only the lightweight URL string (never full WebView.saveState which can trigger TransactionTooLargeException)
        val urlToKeep = webView?.url?.takeIf { it.startsWith("https://") } ?: lastKnownUrl
        if (!urlToKeep.isNullOrBlank()) {
            outState.putString("last_url", urlToKeep)
        }
    }

    override fun onResume() {
        super.onResume()
        activeInstance = WeakReference(this)
        try {
            webView?.onResume()
        } catch (_: Throwable) {
        }
    }

    override fun onPause() {
        try {
            webView?.onPause()
        } catch (_: Throwable) {
        }
        super.onPause()
    }

    override fun onDestroy() {
        scope.cancel()
        if (activeInstance?.get() === this) {
            activeInstance = null
        }
        try {
            pendingWebPermissionRequest?.deny()
        } catch (_: Throwable) {
        }
        pendingWebPermissionRequest = null
        try {
            filePathCallback?.onReceiveValue(null)
        } catch (_: Throwable) {
        }
        filePathCallback = null
        webView?.let { currentWebView ->
            try {
                currentWebView.stopLoading()
                currentWebView.webChromeClient = null
                (currentWebView.parent as? ViewGroup)?.removeView(currentWebView)
                currentWebView.destroy()
            } catch (_: Throwable) {
            }
        }
        webView = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_SHARE_CONSUMED = "on_share_consumed"
        private val mainHandler = Handler(Looper.getMainLooper())
        @Volatile
        private var activeInstance: WeakReference<MainActivity>? = null

        fun requestMediaGalleryPermission() {
            mainHandler.post {
                val act = activeInstance?.get() ?: return@post
                try {
                    act.mediaGalleryPermissionLauncher.launch(MediaGalleryHelper.requiredMediaPermissions())
                } catch (e: Throwable) {
                    e.printStackTrace()
                }
            }
        }

        fun launchSystemFilePicker() {
            mainHandler.post {
                val act = activeInstance?.get() ?: return@post
                try {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                    act.systemFilePickerLauncher.launch(intent)
                } catch (e: Throwable) {
                    e.printStackTrace()
                }
            }
        }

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

        fun enqueueDownload(url: String, fileName: String, mimeType: String) {
            mainHandler.post {
                val act = activeInstance?.get() ?: return@post
                val ua = act.webView?.settings?.userAgentString.orEmpty()
                act.startNativeDownload(
                    url = url,
                    userAgent = ua,
                    contentDisposition = "",
                    mimetype = mimeType,
                    customFileName = fileName.ifBlank { null },
                )
            }
        }

        fun triggerUpdateDownload(apkUrl: String) {
            mainHandler.post {
                val act = activeInstance?.get() ?: return@post
                act.downloadAndInstallUpdate(apkUrl)
            }
        }
    }
}
