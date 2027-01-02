package dev.koft.veladl.data.engineplugin

import dev.koft.veladl.data.plugin.PluginIndexClient
import kotlinx.serialization.Serializable

object EnginePluginRuntime {
    const val DEX = "dex"
    const val JVM = "jvm"
}

/**
 * Describes the host runtime and ordered target identifiers used to match
 * multi-platform download engine plugin artifacts and manifests.
 */
data class EngineHostTarget(
    val runtime: String,
    val targets: List<String>,
    val androidAbis: List<String> = emptyList(),
) {
    /**
     * Exact `<os>-<arch>` target slug (e.g. `macos-arm64`, `android-arm64`).
     */
    val primaryTarget: String
        get() = targets.firstOrNull() ?: runtime

    companion object {
        val ANDROID_DEFAULT_DEX = EngineHostTarget(
            runtime = EnginePluginRuntime.DEX,
            targets = listOf("android-arm64"),
            androidAbis = listOf("arm64-v8a"),
        )

        fun forAndroidAbis(abis: List<String>): EngineHostTarget {
            val mappedTargets = abis.mapNotNull { abiToTarget(it) }.distinct()
            return EngineHostTarget(
                runtime = EnginePluginRuntime.DEX,
                targets = mappedTargets,
                androidAbis = abis,
            )
        }

        fun forDesktop(osName: String, arch: String): EngineHostTarget {
            val osLower = osName.lowercase()
            val isArm64 = arch.equals("aarch64", ignoreCase = true) || arch.equals("arm64", ignoreCase = true)
            val slug = when {
                "mac" in osLower || "darwin" in osLower -> if (isArm64) "macos-arm64" else "macos-x64"
                "win" in osLower -> if (isArm64) "windows-arm64" else "windows-x64"
                "linux" in osLower -> if (isArm64) "linux-arm64" else "linux-x64"
                else -> "jvm"
            }
            val targets = if (slug == "jvm") listOf("jvm") else listOf(slug)
            return EngineHostTarget(
                runtime = EnginePluginRuntime.JVM,
                targets = targets,
            )
        }

        fun abiToTarget(abi: String): String? = when (abi.trim().lowercase()) {
            "arm64-v8a" -> "android-arm64"
            "x86_64" -> "android-x64"
            "armeabi-v7a" -> "android-arm32"
            "x86" -> "android-x86"
            else -> null
        }

        fun targetToAbi(target: String): String? = when (target.trim().lowercase()) {
            "android-arm64" -> "arm64-v8a"
            "android-x64" -> "x86_64"
            "android-arm32" -> "armeabi-v7a"
            "android-x86" -> "x86"
            else -> null
        }
    }
}

@Serializable
data class EnginePluginManifest(
    val schemaVersion: Int = 1,
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val apiVersion: Int = 1,
    val runtime: String = EnginePluginRuntime.DEX,
    val targets: List<String> = emptyList(),
    val abi: List<String> = emptyList(),
    val codeFile: String = "",
    val entryClass: String,
    val defaultConfig: Map<String, String> = emptyMap(),
    val files: Map<String, String> = emptyMap(),
) {
    val effectiveRuntime: String
        get() = runtime.trim().lowercase().ifEmpty { EnginePluginRuntime.DEX }

    val effectiveCodeFile: String
        get() = codeFile.trim().ifEmpty {
            if (effectiveRuntime == EnginePluginRuntime.JVM) "engine.jar" else "classes.dex"
        }
}

@Serializable
data class EnginePluginArtifact(
    val runtime: String = "",
    val downloadUrl: String = "",
    val sha256: String = "",
    val size: Long = 0L,
) {
    fun effectiveRuntime(fallbackKey: String): String {
        val explicit = runtime.trim().lowercase()
        if (explicit.isNotEmpty()) return explicit
        val key = fallbackKey.trim().lowercase()
        return when {
            key == EnginePluginRuntime.JVM -> EnginePluginRuntime.JVM
            key == EnginePluginRuntime.DEX -> EnginePluginRuntime.DEX
            key.startsWith("android-") -> EnginePluginRuntime.DEX
            key.startsWith("macos-") || key.startsWith("windows-") || key.startsWith("linux-") ->
                EnginePluginRuntime.JVM
            else -> ""
        }
    }
}

@Serializable
data class EnginePluginVersionEntry(
    val version: String,
    val downloadUrl: String = "",
    val sha256: String = "",
    val size: Long = 0L,
    val apiVersion: Int? = null,
    val minAppVersionCode: Int? = null,
    val changelog: String = "",
    val releasedAt: String = "",
    val artifacts: Map<String, EnginePluginArtifact> = emptyMap(),
) {
    /**
     * Resolves the best matching artifact for [hostTarget]:
     * 1. Exact target key match (e.g. `macos-arm64`, `android-arm64`)
     * 2. Generic runtime key fallback (`jvm` or `dex`)
     * 3. Legacy v1 flat `downloadUrl` fallback (Android `dex` only when [artifacts] is empty)
     */
    fun resolveArtifact(hostTarget: EngineHostTarget): EnginePluginArtifact? {
        if (artifacts.isNotEmpty()) {
            val normalized = artifacts.entries.associate { (k, v) -> k.trim().lowercase() to v }
            for (targetKey in hostTarget.targets) {
                val key = targetKey.trim().lowercase()
                val candidate = normalized[key] ?: continue
                if (candidate.downloadUrl.isBlank()) continue
                val effRuntime = candidate.effectiveRuntime(key)
                if (effRuntime == hostTarget.runtime) {
                    return candidate.copy(runtime = effRuntime)
                }
            }
            val genericKey = hostTarget.runtime.trim().lowercase()
            val genericCandidate = normalized[genericKey]
            if (genericCandidate != null && genericCandidate.downloadUrl.isNotBlank()) {
                val effRuntime = genericCandidate.effectiveRuntime(genericKey)
                if (effRuntime == hostTarget.runtime) {
                    return genericCandidate.copy(runtime = effRuntime)
                }
            }
            return null
        }

        // Legacy v1 dlengine.json compatibility: top-level downloadUrl represents an Android DEX zip.
        if (downloadUrl.isNotBlank() && hostTarget.runtime == EnginePluginRuntime.DEX) {
            return EnginePluginArtifact(
                runtime = EnginePluginRuntime.DEX,
                downloadUrl = downloadUrl,
                sha256 = sha256,
                size = size,
            )
        }
        return null
    }
}

@Serializable
data class EnginePluginIndexEntry(
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val downloadUrl: String = "",
    val sha256: String = "",
    val size: Long = 0L,
    val iconUrl: String = "",
    val docsUrl: String = "",
    val docsLabel: String = "",
    val apiVersion: Int? = null,
    val minAppVersionCode: Int? = null,
    val versions: List<EnginePluginVersionEntry> = emptyList(),
) {
    /**
     * Returns all published versions sorted newest-first and deduplicated by version string.
     * Falls back to the legacy top-level fields when [versions] is absent.
     */
    fun effectiveVersions(): List<EnginePluginVersionEntry> {
        val raw = if (versions.isNotEmpty()) {
            versions
        } else {
            listOf(
                EnginePluginVersionEntry(
                    version = version,
                    downloadUrl = downloadUrl,
                    sha256 = sha256,
                    size = size,
                    apiVersion = apiVersion,
                    minAppVersionCode = minAppVersionCode,
                ),
            )
        }
        return raw
            .filter {
                it.version.isNotBlank() && (it.artifacts.isNotEmpty() || it.downloadUrl.isNotBlank())
            }
            .distinctBy { it.version.trim() }
            .sortedWith { a, b ->
                PluginIndexClient.comparePluginVersions(b.version, a.version)
            }
    }

    /**
     * Returns the highest version compatible with the current host API, version code, and target.
     */
    fun recommendedVersion(
        hostApiVersion: Int,
        hostVersionCode: Int,
        hostTarget: EngineHostTarget,
    ): EnginePluginVersionEntry? =
        effectiveVersions().firstOrNull { candidate ->
            isVersionCompatible(
                target = candidate,
                hostApiVersion = hostApiVersion,
                hostVersionCode = hostVersionCode,
                hostTarget = hostTarget,
            )
        }

    fun isApiAndAppCompatible(
        target: EnginePluginVersionEntry,
        hostApiVersion: Int,
        hostVersionCode: Int,
    ): Boolean = PluginIndexClient.isVersionCompatible(
        pluginApiVersion = target.apiVersion ?: apiVersion,
        pluginMinAppVersionCode = target.minAppVersionCode ?: minAppVersionCode,
        hostApiVersion = hostApiVersion,
        hostVersionCode = hostVersionCode,
    )

    fun isVersionCompatible(
        target: EnginePluginVersionEntry,
        hostApiVersion: Int,
        hostVersionCode: Int,
        hostTarget: EngineHostTarget,
    ): Boolean = isApiAndAppCompatible(target, hostApiVersion, hostVersionCode) &&
        target.resolveArtifact(hostTarget) != null
}

@Serializable
data class EnginePluginIndexDocument(
    val schemaVersion: Int = 1,
    val updatedAt: String = "",
    val plugins: List<EnginePluginIndexEntry> = emptyList(),
)

data class InstalledEnginePlugin(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    val activeVersion: String?,
    val pendingVersion: String?,
    val pendingUpdate: Boolean = false,
    val pendingRemoval: Boolean,
    val loaded: Boolean,
    val loadError: String? = null,
)

data class EnginePluginInstallResult(
    val id: String,
    val name: String,
    val version: String,
    val replacedExisting: Boolean,
)
