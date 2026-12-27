package dev.koft.veladl.data.engineplugin

import kotlinx.serialization.Serializable

@Serializable
data class EnginePluginManifest(
    val id: String,
    val name: String,
    val version: String,
    val description: String = "",
    val apiVersion: Int = 1,
    val abi: List<String> = emptyList(),
    val entryClass: String,
    val defaultConfig: Map<String, String> = emptyMap(),
    val files: Map<String, String> = emptyMap(),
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
