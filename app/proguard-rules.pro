# Keep annotations, signatures, and inner classes for serialization & reflection
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# Relay data models & kotlinx.serialization
-keep class com.relay.automation.model.** { *; }
-keepattributes RuntimeVisibleAnnotations, AnnotationDefault
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.relay.automation.model.**$$serializer { *; }
-keepclassmembers class com.relay.automation.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.relay.automation.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# OkHttp & Okio
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Mozilla Rhino JS engine
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn org.mozilla.classfile.**

# Shizuku Binder IPC
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.server.** { *; }
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**

# ML Kit Text Recognition (OCR)
-keep class com.google.mlkit.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**

# CloudSyncManager encrypted envelope kotlinx.serialization
-keep class com.relay.automation.data.RelayEncryptedEnvelope** { *; }
-keep,includedescriptorclasses class com.relay.automation.data.**$$serializer { *; }
-keepclassmembers class com.relay.automation.data.RelayEncryptedEnvelope {
    *** Companion;
}
