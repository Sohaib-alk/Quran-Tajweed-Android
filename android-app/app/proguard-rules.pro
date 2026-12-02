-keep class com.qurantajweed.app.** { *; }
-keep class ai.onnxruntime.** { *; }
-keepattributes *Annotation*
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-dontwarn kotlin.**
-dontwarn kotlinx.**
