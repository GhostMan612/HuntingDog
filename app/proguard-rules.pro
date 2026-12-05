# Hunting Dog release rules: keep reflection/JNI bridges intact while R8 shrinks the rest.

-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations

# Room: generated implementations and annotated members are reached reflectively.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class * implements androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao class * { *; }
-keepclassmembers class * { @androidx.room.* <methods>; @androidx.room.* <fields>; }
-dontwarn androidx.room.**

# SQLCipher: JNI class and native method names are part of the native contract.
-keep class net.zetetic.database.** { *; }
-keepclasseswithmembernames class * { native <methods>; }
-dontwarn net.zetetic.**

# kotlinx.serialization: serializers are resolved via generated Companion lookup.
-if @kotlinx.serialization.Serializable class * { *; }
-keep @kotlinx.serialization.Serializable class * { *; }
-keepclassmembers class * { @kotlinx.serialization.Serializable <fields>; }
-if @kotlinx.serialization.Serializable class * { *; }
-keepclassmembers class *$$Companion { *; }
-dontwarn kotlinx.serialization.**

# BouncyCastle lightweight Ed25519/X25519 API used directly by the mesh codec.
-keep class org.bouncycastle.crypto.** { *; }
-dontwarn org.bouncycastle.**

# MapLibre Native Android: style/model classes cross the JNI boundary.
-keep class org.maplibre.android.MapLibre { *; }
-keep class org.maplibre.android.maps.** { *; }
-keep class org.maplibre.android.style.** { *; }
-keep class org.maplibre.android.storage.** { *; }
-keep class org.maplibre.android.geometry.** { *; }
-keep class org.maplibre.android.camera.** { *; }
-keep class org.maplibre.android.snapshotter.** { *; }
-dontwarn org.maplibre.**

# Native llama.cpp JNI bridge: entry points are resolved by name at runtime.
-keep class com.huntingdog.core.ai.NativeLlamaJni { native <methods>; }
-keep class com.huntingdog.core.ai.NativeReply { *; }

# Kotlin metadata and the generated build identity.
-keep class kotlin.Metadata { *; }
-keep class com.huntingdog.BuildConfig { *; }
-dontwarn kotlin.**
