# ScaleMind AI — R8 / ProGuard keep rules for release builds

# Keep Room entities & generated implementations
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }

# Keep ESP32 protocol codec & domain models used across modules
-keep class com.scalemind.core.scalelink.protocol.** { *; }

# OkHttp & Conscrypt TLS
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-keep class org.conscrypt.** { *; }

# LiteRT / TensorFlow Lite runtime (16 KB aligned)
-keep class com.google.ai.edge.litert.** { *; }
-dontwarn com.google.ai.edge.litert.**
-keep class org.tensorflow.lite.** { *; }
-dontwarn org.tensorflow.lite.**

# CameraX
-keep class androidx.camera.** { *; }

# org.json
-keep class org.json.** { *; }
-dontwarn org.json.**

# Compile-time ErrorProne annotations referenced by Google Tink (security-crypto)
-dontwarn com.google.errorprone.annotations.**

# Strip verbose/debug logs in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
