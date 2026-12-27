package dev.koft.veladl.engine

import dev.koft.veladl.domain.model.AppSettings

fun EngineNetworkConfig.Companion.fromSettings(
    settings: AppSettings,
    extraTrackers: List<String> = settings.effectiveTrackers,
): EngineNetworkConfig = EngineNetworkConfig(
    dhtEnabled = settings.dhtEnabled,
    dhtBootstrapNodes = settings.dhtBootstrapNodes,
    extraTrackers = extraTrackers,
    maxConnections = settings.maxConnections,
    downloadLimitKbps = settings.downloadLimitKbps,
    uploadLimitKbps = settings.uploadLimitKbps,
    preferTcpSpeed = settings.preferTcpSpeed,
    enableUtp = settings.enableUtp,
    forceEncryption = settings.forceEncryption,
    ipv6Mode = settings.ipv6Mode,
    streamingStrategy = settings.streamingStrategy,
    webSeedEnabled = settings.webSeedEnabled,
    cloudSeedBaseUrl = settings.cloudSeedBaseUrl,
)
