import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import vela.build.registerVelaPluginTasks

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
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

dependencies {
    api(project(":shared"))

    when (resolvedDesktopTarget) {
        "macos-arm64" -> implementation(libs.libtorrent4j.macos)
        "linux-x64" -> implementation(libs.libtorrent4j.linux)
        "windows-x64" -> implementation(libs.libtorrent4j.windows)
        else -> logger.warn(
            "No prebuilt libtorrent4j native JAR for target '$resolvedDesktopTarget'. " +
                "Supported prebuilt desktop targets: macos-arm64, linux-x64, windows-x64.",
        )
    }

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
                val png = rootProject.file("shared/src/jvmMain/resources/icons/velaDL.png")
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
