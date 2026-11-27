# Preserve Rust JNI bridge & callbacks
-keep class com.zerofoundry.zeroconverter.bridge.** { *; }
-keepclassmembers class * {
    void onJobEvent(java.lang.String);
}
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Preserve FFmpegKit Full LGPL JNI & callback surface
-keep class com.arthenica.ffmpegkit.** { *; }
-keep interface com.arthenica.ffmpegkit.** { *; }
-dontwarn com.arthenica.ffmpegkit.**

# Preserve Jetpack Media3 Transformer codecs, effects, and listeners
-keep class androidx.media3.transformer.** { *; }
-keep class androidx.media3.effect.** { *; }
-keep class androidx.media3.common.** { *; }
-dontwarn androidx.media3.transformer.**
-dontwarn androidx.media3.effect.**

# Preserve update models & WorkManager worker
-keep class com.zerofoundry.zeroconverter.update.ReleaseInfo { *; }
-keep class com.zerofoundry.zeroconverter.update.UpdateCheckState** { *; }
-keep class com.zerofoundry.zeroconverter.update.UpdateCheckWorker { *; }

# Preserve foreground service & data models
-keep class com.zerofoundry.zeroconverter.service.** { *; }
-keep class com.zerofoundry.zeroconverter.data.** { *; }

# Useful attributes for crash stack traces and Kotlin/JNI interop
-keepattributes Signature,InnerClasses,EnclosingMethod,SourceFile,LineNumberTable
