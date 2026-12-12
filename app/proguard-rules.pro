# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.

# Keep JNI methods (essential for OpenVPN/WireGuard/Mozilla Go/hev-socks5-tunnel native libs)
-keep class com.mlmvpn.scanner.openvpn.OpenVpnNative { *; }
-keep class go.** { *; }
-keep class mobile.** { *; }
-keep class com.arman.firefoxvpn.Tun2Socks { *; }
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep Coroutines
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepnames class kotlinx.coroutines.android.AndroidExceptionPreHandler {}
-keepnames class kotlinx.coroutines.android.AndroidDispatcherFactory {}

# Kotlin
-keep class kotlin.Metadata { *; }

# Security Crypto
-keep class androidx.security.crypto.** { *; }

# General Data classes
-keep @androidx.annotation.Keep class * { *; }
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}

# Androidx Lifecycle
-keep class androidx.lifecycle.** { *; }

# Optimize without breaking the logic
-optimizationpasses 5
-dontusemixedcaseclassnames
-dontskipnonpubliclibraryclasses
-dontpreverify
-verbose

# Strip Logs to prevent data leakage in Release
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int i(...);
    public static int w(...);
    public static int d(...);
    public static int e(...);
}
