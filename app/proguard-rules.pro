-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**
-keep class com.mgp.gotorrent.** { *; }
-keep class go.** { *; }
-dontwarn go.**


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
-keep,includedescriptorclasses class com.mgp.app.**$$serializer { *; }
-keepclassmembers class com.mgp.app.** {
    *** Companion;
}
-keepclasseswithmembers class com.mgp.app.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# QuickJS JNI bridge classes and reflection callbacks
-keep class com.dokar.quickjs.** { *; }
-dontwarn com.dokar.quickjs.**

# Koin DI (uses Kotlin metadata / reflection for scope and viewmodel wiring)
-keep class io.insert.koin.** { *; }
-dontwarn io.insert.koin.**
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
