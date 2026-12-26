# Keep all app classes, receivers, services, notification helpers & WebView JS bridge
-keep class com.example.** { *; }
-keepclassmembers class com.example.AndroidBridge {
    @android.webkit.JavascriptInterface <methods>;
}
-keepattributes JavascriptInterface, *Annotation*, Signature, EnclosingMethod, InnerClasses, SourceFile, LineNumberTable

# OneSignal Android SDK v5 reflection, Gson & notification handlers
-keep class com.onesignal.** { *; }
-keep class com.google.gson.** { *; }
-dontwarn com.onesignal.**

# Firebase Messaging & Core
-keep class com.google.firebase.** { *; }
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.firebase.**

# Kotlin Coroutines & Serialization
-keep class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

# WebView / AndroidX WebKit / SplashScreen
-keep class androidx.webkit.** { *; }
-keep class androidx.core.splashscreen.** { *; }
