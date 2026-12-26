package com.example

import android.app.Application
import com.example.notifications.OnNotificationHelper
import com.example.notifications.OneSignalManager
import com.google.firebase.FirebaseApp

class OnApplication : Application() {

    override fun onCreate() {
        super.onCreate()

        // Initialize Firebase only if configured (never crash when google-services.json is absent)
        try {
            if (FirebaseApp.getApps(this).isEmpty()) {
                FirebaseApp.initializeApp(this)
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        }

        // Create high-priority WhatsApp-style notification channel immediately on cold start
        try {
            OnNotificationHelper.ensureNotificationChannel(this)
        } catch (e: Throwable) {
            e.printStackTrace()
        }

        // Initialize OneSignal v5 centrally with retained IPushSubscriptionObserver
        try {
            OneSignalManager.initialize(this)
        } catch (e: Throwable) {
            e.printStackTrace()
        }
    }

    companion object {
        const val ONESIGNAL_APP_ID = OneSignalManager.APP_ID
    }
}
