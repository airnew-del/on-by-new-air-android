package com.example

import android.content.Context
import android.webkit.JavascriptInterface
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

                val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 5000
                    readTimeout = 5000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                    writer.write(raw)
                    writer.flush()
                }
                conn.responseCode
                conn.disconnect()
            } catch (_: Exception) {
                // Async background relay errors must never impact WebView responsiveness
            }
        }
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
        } catch (_: Exception) {
            // Firebase Messaging not configured yet (missing google-services.json)
        }
    }
}
