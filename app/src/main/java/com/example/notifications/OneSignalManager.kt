package com.example.notifications

import android.content.Context
import android.util.Log
import com.example.BuildConfig
import com.example.MainActivity
import com.onesignal.OneSignal
import com.onesignal.debug.LogLevel
import com.onesignal.user.subscriptions.IPushSubscriptionObserver
import com.onesignal.user.subscriptions.PushSubscriptionChangedState

/**
 * Centralized wrapper isolating all direct OneSignal Android SDK v5 calls.
 */
object OneSignalManager {

    const val APP_ID = "b5164b32-a5f4-4154-8c2b-32641e2d0361"
    private const val TAG = "OneSignalManager"

    @Volatile
    private var initialized = false

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var registeredSubscriptionId: String = ""

    // Strongly retained at singleton/Application scope because OneSignal holds observers weakly.
    private val subscriptionObserver = object : IPushSubscriptionObserver {
        override fun onPushSubscriptionChange(state: PushSubscriptionChangedState) {
            handleSubscriptionId(state.current.id)
        }
    }

    fun initialize(context: Context) {
        if (initialized) return
        try {
            val safeContext = context.applicationContext
            appContext = safeContext

            OneSignal.Debug.logLevel = if (BuildConfig.DEBUG) LogLevel.VERBOSE else LogLevel.NONE
            OneSignal.initWithContext(safeContext, APP_ID)
            initialized = true

            // Register observer and evaluate the current ID immediately in case it was already assigned.
            OneSignal.User.pushSubscription.addObserver(subscriptionObserver)
            handleSubscriptionId(OneSignal.User.pushSubscription.id)
        } catch (e: Throwable) {
            e.printStackTrace()
            Log.e(TAG, "OneSignal initialization failed safely: ${e.message}")
        }
    }

    private fun handleSubscriptionId(rawId: String?) {
        try {
            val candidate = rawId.orEmpty().trim()
            if (candidate.isEmpty() || candidate.startsWith("local-")) return

            val isNewRegistration = candidate != registeredSubscriptionId
            registeredSubscriptionId = candidate
            appContext?.let { ctx ->
                OnNotificationHelper.saveBridgeSession(ctx, oneSignalSubId = candidate)
            }
            if (isNewRegistration) {
                Log.i(TAG, "OneSignal device registered with subscription ID: $candidate")
                MainActivity.dispatchOneSignalSubscriptionId(candidate)
            }
        } catch (e: Throwable) {
            e.printStackTrace()
        }
    }

    fun login(uid: String) {
        val cleanUid = uid.trim()
        if (cleanUid.isEmpty()) return
        try {
            OneSignal.login(cleanUid)
        } catch (e: Throwable) {
            e.printStackTrace()
            Log.w(TAG, "OneSignal.login deferred: ${e.message}")
        }
    }

    fun logout() {
        try {
            OneSignal.logout()
        } catch (e: Throwable) {
            e.printStackTrace()
            Log.w(TAG, "OneSignal.logout skipped: ${e.message}")
        }
    }

    suspend fun requestNotificationPermission(fallbackToSettings: Boolean): Boolean {
        return try {
            OneSignal.Notifications.requestPermission(fallbackToSettings)
        } catch (e: Throwable) {
            e.printStackTrace()
            Log.w(TAG, "OneSignal permission request skipped: ${e.message}")
            false
        }
    }

    fun addTag(key: String, value: String) {
        try {
            OneSignal.User.addTag(key, value)
        } catch (e: Throwable) {
            e.printStackTrace()
            Log.w(TAG, "OneSignal addTag skipped: ${e.message}")
        }
    }

    fun removeTag(key: String) {
        try {
            OneSignal.User.removeTag(key)
        } catch (e: Throwable) {
            e.printStackTrace()
            Log.w(TAG, "OneSignal removeTag skipped: ${e.message}")
        }
    }

    fun getPushSubscriptionId(): String {
        val current = try {
            OneSignal.User.pushSubscription.id.orEmpty().trim()
        } catch (e: Throwable) {
            e.printStackTrace()
            ""
        }
        return when {
            current.isNotEmpty() && !current.startsWith("local-") -> current
            else -> registeredSubscriptionId
        }
    }

    fun isDeviceRegistered(): Boolean = getPushSubscriptionId().isNotEmpty()
}
