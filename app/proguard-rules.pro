# Keep annotations, signatures, and inner classes for kotlinx.serialization
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations, AnnotationDefault

# Targeted kotlinx.serialization rules for Relay @Serializable types (no blanket package wildcards)
-keep,includedescriptorclasses class com.relay.automation.model.**$$serializer { *; }
-keepclassmembers class com.relay.automation.model.** {
    *** Companion;
}
-keepclasseswithmembers class com.relay.automation.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.relay.automation.data.**$$serializer { *; }
-keepclassmembers class com.relay.automation.data.RelayEncryptedEnvelope {
    *** Companion;
}

# Optional dependency warnings (Shizuku & ML Kit ship their own consumer keep rules)
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
