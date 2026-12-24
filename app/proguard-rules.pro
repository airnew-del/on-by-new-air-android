-keep class com.example.OnNotificationExtension { *; }
-keep class com.example.NotificationActionReceiver { *; }
-keep class com.example.OnFirebaseMessagingService { *; }
-keepclassmembers class com.example.AndroidBridge {
    @android.webkit.JavascriptInterface <methods>;
}
