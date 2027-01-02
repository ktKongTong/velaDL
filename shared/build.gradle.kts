import org.jetbrains.kotlin.gradle.ExperimentalKotlinGradlePluginApi
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.ksp)
}

kotlin {
    @OptIn(ExperimentalKotlinGradlePluginApi::class)
    applyDefaultHierarchyTemplate()

    jvmToolchain(21)

    androidLibrary {
        namespace = "dev.koft.veladl.shared"
        compileSdk {
            version = release(37) {
                minorApiLevel = 2
            }
        }
        minSdk = 29
        androidResources {
            enable = true
        }
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    jvm {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_21)
        }
    }

    sourceSets {
        val commonMain by getting

        val jvmCommonMain by creating {
            dependsOn(commonMain)
            dependencies {
                api(project(":engine-api-core"))

                api(libs.compose.multiplatform.material3)
                api(libs.compose.multiplatform.material.icons.extended)
                api(libs.compose.multiplatform.components.resources)
                api(libs.jetbrains.lifecycle.runtime.compose)
                api(libs.jetbrains.lifecycle.viewmodel.compose)

                api(libs.kotlinx.coroutines.core)
                api(libs.kotlinx.io.core)
                api(libs.kotlinx.serialization.json)

                api(libs.androidx.datastore.preferences.core)
                api(libs.androidx.room3.runtime)

                api(libs.okhttp)
                api(libs.retrofit)
                api(libs.retrofit.converter.scalars)
                api(libs.ktor.client.core)
                api(libs.ktor.client.okhttp)

                api(libs.koin.core)
                api(libs.koin.compose)
                api(libs.koin.compose.viewmodel)

                api(libs.libtorrent4j)
                api(libs.kyant.backdrop)
                api(libs.kyant.shapes)
                api(libs.material.color.utilities)
                api(libs.quickjs.kt)
                api(libs.multiplatform.markdown.renderer.m3)
            }
        }

        val androidMain by getting {
            dependsOn(jvmCommonMain)
            dependencies {
                api(libs.androidx.core.ktx)
                api(libs.androidx.activity.compose)
                api(libs.androidx.datastore.preferences)
                api(libs.kotlinx.coroutines.android)
                api(libs.androidx.sqlite.framework)
            }
        }

        val jvmMain by getting {
            dependsOn(jvmCommonMain)
            resources.srcDir("src/androidMain/res/drawable-nodpi")
            dependencies {
                api(libs.kotlinx.coroutines.swing)
                api(libs.androidx.sqlite.bundled)
                api(compose.desktop.currentOs)
            }
        }

        val jvmTest by getting {
            dependencies {
                implementation(libs.junit)
                implementation(libs.kotlinx.coroutines.test)
                implementation(libs.mockwebserver3)
            }
        }
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

dependencies {
    add("kspAndroid", libs.androidx.room3.compiler)
    add("kspJvm", libs.androidx.room3.compiler)
}
