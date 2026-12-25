# ==============================================================================
# UniFFI + JNA (native Rust FFI bridge)
# ==============================================================================
-keep class uniffi.** { *; }
-keep interface uniffi.** { *; }
-keepclassmembers class uniffi.** { *; }

-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }
-keepnames class * implements com.sun.jna.Library
-keepclassmembers class * implements com.sun.jna.Library {
    public *;
}

-dontwarn com.sun.jna.**
-dontwarn java.awt.**
-dontwarn java.beans.**

# ==============================================================================
# Kotlin Coroutines
# ==============================================================================
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-dontwarn kotlinx.coroutines.**

# ==============================================================================
# Media3 / ExoPlayer (keep reflection-loaded DataSource / renderers safely)
# ==============================================================================
-keep class androidx.media3.datasource.** { *; }
-keep class androidx.media3.exoplayer.** { *; }
-keep class androidx.media3.ui.** { *; }
-keep class com.mxxjid.telegramdrive.feature.player.TelegramMediaDataSource { *; }
-dontwarn androidx.media3.**

# ==============================================================================
# AndroidX Biometric
# ==============================================================================
-keep class androidx.biometric.** { *; }
-dontwarn androidx.biometric.**

# ==============================================================================
# Keep stack trace line numbers for crash diagnostics
# ==============================================================================
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
