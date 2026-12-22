-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**
-keep class com.mgp.gotorrent.** { *; }
-keep class go.** { *; }
-dontwarn go.**

-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.SerializationKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
