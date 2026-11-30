# Keep JavaScript bridge methods exposed to Android WebView.
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep Retrofit/OkHttp-visible annotations and generic signatures used by networking.
-keepattributes Signature,*Annotation*,InnerClasses,EnclosingMethod
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
