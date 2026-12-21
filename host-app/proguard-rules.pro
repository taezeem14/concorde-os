# ConcordeOS Host Hypervisor ProGuard / R8 rules

# Kotlin Serialization
-keepattributes *Annotation*, InnerClasses, Signature
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class com.concorde.os.protocol.**$$serializer { *; }
-keepclassmembers class com.concorde.os.protocol.** {
    *** Companion;
}
-keepclasseswithmembers class com.concorde.os.protocol.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room entities, DAOs, and generated database implementation
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-keep class com.concorde.os.host.data.** { *; }
-dontwarn androidx.room.paging.**

# Native JNI bridges (ConcordeOS + Wayondroid)
-keep class com.concorde.os.engine.ConcordeNativeBridge { *; }
-keep class com.concorde.os.engine.WayondroidNativeBridge { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Zstd JNI native callbacks
-keep class com.github.luben.zstd.** { *; }
-dontwarn com.github.luben.zstd.**

# BouncyCastle Argon2 / crypto providers
-keep class org.bouncycastle.crypto.** { *; }
-dontwarn org.bouncycastle.**

# Commons Compress & XZ codecs
-keep class org.tukaani.xz.** { *; }
-dontwarn org.apache.commons.compress.**
-dontwarn com.github.luben.**
-dontwarn org.tukaani.xz.**
-dontwarn org.brotli.dec.**
-dontwarn javax.naming.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
