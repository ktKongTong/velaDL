package dev.koft.veladl.engine

/**
 * Accurate descriptors for the built-in engines bundled directly with the host app.
 * Third-party / optional engines supply their own descriptor via dynamic engine plugins.
 */
object BuiltinEngineDescriptors {
    val libtorrent: EngineDescriptor = EngineDescriptor(
        id = EngineId.LIBTORRENT,
        supportedProtocols = setOf(ProtocolFamily.TORRENT),
        displayName = "libtorrent4j",
        shortLabel = "libtorrent4j",
        description = "默认开源引擎，稳定均衡",
        badge = "默认",
        isExperimental = false,
        capabilities = EngineCapability.entries.toSet(),
    )

    val anacrolix: EngineDescriptor = EngineDescriptor(
        id = EngineId.ANACROLIX,
        supportedProtocols = setOf(ProtocolFamily.TORRENT),
        displayName = "anacrolix",
        shortLabel = "anacrolix",
        description = "实验性引擎，拖动进度条更快",
        badge = "实验",
        isExperimental = true,
        capabilities = setOf(
            EngineCapability.CONCURRENT_LIMIT,
            EngineCapability.SPEED_LIMIT,
            EngineCapability.MAX_CONNECTIONS,
            EngineCapability.RANGE_STREAMING,
            EngineCapability.SEQUENTIAL_DOWNLOAD,
            EngineCapability.WEB_SEED,
            EngineCapability.CLOUD_MIRROR,
            EngineCapability.CUSTOM_TRACKERS,
            EngineCapability.TRACKER_SUBSCRIPTION,
            EngineCapability.DHT,
            EngineCapability.DHT_BOOTSTRAP,
            EngineCapability.UTP,
            EngineCapability.FORCE_ENCRYPTION,
            EngineCapability.NETWORK_DIAGNOSTICS,
            EngineCapability.METADATA_PREVIEW,
            EngineCapability.TORRENT_FILE_PARSE,
        ),
    )
}
