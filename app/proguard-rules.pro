# 默认保持不混淆（release 也关掉了 minify）。
# 若之后要打开 R8，这里已经放好必需的 keep 规则。

# --- QuickJS 反射绑定（define<T>() 走反射）---
-keep class com.dokar.quickjs.binding.** { *; }
-keep class com.dokar.quickjs.** { *; }

# --- kotlinx.serialization ---
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.**
-keepclassmembers class **$$serializer { *; }
-keepclassmembers class app.boss.musicplayer.model.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.boss.musicplayer.**$$serializer { *; }

# --- OkHttp / Media3 常见提示 ---
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
