package com.mgp.app.engine

/**
 * Accurate descriptors for the built-in engines, aligned with actual runtime behavior in
 * `TorrentEngineManager` (`libtorrent4j`), `AnacrolixEngineManager` (`anacrolix/torrent`), and
 * `ExternalEngineManager` (`external-engine-sdk` / `libexternal_sdk.so`).
 */
object BuiltinEngineDescriptors {
    val libtorrent: EngineDescriptor = EngineDescriptor(
        id = EngineId.LIBTORRENT,
        supportedProtocols = setOf(ProtocolFamily.TORRENT),
        displayName = "libtorrent4j",
        shortLabel = "libtorrent4j",
        description = "稳定均衡，推荐日常使用",
        badge = "默认",
        isExperimental = false,
        capabilities = EngineCapability.entries.toSet(),
    )

    /**
     * `external-engine-sdk` (`libexternal_sdk.so` v9 arm64 thin wrapper `XlEngine`):
     * - Exposes native `getLocalUrl` for direct local playback (`StreamUrlProvider`) and
     *   supports `readRange` via `Proxy.NO_PROXY` OkHttp fallback.
     * - Does NOT expose piece-level scheduling, sequential mode, web-seed/cloud mirror,
     *   custom/subscribed trackers, DHT config, connection limits, uTP, encryption, or IPv6 policy.
     */
    val external: EngineDescriptor = EngineDescriptor(
        id = EngineId.EXTERNAL,
        supportedProtocols = setOf(ProtocolFamily.TORRENT),
        displayName = "外部引擎",
        shortLabel = "外部引擎",
        description = "实验性引擎，支持 P2P/CDN 加速与本地直链边下边播",
        badge = "实验",
        isExperimental = true,
        capabilities = setOf(
            EngineCapability.CONCURRENT_LIMIT,
            EngineCapability.SPEED_LIMIT,
            EngineCapability.RANGE_STREAMING,
            EngineCapability.NETWORK_DIAGNOSTICS,
            EngineCapability.METADATA_PREVIEW,
            EngineCapability.TORRENT_FILE_PARSE,
        ),
    )

    /**
     * `anacrolix/torrent` (Go/gomobile):
     * - Ignores `preferTcpSpeed` (`TCP_PRIORITY`) and `streamingStrategy` (`STREAMING_STRATEGY`).
     * - Only maps `Ipv6Mode.IPV4_ONLY` to `disableIpv6` and does no live IPv6 probe or bound
     *   endpoint reporting, so it does NOT declare `IPV6_POLICY`.
     */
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
