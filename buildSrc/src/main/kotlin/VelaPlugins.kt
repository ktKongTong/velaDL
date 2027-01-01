package vela.build

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import javax.inject.Inject
import org.gradle.api.DefaultTask
import org.gradle.api.Project
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.api.tasks.bundling.Zip
import org.gradle.kotlin.dsl.register
import org.gradle.process.ExecOperations

abstract class BuildPluginTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val pluginSources: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val workspaceFiles: ConfigurableFileCollection

    @get:Internal
    abstract val pluginDirPath: Property<String>

    @get:OutputDirectory
    abstract val distDir: DirectoryProperty

    @get:Inject
    abstract val execOperations: ExecOperations

    @TaskAction
    fun buildPlugin() {
        val pluginDir = File(pluginDirPath.get())
        if (!File(pluginDir, "node_modules/tsdown").exists()) {
            val repoRoot = pluginDir.parentFile?.parentFile
            error(
                "Missing node_modules/tsdown for plugin '${pluginDir.name}'. " +
                    "Run `pnpm install` in ${repoRoot?.absolutePath ?: "the repository root"} first.",
            )
        }
        execOperations.exec {
            workingDir = pluginDir
            commandLine("pnpm", "run", "build")
        }
    }
}

abstract class CollectBuiltinPluginsTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val pluginOutputs: ConfigurableFileCollection

    @get:Input
    abstract val pluginIds: ListProperty<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @get:Inject
    abstract val fileSystemOperations: FileSystemOperations

    @TaskAction
    fun collectPlugins() {
        val ids = pluginIds.get()
        val distDirsById = pluginOutputs.files.associateBy { it.parentFile.name }
        fileSystemOperations.sync {
            into(outputDir.get().asFile)
            ids.forEach { id ->
                val distDir = distDirsById[id]
                    ?: error("Built plugin '$id' output missing from pluginOutputs")
                if (!distDir.isDirectory) {
                    error("Built plugin '$id' not found at ${distDir.absolutePath}")
                }
                from(distDir) {
                    into("plugins/$id")
                }
            }
        }
    }
}

abstract class GeneratePluginIndexTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val packageFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifestFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val packageJsonFiles: ConfigurableFileCollection

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val distDirs: ConfigurableFileCollection

    @get:Input
    abstract val baseUrl: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val outRoot = outputDir.get().asFile
        if (outRoot.exists()) outRoot.deleteRecursively()
        val packagesOut = File(outRoot, "packages").apply { mkdirs() }
        val iconsOut = File(outRoot, "icons").apply { mkdirs() }

        val cleanBase = baseUrl.get().trim().trimEnd('/')
        val zipsById = packageFiles.files.associateBy { it.nameWithoutExtension }
        val pkgJsonById = packageJsonFiles.files.associateBy { it.parentFile.name }
        val distById = distDirs.files.associateBy { it.parentFile.name }

        val slurper = JsonSlurper()
        val entries = manifestFiles.files
            .sortedBy { it.parentFile.name }
            .map { manifestFile ->
                val dirId = manifestFile.parentFile.name
                val manifest = slurper.parseText(manifestFile.readText(Charsets.UTF_8)) as? Map<*, *>
                    ?: error("Invalid manifest.json for plugin '$dirId'")
                val id = (manifest["id"] as? String)?.trim().takeUnless { it.isNullOrEmpty() } ?: dirId
                val version = (manifest["version"] as? String)?.trim().orEmpty()
                val name = (manifest["name"] as? String)?.trim().takeUnless { it.isNullOrEmpty() } ?: id
                val description = (manifest["description"] as? String)?.trim().orEmpty()
                val docsUrl = (manifest["docsUrl"] as? String)?.trim().orEmpty()
                val docsLabel = (manifest["docsLabel"] as? String)?.trim().orEmpty()
                val declaredIcon = (manifest["icon"] as? String)?.trim().orEmpty()

                val pkgJsonFile = pkgJsonById[dirId]
                val pkgRoot = pkgJsonFile?.let { slurper.parseText(it.readText(Charsets.UTF_8)) as? Map<*, *> }
                val velaMeta = pkgRoot?.get("vela") as? Map<*, *>
                val builtin = velaMeta?.get("builtin") != false

                val zipFile = zipsById[dirId]
                    ?: error("Packaged zip missing for plugin '$dirId' — run packagePlugins first")
                val destZip = File(packagesOut, "$id.zip")
                zipFile.copyTo(destZip, overwrite = true)

                val sha256 = sha256Hex(destZip)
                val distDir = distById[dirId]
                val iconSource = listOfNotNull(
                    declaredIcon.takeIf { it.isNotEmpty() }?.let { distDir?.let { d -> File(d, it) } },
                    distDir?.let { File(it, "icon.png") },
                    distDir?.let { File(it, "icon.webp") },
                    distDir?.let { File(it, "icon.jpg") },
                ).firstOrNull { it.isFile }
                val iconUrl = if (iconSource != null) {
                    val iconName = "$id.${iconSource.extension.lowercase()}"
                    iconSource.copyTo(File(iconsOut, iconName), overwrite = true)
                    "$cleanBase/icons/$iconName"
                } else {
                    ""
                }

                linkedMapOf<String, Any>(
                    "id" to id,
                    "name" to name,
                    "version" to version,
                    "description" to description,
                    "builtin" to builtin,
                    "downloadUrl" to "$cleanBase/packages/$id.zip",
                    "sha256" to sha256,
                    "size" to destZip.length(),
                ).apply {
                    if (iconUrl.isNotEmpty()) put("iconUrl", iconUrl)
                    if (docsUrl.isNotEmpty()) put("docsUrl", docsUrl)
                    if (docsLabel.isNotEmpty()) put("docsLabel", docsLabel)
                }
            }

        val index = linkedMapOf<String, Any>(
            "schemaVersion" to 1,
            "updatedAt" to Instant.now().toString(),
            "plugins" to entries,
        )
        File(outRoot, "plugins-index.json").writeText(
            JsonOutput.prettyPrint(JsonOutput.toJson(index)) + "\n",
            Charsets.UTF_8,
        )
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

private fun pluginTaskSuffix(id: String): String =
    id.split('_', '-').joinToString("") { part ->
        part.replaceFirstChar { it.uppercaseChar() }
    }

private fun isBuiltinPlugin(pluginDir: File): Boolean {
    val packageFile = File(pluginDir, "package.json")
    val root = JsonSlurper().parseText(packageFile.readText(Charsets.UTF_8)) as? Map<*, *>
        ?: error("Invalid JSON object in ${packageFile.absolutePath}")
    val vela = root["vela"] as? Map<*, *> ?: return true
    return vela["builtin"] != false
}

fun Project.registerVelaPluginTasks(): TaskProvider<CollectBuiltinPluginsTask> {
    val repoRootDir = rootProject.layout.projectDirectory
    val pluginsRootDir = repoRootDir.dir("plugins")
    val allPluginDirs = pluginsRootDir.asFile.listFiles { file ->
        file.isDirectory &&
            !file.name.startsWith("_") &&
            File(file, "manifest.json").isFile &&
            File(file, "package.json").isFile
    }?.sortedBy { it.name } ?: emptyList()
    if (allPluginDirs.isEmpty()) {
        error("No plugins found in ${pluginsRootDir.asFile.absolutePath}")
    }
    val builtinPluginIds = allPluginDirs.filter(::isBuiltinPlugin).map { it.name }.toSet()

    val pluginWorkspaceInputs = files(
        repoRootDir.file("package.json"),
        repoRootDir.file("pnpm-workspace.yaml"),
        repoRootDir.file("pnpm-lock.yaml"),
        repoRootDir.file("tsconfig.base.json"),
        fileTree(pluginsRootDir.dir("_shared")) {
            exclude("node_modules/**", "test/**")
        },
    )

    val pluginBuildTasks = allPluginDirs.map { pluginDir ->
        val id = pluginDir.name
        val taskName = "buildPlugin${pluginTaskSuffix(id)}"
        // Register each plugin build task once on rootProject so multiple modules share
        // the same owner for plugins/<id>/dist without Gradle implicit-dependency conflicts.
        val task = if (taskName in rootProject.tasks.names) {
            rootProject.tasks.named(taskName, BuildPluginTask::class.java)
        } else {
            val pluginSourceTree = rootProject.fileTree(pluginDir) {
                exclude("node_modules/**", "dist/**", "test/**", "vitest.config.ts", "tsconfig.test.json")
            }
            rootProject.tasks.register<BuildPluginTask>(taskName) {
                group = "build"
                description = "Builds plugin '$id' with its own tsdown config."
                pluginDirPath.set(pluginDir.absolutePath)
                pluginSources.from(pluginSourceTree)
                workspaceFiles.from(pluginWorkspaceInputs)
                distDir.fileValue(File(pluginDir, "dist"))
            }
        }
        id to task
    }
    val pluginBuildTasksById = pluginBuildTasks.toMap()
    val builtinPluginBuildTasks = pluginBuildTasks.filter { it.first in builtinPluginIds }

    val pluginPackageTasks = allPluginDirs.map { pluginDir ->
        val id = pluginDir.name
        val task = tasks.register<Zip>("packagePlugin${pluginTaskSuffix(id)}") {
            group = "distribution"
            description = "Packages plugin '$id' as a distributable .zip."
            dependsOn(pluginBuildTasksById.getValue(id))
            from(File(pluginDir, "dist"))
            archiveFileName.set("$id.zip")
            destinationDirectory.set(layout.buildDirectory.dir("outputs/plugin-packages"))
            isPreserveFileTimestamps = false
            isReproducibleFileOrder = true
        }
        id to task
    }

    tasks.register("packagePlugins") {
        group = "distribution"
        description = "Packages all plugins as distributable .zip archives."
        dependsOn(pluginPackageTasks.map { it.second })
    }

    tasks.register("packageBuiltinPlugins") {
        group = "distribution"
        description = "Packages built-in plugins as distributable .zip archives."
        dependsOn(pluginPackageTasks.filter { it.first in builtinPluginIds }.map { it.second })
    }

    val pluginSiteBaseUrl = providers.gradleProperty("vela.pluginSiteBaseUrl")
        .orElse("https://veladl.koft.dev/plugins")

    tasks.register<GeneratePluginIndexTask>("generatePluginIndex") {
        group = "distribution"
        description = "Generates plugin index (plugins-index.json, packages/, icons/) from manifest.json and packaged zips."
        dependsOn(pluginPackageTasks.map { it.second })
        packageFiles.from(pluginPackageTasks.map { (_, task) -> task.flatMap { it.archiveFile } })
        manifestFiles.from(allPluginDirs.map { File(it, "manifest.json") })
        packageJsonFiles.from(allPluginDirs.map { File(it, "package.json") })
        distDirs.from(pluginBuildTasks.map { (_, task) -> task.flatMap { it.distDir } })
        baseUrl.set(pluginSiteBaseUrl)
        outputDir.set(layout.buildDirectory.dir("outputs/plugin-site"))
    }

    return tasks.register<CollectBuiltinPluginsTask>("buildBuiltinPlugins") {
        group = "build"
        description = "Collects built-in plugin outputs into Android assets."
        pluginIds.set(builtinPluginBuildTasks.map { it.first })
        pluginOutputs.from(builtinPluginBuildTasks.map { (_, task) -> task.flatMap { it.distDir } })
        outputDir.set(layout.buildDirectory.dir("generated/builtin-plugins"))
    }
}
