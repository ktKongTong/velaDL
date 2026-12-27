package vela.build

import groovy.json.JsonSlurper
import java.io.File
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
        val pluginSourceTree = fileTree(pluginDir) {
            exclude("node_modules/**", "dist/**", "test/**", "vitest.config.ts", "tsconfig.test.json")
        }
        val task = tasks.register<BuildPluginTask>("buildPlugin${pluginTaskSuffix(id)}") {
            group = "build"
            description = "Builds plugin '$id' with its own tsdown config."
            pluginDirPath.set(pluginDir.absolutePath)
            pluginSources.from(pluginSourceTree)
            workspaceFiles.from(pluginWorkspaceInputs)
            distDir.fileValue(File(pluginDir, "dist"))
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

    return tasks.register<CollectBuiltinPluginsTask>("buildBuiltinPlugins") {
        group = "build"
        description = "Collects built-in plugin outputs into Android assets."
        pluginIds.set(builtinPluginBuildTasks.map { it.first })
        pluginOutputs.from(builtinPluginBuildTasks.map { (_, task) -> task.flatMap { it.distDir } })
        outputDir.set(layout.buildDirectory.dir("generated/builtin-plugins"))
    }
}
