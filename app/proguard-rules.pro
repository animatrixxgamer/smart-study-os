# Smart Study OS — R8 configuration for release minification.
#
# Most AndroidX / Compose / Hilt / Room / Play Billing / ads artifacts ship their own
# consumer rules. Only rules for libraries that do NOT ship consumer rules live here.
# Verify against the official docs whenever one of these libraries is upgraded.

# ---- Kotlin / reflection metadata -----------------------------------------------------
-keepattributes Signature, InnerClasses, EnclosingMethod, *Annotation*
-keepattributes RuntimeVisibleAnnotations, RuntimeVisibleParameterAnnotations, AnnotationDefault

# ---- kotlinx.serialization -------------------------------------------------------------
# Serializers are resolved reflectively via the generated Companion::serializer(), which R8
# cannot see without these rules (official recommended set).
-dontnote kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.smartstudy.**$$serializer { *; }
-keepclassmembers class com.smartstudy.** {
    *** Companion;
}
-keepclasseswithmembers class com.smartstudy.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# ---- Retrofit ----------------------------------------------------------------------------
# Retrofit interfaces are implemented via dynamic proxies; method annotations must survive.
-keepclassmembers,allowshrinking,allowobfuscation interface * {
    @retrofit2.http.* <methods>;
}
-if interface * { @retrofit2.http.* <methods>; }
-keep,allowobfuscation interface <1>

# ---- OkHttp / Okio / Conscrypt -----------------------------------------------------------
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ---- Diagnostics ---------------------------------------------------------------------------
# If a release build crashes with a MissingClassException, add the narrow -dontwarn or
# -keep rule here — never a blanket -dontwarn **.
