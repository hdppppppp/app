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

# Nimbus 10.11.1 的可选 XC20P 分支引用 Tink。请求只生成 A256GCM，响应在解密前也限定
# A256GCM。若以后允许 XC20P，须先引入对应实现并移除此条，不能放宽到整个密码包。
-dontwarn com.google.crypto.tink.subtle.XChaCha20Poly1305
