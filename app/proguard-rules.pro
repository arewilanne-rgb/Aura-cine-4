# ProGuard / R8 rules for Aura Ciné 4

# Preserve line numbers in stack traces
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Preserve WebView JavaScript bridge methods and annotations
-keepattributes *Annotation*,JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.example.browser.AuraBridge {
    @android.webkit.JavascriptInterface <methods>;
}

# Preserve DSP & Settings data models
-keep class com.example.data.** { *; }
-keep class com.example.player.dsp.TelemetrySnapshot { *; }
