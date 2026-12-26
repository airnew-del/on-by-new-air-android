package com.example

import android.app.Application
import android.content.Context
import android.os.Looper
import android.util.Log
import com.example.notifications.OnNotificationHelper
import com.example.notifications.OneSignalManager
import com.google.firebase.FirebaseApp

class OnApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        installSafeCrashHandler()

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

    private fun installSafeCrashHandler() {
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            val trace = try {
                Log.getStackTraceString(throwable)
            } catch (_: Throwable) {
                throwable.toString()
            }
            try {
                getSharedPreferences("on_android_bridge_store", Context.MODE_PRIVATE)
                    .edit()
                    .putString("last_crash_log", trace.take(4000))
                    .apply()
            } catch (_: Throwable) {
                // Ignore prefs failure during crash handling
            }

            val isMainThread = thread == Looper.getMainLooper().thread
            val isOptionalPushSdkBackgroundFailure = !isMainThread &&
                throwable is Exception &&
                (trace.contains("com.onesignal.") ||
                    trace.contains("com.google.firebase.") ||
                    trace.contains("androidx.work."))

            if (isOptionalPushSdkBackgroundFailure) {
                Log.e("OnApplication", "Suppressed non-fatal background push SDK exception", throwable)
                return@setDefaultUncaughtExceptionHandler
            }

            previousHandler?.uncaughtException(thread, throwable)
        }
    }

    companion object {
        const val ONESIGNAL_APP_ID = OneSignalManager.APP_ID
    }
}
