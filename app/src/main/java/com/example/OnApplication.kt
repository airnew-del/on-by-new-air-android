package com.example

import android.app.Application
import com.example.notifications.OnNotificationHelper
import com.example.notifications.OneSignalManager

class OnApplication : Application() {

    override fun onCreate() {
        super.onCreate()

        // Create high-priority WhatsApp-style notification channel immediately on cold start
        OnNotificationHelper.ensureNotificationChannel(this)

        // Initialize OneSignal v5 centrally with retained IPushSubscriptionObserver
        OneSignalManager.initialize(this)
    }

    companion object {
        const val ONESIGNAL_APP_ID = OneSignalManager.APP_ID
    }
}
