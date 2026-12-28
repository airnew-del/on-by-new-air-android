package com.example

import android.content.Context
import android.content.Intent
import android.webkit.JavascriptInterface
import com.example.media.MediaGalleryHelper
import com.example.notifications.OnNotificationHelper
import com.example.notifications.OneSignalManager
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class AndroidBridge(
    private val context: Context,
) {
    private val executor = Executors.newSingleThreadExecutor()

    @JavascriptInterface
    fun loginUser(uid: String) {
        val cleanUid = uid.trim()
        if (cleanUid.isEmpty()) return

        OnNotificationHelper.saveBridgeSession(context, uid = cleanUid)
        OneSignalManager.login(cleanUid)

        // Safely fetch FCM token when Firebase is initialized with google-services.json
        fetchAndPersistFcmToken()
    }

    @JavascriptInterface
    fun logoutUser() {
        OnNotificationHelper.clearBridgeSession(context)
        OneSignalManager.logout()
    }

    @JavascriptInterface
    fun getOneSignalSubscriptionId(): String = OneSignalManager.getPushSubscriptionId()

    @JavascriptInterface
    fun getAppVersionName(): String = BuildConfig.VERSION_NAME

    @JavascriptInterface
    fun getAppVersionCode(): Int = BuildConfig.VERSION_CODE

    @JavascriptInterface
    fun getLastCrashLog(): String = OnNotificationHelper.getBridgeString(context, "last_crash_log")

    @JavascriptInterface
    fun setRelayConfig(relayUrl: String, projectId: String, idToken: String) {
        val safeRelay = relayUrl.trim().takeIf { it.startsWith("https://") } ?: ""
        OnNotificationHelper.saveBridgeSession(
            context = context,
            relayUrl = safeRelay,
            projectId = projectId.trim(),
            idToken = idToken.trim(),
        )
    }

    @JavascriptInterface
    fun getFcmToken(): String = OnNotificationHelper.getBridgeString(context, "fcm_token")

    @JavascriptInterface
    fun triggerPushRelay(jsonPayload: String) {
        val raw = jsonPayload.trim()
        if (raw.isEmpty()) return

        executor.execute {
            try {
                val obj = JSONObject(raw)
                val targetUrl = obj.optString("relayUrl")
                    .ifBlank { OnNotificationHelper.getBridgeString(context, "relay_url") }
                    .ifBlank { OnNotificationHelper.SUPABASE_PUSH_URL }
                    .trim()
                if (!targetUrl.startsWith("https://")) return@execute

                if (obj.optString("senderAvatar").isBlank()) {
                    val fallbackAvatar = obj.optString("imageUrl")
                        .ifBlank { obj.optString("avatarUrl") }
                        .ifBlank { OnNotificationHelper.DEFAULT_AVATAR_URL }
                    obj.put("senderAvatar", fallbackAvatar)
                }

                val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 5000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(obj.toString())
                    writer.flush()
                }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {
                // Async background relay errors must never impact WebView responsiveness
            }
        }
    }

    @JavascriptInterface
    fun shareContent(title: String, text: String, url: String) {
        val parts = listOf(text.trim(), url.trim()).filter { it.isNotEmpty() }
        if (parts.isEmpty()) return
        val shareText = parts.joinToString("\n")
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            if (title.isNotBlank()) putExtra(Intent.EXTRA_SUBJECT, title.trim())
            putExtra(Intent.EXTRA_TEXT, shareText)
        }
        val chooser = Intent.createChooser(sendIntent, title.ifBlank { "Partager via" }).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(chooser)
        } catch (_: Exception) {
            // No share target available
        }
    }

    @JavascriptInterface
    fun downloadFile(url: String, fileName: String, mimeType: String) {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) return
        MainActivity.enqueueDownload(cleanUrl, fileName.trim(), mimeType.trim())
    }

    @JavascriptInterface
    fun getDeviceMedia(limit: Int, offset: Int): String {
        return try {
            if (!MediaGalleryHelper.hasMediaPermission(context)) {
                MainActivity.requestMediaGalleryPermission()
                "[]"
            } else {
                MediaGalleryHelper.queryDeviceMediaJson(context, limit, offset)
            }
        } catch (e: Throwable) {
            e.printStackTrace()
            "[]"
        }
    }

    @JavascriptInterface
    fun getMediaFileBase64(uriString: String): String {
        return try {
            MediaGalleryHelper.readUriAsDataUrl(context, uriString)
        } catch (e: Throwable) {
            e.printStackTrace()
            ""
        }
    }

    @JavascriptInterface
    fun openSystemFilePicker() {
        MainActivity.launchSystemFilePicker()
    }

    @JavascriptInterface
    fun downloadAndInstallUpdate(apkUrl: String) {
        MainActivity.triggerUpdateDownload(apkUrl)
    }

    private fun fetchAndPersistFcmToken() {
        try {
            if (FirebaseApp.getApps(context).isEmpty()) return
            FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                if (!token.isNullOrBlank()) {
                    OnNotificationHelper.saveBridgeSession(context, fcmToken = token)
                    MainActivity.dispatchFcmToken(token)
                }
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        }
    }
}
