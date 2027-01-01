import vela.build.CollectBuiltinPluginsTask
import vela.build.registerVelaPluginTasks
import org.gradle.api.tasks.testing.Test

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "dev.koft.veladl"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    providers.gradleProperty("vela.ndkVersion")
        .orNull
        ?.takeIf { it.isNotBlank() }
        ?.let { ndkVersion = it }

    defaultConfig {
        applicationId = "dev.koft.veladl"
        minSdk = 29
        targetSdk = 36
        versionCode = providers.gradleProperty("vela.versionCode")
            .map { it.toInt() }
            .orElse(1)
            .get()
        val versionNameProp = providers.gradleProperty("vela.versionName")
            .orElse("0.1.0")
            .get()
        versionName = versionNameProp

        val releaseTag = providers.gradleProperty("vela.releaseTag")
            .orElse("")
            .get()
        buildConfigField("String", "RELEASE_TAG", "\"$releaseTag\"")

        val githubUpdateRepo = providers.gradleProperty("vela.githubRepo")
            .orElse("ktKongTong/velaDL")
            .get()
        buildConfigField("String", "GITHUB_UPDATE_REPO", "\"$githubUpdateRepo\"")

        val pluginIndexUrl = providers.gradleProperty("vela.pluginIndexUrl")
            .orElse("https://veladl.koft.dev/plugins/search.json")
            .get()
        buildConfigField("String", "PLUGIN_INDEX_URL", "\"$pluginIndexUrl\"")

        val enginePluginIndexUrl = providers.gradleProperty("vela.enginePluginIndexUrl")
            .orElse("https://veladl.koft.dev/plugins/dlengine.json")
            .get()
        buildConfigField("String", "ENGINE_PLUGIN_INDEX_URL", "\"$enginePluginIndexUrl\"")

        val releaseR2BaseUrl = providers.gradleProperty("vela.releaseR2BaseUrl")
            .orElse("https://veladl.koft.dev/releases")
            .get()
        buildConfigField("String", "RELEASE_R2_BASE_URL", "\"$releaseR2BaseUrl\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    val releaseStorePath = providers.environmentVariable("VELA_KEYSTORE_PATH")
        .orElse(providers.gradleProperty("vela.keystorePath"))
        .orNull
    val releaseStorePassword = providers.environmentVariable("VELA_KEYSTORE_PASSWORD")
        .orElse(providers.gradleProperty("vela.keystorePassword"))
        .orNull
    val releaseKeyAlias = providers.environmentVariable("VELA_KEY_ALIAS")
        .orElse(providers.gradleProperty("vela.keyAlias"))
        .orNull
    val releaseKeyPassword = providers.environmentVariable("VELA_KEY_PASSWORD")
        .orElse(providers.gradleProperty("vela.keyPassword"))
        .orNull
    val hasReleaseSigning = !releaseStorePath.isNullOrBlank() &&
        !releaseStorePassword.isNullOrBlank() &&
        !releaseKeyAlias.isNullOrBlank() &&
        !releaseKeyPassword.isNullOrBlank()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStorePath!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.service)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.io.core)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.room3.runtime)
    implementation(libs.androidx.sqlite.framework)
    ksp(libs.androidx.room3.compiler)

    implementation(libs.okhttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.scalars)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)

    api(project(":engine-api"))

    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)
    implementation(libs.koin.compose.viewmodel)

    implementation(libs.libtorrent4j)
    implementation(libs.libtorrent4j.android.arm64)

    implementation(libs.kyant.backdrop)
    implementation(libs.material.color.utilities)
    implementation(libs.kyant.shapes)
    implementation(libs.quickjs.kt)

    implementation(libs.androidx.media3.exoplayer)
    implementation(libs.androidx.media3.ui)
    implementation(libs.androidx.media3.common)
    implementation(libs.multiplatform.markdown.renderer.m3)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver3)

    debugImplementation(libs.androidx.compose.ui.tooling)
}

val buildBuiltinPlugins = registerVelaPluginTasks()

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            buildBuiltinPlugins,
            CollectBuiltinPluginsTask::outputDir,
        )
    }
}

tasks.withType<Test>().configureEach {
    dependsOn(buildBuiltinPlugins)
}
