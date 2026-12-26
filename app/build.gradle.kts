import java.io.File
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.Test
import org.gradle.process.ExecOperations

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.mgp.app"
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.mgp.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        val githubUpdateRepo = providers.gradleProperty("mgp.githubRepo")
            .orElse("owner/mgp")
            .get()
        buildConfigField("String", "GITHUB_UPDATE_REPO", "\"$githubUpdateRepo\"")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("debug")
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
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.service)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.navigation.compose)

    implementation(libs.kotlinx.coroutines.android)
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

    implementation(libs.koin.android)
    implementation(libs.koin.androidx.compose)

    implementation(files("libs/anacrolix_torrent.aar"))

    implementation(libs.libtorrent4j)
    implementation(libs.libtorrent4j.android.arm64)

    implementation(libs.kyant.backdrop)
    implementation(libs.material.color.utilities)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.kyant.shapes)
    implementation(libs.quickjs.kt)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver3)

    debugImplementation(libs.androidx.compose.ui.tooling)
}

abstract class BuildBuiltinPluginsTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val pluginSources: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val buildScript: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val rootPackageJson: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val workspaceYaml: RegularFileProperty

    @get:Input
    abstract val workingDirPath: Property<String>

    @get:Input
    abstract val nodeExecutable: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun buildPlugins() {
        val repoRoot = File(workingDirPath.get())
        val tsdownDir = File(repoRoot, "node_modules/tsdown")
        if (!tsdownDir.exists()) {
            error("Missing node_modules/tsdown. Run `pnpm install` in ${repoRoot.absolutePath} first.")
        }
        val outPluginsDir = outputDir.get().dir("plugins").asFile
        execOperations.exec {
            workingDir = repoRoot
            commandLine(
                nodeExecutable.get(),
                buildScript.get().asFile.absolutePath,
                "--out",
                outPluginsDir.absolutePath,
            )
        }
    }
}

private fun resolveNodeExecutable(): String {
    System.getenv("NODE_BINARY")?.takeIf { it.isNotBlank() && File(it).canExecute() }?.let { return it }
    val pathEntries = System.getenv("PATH").orEmpty().split(File.pathSeparator)
    for (dir in pathEntries) {
        if (dir.isBlank()) continue
        val candidate = File(dir, if (File.separatorChar == '\\') "node.exe" else "node")
        if (candidate.canExecute()) return candidate.absolutePath
    }
    val home = System.getProperty("user.home").orEmpty()
    val fallbacks = listOf(
        "$home/.local/share/mise/installs/node/latest/bin/node",
        "/opt/homebrew/bin/node",
        "/usr/local/bin/node",
        "/usr/bin/node",
    )
    return fallbacks.firstOrNull { File(it).canExecute() } ?: "node"
}

val repoRootDir = rootProject.layout.projectDirectory
val buildBuiltinPlugins = tasks.register<BuildBuiltinPluginsTask>("buildBuiltinPlugins") {
    group = "build"
    description = "Bundles built-in JS plugins from the root pnpm workspace into Android assets."
    pluginSources.from(
        repoRootDir.dir("plugins").asFileTree.matching {
            exclude("**/node_modules/**", "**/dist/**", "**/*.test.*")
        },
    )
    buildScript.set(repoRootDir.file("scripts/build-plugins.mjs"))
    rootPackageJson.set(repoRootDir.file("package.json"))
    workspaceYaml.set(repoRootDir.file("pnpm-workspace.yaml"))
    workingDirPath.set(repoRootDir.asFile.absolutePath)
    nodeExecutable.set(providers.provider { resolveNodeExecutable() })
    outputDir.set(layout.buildDirectory.dir("generated/builtin-plugins"))
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(
            buildBuiltinPlugins,
            BuildBuiltinPluginsTask::outputDir,
        )
    }
}

tasks.withType<Test>().configureEach {
    dependsOn(buildBuiltinPlugins)
}
