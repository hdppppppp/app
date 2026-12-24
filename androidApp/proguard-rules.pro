-keepattributes *Annotation*
-keepattributes Signature
-keepattributes InnerClasses

-keep class com.tencent.kuikly.** { *; }

# 热修复以类名 / 方法名匹配 data 与 update 方法，XopProtector 的 canary 也按 auth / ApiClient 选择目标。
-keep class com.tideengine.mobile.data.** { *; }
-keep class com.tideengine.mobile.update.** { *; }
-keep class com.tideengine.mobile.auth.** { *; }
-keep class com.tideengine.mobile.api.ApiClient { *; }
-keep class com.tideengine.mobile.api.ApiException { *; }

# JNI 查找依赖完整包名与成员名，绑定规则来自 shared AAR，并在宿主再明确保留。
-keep class com.tideengine.mobile.api.NoiseNative { *; }

# WebView 通过 JavaScript 名称调用桥接方法，保留其公开入口。
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

-dontwarn com.tencent.kuikly.**
