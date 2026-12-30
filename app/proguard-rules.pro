-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**

# Dynamically loaded engine plugin API contracts (must not be obfuscated/shrunk)
-keep interface dev.koft.veladl.engine.** { *; }
-keep class dev.koft.veladl.engine.** { *; }
-keep class dev.koft.veladl.domain.model.** { *; }

# Host-shared runtime libraries used via compileOnly by dynamically loaded engine plugins.
# Keep only the public contract classes actually referenced by external engine plugins
# (e.g. thunder) so R8 can shrink unused stdlib, okhttp3.internal, and coroutines internals.
-keep class kotlin.Metadata { *; }
-keep class kotlin.Pair { *; }
-keep class kotlin.Result { *; }
-keep class kotlin.Result$Companion { *; }
-keep class kotlin.ResultKt { *; }
-keep class kotlin.TuplesKt { *; }
-keep class kotlin.Unit { *; }
-keep class kotlin.collections.ArraysKt { *; }
-keep class kotlin.collections.CollectionsKt { *; }
-keep class kotlin.collections.MapsKt { *; }
-keep class kotlin.collections.SetsKt { *; }
-keep interface kotlin.coroutines.Continuation { *; }
-keep interface kotlin.coroutines.CoroutineContext { *; }
-keep class kotlin.coroutines.intrinsics.IntrinsicsKt { *; }
-keep class kotlin.coroutines.jvm.internal.Boxing { *; }
-keep class kotlin.coroutines.jvm.internal.ContinuationImpl { *; }
-keep interface kotlin.coroutines.jvm.internal.DebugMetadata { *; }
-keep class kotlin.coroutines.jvm.internal.SpillingKt { *; }
-keep class kotlin.coroutines.jvm.internal.SuspendLambda { *; }
-keep class kotlin.coroutines.jvm.internal.TailCallAsyncStackTraceEntryKt { *; }
-keep class kotlin.io.CloseableKt { *; }
-keep class kotlin.io.FilesKt { *; }
-keep class kotlin.io.encoding.Base64 { *; }
-keep class kotlin.io.encoding.Base64$Default { *; }
-keep enum kotlin.io.encoding.Base64$PaddingOption { *; }
-keep interface kotlin.jvm.functions.Function0 { *; }
-keep interface kotlin.jvm.functions.Function2 { *; }
-keep class kotlin.jvm.internal.DefaultConstructorMarker { *; }
-keep class kotlin.jvm.internal.Intrinsics { *; }
-keep class kotlin.jvm.internal.StringCompanionObject { *; }
-keep class kotlin.ranges.RangesKt { *; }
-keep class kotlin.text.CharsKt { *; }
-keep class kotlin.text.Charsets { *; }
-keep class kotlin.text.Regex { *; }
-keep class kotlin.text.StringsKt { *; }
-keep class kotlin.time.Duration { *; }
-keep class kotlin.time.Duration$Companion { *; }
-keep class kotlin.time.DurationKt { *; }
-keep enum kotlin.time.DurationUnit { *; }
-keep class kotlin.uuid.Uuid { *; }
-keep class kotlin.uuid.Uuid$Companion { *; }

-keep class kotlinx.coroutines.BuildersKt { *; }
-keep interface kotlinx.coroutines.CompletableJob { *; }
-keep class kotlinx.coroutines.CoroutineDispatcher { *; }
-keep interface kotlinx.coroutines.CoroutineScope { *; }
-keep class kotlinx.coroutines.CoroutineScopeKt { *; }
-keep enum kotlinx.coroutines.CoroutineStart { *; }
-keep class kotlinx.coroutines.DelayKt { *; }
-keep class kotlinx.coroutines.Dispatchers { *; }
-keep interface kotlinx.coroutines.Job { *; }
-keep class kotlinx.coroutines.JobKt { *; }
-keep class kotlinx.coroutines.SupervisorKt { *; }
-keep class kotlinx.coroutines.flow.FlowKt { *; }
-keep interface kotlinx.coroutines.flow.MutableStateFlow { *; }
-keep interface kotlinx.coroutines.flow.StateFlow { *; }
-keep class kotlinx.coroutines.flow.StateFlowKt { *; }
-keep class kotlinx.coroutines.sync.** { *; }
-keep interface kotlinx.coroutines.sync.** { *; }

-keep class kotlinx.serialization.json.Json { *; }
-keep class kotlinx.serialization.json.Json$Default { *; }
-keep class kotlinx.serialization.json.JsonElement { *; }
-keep class kotlinx.serialization.json.JsonElementBuildersKt { *; }
-keep class kotlinx.serialization.json.JsonElementKt { *; }
-keep class kotlinx.serialization.json.JsonObject { *; }
-keep class kotlinx.serialization.json.JsonObjectBuilder { *; }
-keep class kotlinx.serialization.json.JsonPrimitive { *; }

-keep interface okhttp3.Call { *; }
-keep class okhttp3.MediaType { *; }
-keep class okhttp3.MediaType$Companion { *; }
-keep class okhttp3.OkHttpClient { *; }
-keep class okhttp3.OkHttpClient$Builder { *; }
-keep class okhttp3.Request { *; }
-keep class okhttp3.Request$Builder { *; }
-keep class okhttp3.RequestBody { *; }
-keep class okhttp3.RequestBody$Companion { *; }
-keep class okhttp3.Response { *; }
-keep class okhttp3.ResponseBody { *; }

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
