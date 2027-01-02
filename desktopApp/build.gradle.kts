import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import vela.build.registerVelaPluginTasks

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.ksp)
}

val hostOs = System.getProperty("os.name").lowercase()
val hostArch = System.getProperty("os.arch").lowercase()
val requestedTarget = providers.gradleProperty("vela.desktop.target").orNull?.trim()?.lowercase()
val resolvedDesktopTarget = requestedTarget ?: when {
    ("mac" in hostOs || "darwin" in hostOs) && (hostArch == "aarch64" || hostArch == "arm64") -> "macos-arm64"
    "linux" in hostOs && (hostArch == "amd64" || hostArch == "x86_64") -> "linux-x64"
    "win" in hostOs && (hostArch == "amd64" || hostArch == "x86_64") -> "windows-x64"
    else -> "unsupported-$hostOs-$hostArch"
}

kotlin {
    jvmToolchain(21)
}

java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}

sourceSets {
    named("main") {
        // Reuse the entire real velaDL UI (VelaTheme + Prism + Liquid Glass + all screens/sheets/ViewModels)
        // plus pure-JVM core packages directly from :app with zero UI rewriting or file duplication.
        java.setSrcDirs(emptyList<File>())
        kotlin.srcDir("src/main/kotlin")
        kotlin.srcDir(rootProject.file("app/src/main/kotlin"))
        kotlin.exclude { elem ->
            val abs = elem.file.absolutePath.replace('\\', '/')
            if (abs.contains("/desktopApp/")) return@exclude false
            if (elem.isDirectory) return@exclude false
            val marker = "/app/src/main/kotlin/"
            val idx = abs.indexOf(marker)
            if (idx < 0) return@exclude false
            val rel = abs.substring(idx + marker.length)

            val excludedAndroidFiles = setOf(
                "dev/koft/veladl/ui/platform/AndroidPlatformBindings.kt",
                "dev/koft/veladl/ui/platform/AndroidPlatformServices.kt",
                "dev/koft/veladl/data/plugin/AndroidPluginExt.kt",
            )
            if (rel in excludedAndroidFiles) return@exclude true

            val allowedPrefixes = listOf(
                "dev/koft/veladl/ui/",
                "dev/koft/veladl/domain/",
                "dev/koft/veladl/engine/",
                "dev/koft/veladl/resolver/",
                "dev/koft/veladl/data/local/",
                "dev/koft/veladl/data/media/",
                "dev/koft/veladl/data/remote/",
            )
            val allowedFiles = setOf(
                "dev/koft/veladl/data/plugin/PluginConfigStore.kt",
                "dev/koft/veladl/data/plugin/PluginIndexClient.kt",
                "dev/koft/veladl/data/plugin/PluginManager.kt",
                "dev/koft/veladl/data/plugin/PluginPackageInstaller.kt",
                "dev/koft/veladl/data/plugin/PluginRegistry.kt",
                "dev/koft/veladl/data/plugin/QuickJsPluginRuntime.kt",
                "dev/koft/veladl/data/repository/SearchRepositoryImpl.kt",
                "dev/koft/veladl/data/repository/SettingsRepositoryImpl.kt",
                "dev/koft/veladl/data/repository/TaskRepositoryImpl.kt",
                "dev/koft/veladl/data/prefs/SettingsDataStore.kt",
                "dev/koft/veladl/data/prefs/SettingsListTransforms.kt",
                "dev/koft/veladl/data/backup/BackupCrypto.kt",
                "dev/koft/veladl/data/backup/BackupModels.kt",
                "dev/koft/veladl/data/backup/WebDavClient.kt",
                "dev/koft/veladl/data/engineplugin/EnginePluginModels.kt",
                "dev/koft/veladl/data/engineplugin/SharedEnginePluginManager.kt",
                "dev/koft/veladl/data/update/AppUpdateChecker.kt",
                "dev/koft/veladl/data/update/AppUpdateModels.kt",
                "dev/koft/veladl/download/DownloadSpecBridge.kt",
                "dev/koft/veladl/download/DownloadTaskController.kt",
                "dev/koft/veladl/download/DownloadTaskManager.kt",
                "dev/koft/veladl/server/LocalStreamServer.kt",
                "dev/koft/veladl/torrent/TorrentPlatformEnv.kt",
                "dev/koft/veladl/torrent/TorrentEngineManager.kt",
                "dev/koft/veladl/network/NetworkModels.kt",
                "dev/koft/veladl/player/PlayerPlatformModels.kt",
                "dev/koft/veladl/player/SubtitleProvider.kt",
                "dev/koft/veladl/player/XunleiSubtitleClient.kt",
                "dev/koft/veladl/player/OpenSubtitlesClient.kt",
                "dev/koft/veladl/player/AssrtSubtitleClient.kt",
            )
            val isAllowed = allowedFiles.contains(rel) || allowedPrefixes.any { rel.startsWith(it) }
            !isAllowed
        }
        resources.srcDir(rootProject.file("app/src/main/resources"))
        resources.srcDir(rootProject.file("app/src/main/res/drawable-nodpi"))
    }
}

val buildBuiltinPlugins = registerVelaPluginTasks()
val desktopPluginIndexDir = layout.buildDirectory.dir("generated/desktop-plugin-index")

val generatePluginManifestIndex = tasks.register("generateDesktopPluginList") {
    dependsOn(buildBuiltinPlugins)
    val builtinRootDir = buildBuiltinPlugins.flatMap { it.outputDir }
    val outDir = desktopPluginIndexDir
    inputs.dir(builtinRootDir)
    outputs.dir(outDir)
    doLast {
        val dir = File(builtinRootDir.get().asFile, "plugins")
        val ids = dir.listFiles { f -> f.isDirectory }?.map { it.name }?.sorted().orEmpty()
        val lines = buildList {
            ids.forEach { id ->
                val files = File(dir, id).listFiles { f -> f.isFile }?.map { it.name }?.sorted().orEmpty()
                add("$id:${files.joinToString(",")}")
            }
        }
        val indexFile = File(outDir.get().asFile, "plugins/index.txt")
        indexFile.parentFile.mkdirs()
        indexFile.writeText(lines.joinToString("\n"), Charsets.UTF_8)
    }
}

sourceSets.named("main") {
    resources.srcDir(buildBuiltinPlugins.map { it.outputDir })
    resources.srcDir(generatePluginManifestIndex.map { desktopPluginIndexDir.get().asFile })
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
}

dependencies {
    api(project(":engine-api-core"))

    implementation(compose.desktop.currentOs)
    implementation(libs.compose.multiplatform.material3)
    implementation(libs.compose.multiplatform.material.icons.extended)
    implementation(libs.compose.multiplatform.components.resources)
    implementation(libs.jetbrains.lifecycle.runtime.compose)
    implementation(libs.jetbrains.lifecycle.viewmodel.compose)

    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.coroutines.swing)
    implementation(libs.kotlinx.io.core)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.androidx.datastore.preferences.core)
    implementation(libs.androidx.room3.runtime)
    implementation(libs.androidx.sqlite.bundled)
    ksp(libs.androidx.room3.compiler)

    implementation(libs.okhttp)
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.scalars)
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)

    implementation(libs.koin.core)
    implementation(libs.koin.compose)
    implementation(libs.koin.compose.viewmodel)

    implementation(libs.libtorrent4j)
    when (resolvedDesktopTarget) {
        "macos-arm64" -> implementation(libs.libtorrent4j.macos)
        "linux-x64" -> implementation(libs.libtorrent4j.linux)
        "windows-x64" -> implementation(libs.libtorrent4j.windows)
        else -> logger.warn(
            "No prebuilt libtorrent4j native JAR for target '$resolvedDesktopTarget'. " +
                "Supported prebuilt desktop targets: macos-arm64, linux-x64, windows-x64.",
        )
    }

    implementation(libs.kyant.backdrop)
    implementation(libs.kyant.shapes)
    implementation(libs.material.color.utilities)
    implementation(libs.quickjs.kt)
    implementation(libs.multiplatform.markdown.renderer.m3)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.mockwebserver3)
}

compose.desktop {
    application {
        javaHome = javaToolchains.launcherFor {
            languageVersion.set(JavaLanguageVersion.of(21))
        }.get().metadata.installationPath.asFile.absolutePath
        mainClass = "dev.koft.veladl.desktop.MainKt"
        val enginePluginIndexUrl = providers.gradleProperty("vela.enginePluginIndexUrl").orNull?.trim().orEmpty()
        jvmArgs(
            "-Dapple.awt.application.name=velaDL",
            "-Dapple.awt.application.appearance=system",
            "-Dfile.encoding=UTF-8",
            "--enable-native-access=ALL-UNNAMED",
            "-XX:ErrorFile=/tmp/velaDL-hs_err_%p.log",
            "-Xmx384m",
            "-XX:ReservedCodeCacheSize=64m",
            "-XX:+UseG1GC",
            "-XX:G1PeriodicGCInterval=30000",
            "-XX:MinHeapFreeRatio=15",
            "-XX:MaxHeapFreeRatio=30",
            "-Dskiko.gpu.resourceCacheLimit=67108864",
        )
        if (enginePluginIndexUrl.isNotEmpty()) {
            jvmArgs("-Dvela.enginePluginIndexUrl=$enginePluginIndexUrl")
        }
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "velaDL"
            val rawVersion = providers.gradleProperty("vela.versionName").orElse("0.3.0").get()
            val sanitizedVersion = rawVersion.removePrefix("v").substringBefore('-').trim()
                .split('.')
                .mapNotNull { it.toIntOrNull() }
                .take(3)
                .let { parts ->
                    when {
                        parts.isEmpty() -> "0.3.0"
                        parts.size == 1 -> "${parts[0]}.0.0"
                        parts.size == 2 -> "${parts[0]}.${parts[1]}.0"
                        else -> "${parts[0]}.${parts[1]}.${parts[2]}"
                    }
                }
            packageVersion = sanitizedVersion
            description = "velaDL Multiplatform Downloader & Plugin Search Client"
            vendor = "koft.dev"
            copyright = "Copyright (c) 2027 koft.dev"
            modules(
                "java.desktop",
                "java.instrument",
                "java.logging",
                "java.management",
                "java.naming",
                "java.net.http",
                "java.prefs",
                "java.sql",
                "jdk.unsupported",
            )
            macOS {
                bundleID = "dev.koft.veladl.desktop"
                val icns = project.file("src/main/resources/icons/velaDL.icns")
                if (icns.isFile) iconFile.set(icns)
            }
            linux {
                val png = project.file("src/main/resources/icons/velaDL.png")
                if (png.isFile) iconFile.set(png)
            }
            windows {
                val ico = project.file("src/main/resources/icons/velaDL.ico")
                if (ico.isFile) iconFile.set(ico)
            }
        }
    }
}

tasks.named<ProcessResources>("processResources") {
    dependsOn(generatePluginManifestIndex)
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
}

tasks.withType<Test>().configureEach {
    dependsOn(generatePluginManifestIndex)
}
