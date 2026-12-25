# App notification extensions, receivers, services & WebView bridge
-keep class com.example.OnApplication { *; }
-keep class com.example.OnNotificationExtension { *; }
-keep class com.example.NotificationActionReceiver { *; }
-keep class com.example.OnFirebaseMessagingService { *; }
-keep class com.example.notifications.OnPushPayload { *; }
-keepclassmembers class com.example.AndroidBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface, *Annotation*, Signature, EnclosingMethod, InnerClasses

# OneSignal Android SDK v5 reflection & notification handlers
-keep class com.onesignal.** { *; }
-dontwarn com.onesignal.**

# Firebase Messaging
-keep class com.google.firebase.messaging.** { *; }
-keep class com.google.firebase.iid.** { *; }
-dontwarn com.google.firebase.**

# WebView / AndroidX WebKit / SplashScreen
-keep class androidx.webkit.** { *; }
-keep class androidx.core.splashscreen.** { *; }
