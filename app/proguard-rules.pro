-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**

# Dynamically loaded engine plugin API contracts (must not be obfuscated/shrunk)
-keep interface dev.koft.veladl.engine.** { *; }
-keep class dev.koft.veladl.engine.** { *; }
-keep class dev.koft.veladl.domain.model.** { *; }

# Host-shared runtime libraries used via compileOnly by dynamically loaded engine plugins.
# Keep stable public packages/subpackages so plugins do not break with NoClassDefFoundError
# when adopting standard Kotlin, Coroutines, Serialization JSON, or OkHttp APIs.
-keep class kotlin.* { *; }
-keep interface kotlin.* { *; }
-keep class kotlin.collections.** { *; }
-keep interface kotlin.collections.** { *; }
-keep class kotlin.coroutines.** { *; }
-keep interface kotlin.coroutines.** { *; }
-keep class kotlin.enums.** { *; }
-keep interface kotlin.enums.** { *; }
-keep class kotlin.io.** { *; }
-keep interface kotlin.io.** { *; }
-keep class kotlin.jvm.functions.** { *; }
-keep interface kotlin.jvm.functions.** { *; }
-keep class kotlin.jvm.internal.** { *; }
-keep class kotlin.ranges.** { *; }
-keep interface kotlin.ranges.** { *; }
-keep class kotlin.text.** { *; }
-keep interface kotlin.text.** { *; }
-keep class kotlin.time.** { *; }
-keep interface kotlin.time.** { *; }
-keep class kotlin.uuid.** { *; }

-keep class kotlinx.coroutines.** { *; }
-keep interface kotlinx.coroutines.** { *; }

-keep class kotlinx.serialization.json.** { *; }
-keep interface kotlinx.serialization.json.** { *; }

-keep class okhttp3.* { *; }
-keep class okhttp3.*$* { *; }
-keep interface okhttp3.* { *; }
-keep interface okhttp3.*$* { *; }
-keep enum okhttp3.* { *; }

# kotlinx.serialization (official rules)
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.SerializationKt
-dontnote kotlinx.serialization.AnnotationsKt
-dontwarn kotlinx.serialization.**
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class dev.koft.veladl.**$$serializer { *; }
-keepclassmembers class dev.koft.veladl.** {
    *** Companion;
}
-keepclasseswithmembers class dev.koft.veladl.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# QuickJS JNI bridge classes and reflection callbacks
-keep class com.dokar.quickjs.** { *; }
-dontwarn com.dokar.quickjs.**

# Koin DI (uses Kotlin metadata / reflection for scope and viewmodel wiring)
-keep class org.koin.** { *; }
-dontwarn org.koin.**

# Ktor / OkHttp / Okio platform reflection
-dontwarn io.ktor.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# MaterialKolor / HCT dynamic color
-keep class com.materialkolor.** { *; }
