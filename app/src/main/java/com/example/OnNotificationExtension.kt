package com.example

import androidx.annotation.Keep
import com.example.notifications.OnNotificationHelper
import com.example.notifications.OnPushPayload
import com.onesignal.notifications.INotificationReceivedEvent
import com.onesignal.notifications.INotificationServiceExtension

@Keep
class OnNotificationExtension : INotificationServiceExtension {

    override fun onNotificationReceived(event: INotificationReceivedEvent) {
        val notification = event.notification
        val payload = OnPushPayload.fromSources(
            title = notification.title,
            body = notification.body,
            data = notification.additionalData,
        )

        // Suppress default plain OneSignal banner so our WhatsApp-style MessagingStyle renders
        event.preventDefault()

        val context = event.context
        OnNotificationHelper.showWhatsAppStyleNotification(context, payload)
    }
}
