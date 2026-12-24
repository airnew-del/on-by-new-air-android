package com.example

import com.example.notifications.OnNotificationHelper
import com.example.notifications.OnPushPayload
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import org.json.JSONObject

class OnFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        OnNotificationHelper.saveBridgeSession(applicationContext, fcmToken = token)
        MainActivity.dispatchFcmToken(token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val dataJson = JSONObject()
        message.data.forEach { (k, v) -> dataJson.put(k, v) }

        val payload = OnPushPayload.fromSources(
            title = message.notification?.title,
            body = message.notification?.body,
            data = dataJson,
        )
        OnNotificationHelper.showWhatsAppStyleNotification(applicationContext, payload)
    }
}
