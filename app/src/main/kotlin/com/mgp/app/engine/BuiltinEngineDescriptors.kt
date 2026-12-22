package com.mgp.app.engine

import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.Ipv6Mode
import com.mgp.app.domain.model.StreamingStrategy
import com.mgp.app.domain.model.TorrentEngineType

/**
 * Standard setting keys shared across built-in engine descriptors and [EngineConfigStore].
 */
object EngineSettingKeys {
    const val MAX_CONNECTIONS = "max_connections"
    const val DOWNLOAD_LIMIT_KBPS = "download_limit_kbps"
    const val UPLOAD_LIMIT_KBPS = "upload_limit_kbps"
    const val SEQUENTIAL_STREAMING = "sequential_streaming"
    const val STREAMING_STRATEGY = "streaming_strategy"
    const val WEB_SEED_ENABLED = "web_seed_enabled"
    const val CLOUD_SEED_BASE_URL = "cloud_seed_base_url"
    const val PREFER_TCP_SPEED = "prefer_tcp_speed"
    const val ENABLE_UTP = "enable_utp"
    const val FORCE_ENCRYPTION = "force_encryption"
    const val IPV6_MODE = "ipv6_mode"
    const val DHT_ENABLED = "dht_enabled"
    const val DHT_BOOTSTRAP_NODES = "dht_bootstrap_nodes"
    const val NETWORK_DIAGNOSTICS = "network_diagnostics"
}

/**
 * Accurate descriptors for the built-in engines, aligned with actual runtime behavior in
 * `TorrentEngineManager` (`libtorrent4j`) and `AnacrolixEngineManager` (`anacrolix/torrent`).
 */
object BuiltinEngineDescriptors {
    private val streamingStrategyChoices: List<EngineSettingChoice> = listOf(
        EngineSettingChoice(
            value = StreamingStrategy.FAST_SUBPIECE.name,
            label = "极速（推荐）",
            description = "边下边播响应更快",
        ),
        EngineSettingChoice(
            value = StreamingStrategy.STRICT_PIECE.name,
            label = "严格校验",
            description = "校验完成后再播放，更稳",
        ),
    )

    private val ipv6ModeChoices: List<EngineSettingChoice> = listOf(
        EngineSettingChoice(
            value = Ipv6Mode.AUTO.name,
            label = "智能（推荐）",
            description = "有可用 IPv6 时自动启用",
        ),
        EngineSettingChoice(
            value = Ipv6Mode.DUAL_STACK.name,
            label = "强制双栈",
            description = "同时使用 IPv4 与 IPv6",
        ),
        EngineSettingChoice(
            value = Ipv6Mode.IPV4_ONLY.name,
            label = "仅 IPv4",
            description = "IPv6 网络不稳时选择",
        ),
        EngineSettingChoice(
            value = Ipv6Mode.IPV6_ONLY.name,
            label = "仅 IPv6",
            description = "仅连接 IPv6 节点",
        ),
    )

    private val commonTransferGroup = EngineSettingGroup(
        id = "transfer",
        title = "连接与传输",
        items = listOf(
            EngineSettingItem.IntRange(
                key = EngineSettingKeys.MAX_CONNECTIONS,
                title = "最大连接数",
                description = "最多同时建立的连接数",
                defaultValue = AppSettings.DEFAULT_MAX_CONNECTIONS.toString(),
                min = 50,
                max = 2000,
                step = 50,
                requiredCapability = EngineCapability.MAX_CONNECTIONS,
            ),
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.SEQUENTIAL_STREAMING,
                title = "顺序下载",
                description = "优先下载靠前分片",
                defaultValue = "false",
                requiredCapability = EngineCapability.SEQUENTIAL_DOWNLOAD,
            ),
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.WEB_SEED_ENABLED,
                title = "WebSeed 加速",
                description = "使用 HTTP 镜像辅助加速",
                defaultValue = "true",
                requiredCapability = EngineCapability.WEB_SEED,
            ),
            EngineSettingItem.Text(
                key = EngineSettingKeys.CLOUD_SEED_BASE_URL,
                title = "云端加速根地址",
                description = "可选，HTTP 镜像根目录",
                defaultValue = "",
                placeholder = "https://example.com/seeds",
                requiredCapability = EngineCapability.CLOUD_MIRROR,
            ),
        ),
    )

    private val commonDiscoveryGroup = EngineSettingGroup(
        id = "discovery",
        title = "节点发现与诊断",
        items = listOf(
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.DHT_ENABLED,
                title = "启用 DHT",
                description = "无 Tracker 时寻找节点",
                defaultValue = "true",
                requiredCapability = EngineCapability.DHT,
            ),
            EngineSettingItem.Text(
                key = EngineSettingKeys.DHT_BOOTSTRAP_NODES,
                title = "DHT 引导节点",
                description = "逗号分隔的 host:port",
                defaultValue = AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES,
                multiline = true,
                requiredCapability = EngineCapability.DHT_BOOTSTRAP,
            ),
            EngineSettingItem.Action(
                key = EngineSettingKeys.NETWORK_DIAGNOSTICS,
                title = "网络诊断",
                description = "查看 DHT 与监听状态",
                actionLabel = "查看",
                requiredCapability = EngineCapability.NETWORK_DIAGNOSTICS,
            ),
        ),
    )

    private val libtorrentNetworkGroup = EngineSettingGroup(
        id = "network_tuning",
        title = "流式与协议调优",
        items = listOf(
            EngineSettingItem.SingleChoice(
                key = EngineSettingKeys.STREAMING_STRATEGY,
                title = "流媒体读取策略",
                description = "极速响应或严格校验",
                defaultValue = StreamingStrategy.FAST_SUBPIECE.name,
                options = streamingStrategyChoices,
                requiredCapability = EngineCapability.STREAMING_STRATEGY,
            ),
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.PREFER_TCP_SPEED,
                title = "TCP 优先",
                description = "减少弱网波动",
                defaultValue = "true",
                requiredCapability = EngineCapability.TCP_PRIORITY,
            ),
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.ENABLE_UTP,
                title = "启用 uTP",
                description = "NAT 穿透困难时开启",
                defaultValue = "false",
                requiredCapability = EngineCapability.UTP,
            ),
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.FORCE_ENCRYPTION,
                title = "强制协议加密",
                description = "仅接受加密连接",
                defaultValue = "false",
                requiredCapability = EngineCapability.FORCE_ENCRYPTION,
            ),
            EngineSettingItem.SingleChoice(
                key = EngineSettingKeys.IPV6_MODE,
                title = "IPv6 网络策略",
                description = "选择 IPv4 / IPv6 策略",
                defaultValue = Ipv6Mode.AUTO.name,
                options = ipv6ModeChoices,
                requiredCapability = EngineCapability.IPV6_POLICY,
            ),
        ),
    )

    private val anacrolixNetworkGroup = EngineSettingGroup(
        id = "network_tuning",
        title = "协议与安全",
        items = listOf(
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.ENABLE_UTP,
                title = "启用 uTP",
                description = "NAT 穿透困难时开启",
                defaultValue = "false",
                requiredCapability = EngineCapability.UTP,
            ),
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.FORCE_ENCRYPTION,
                title = "强制协议加密",
                description = "仅接受加密连接",
                defaultValue = "false",
                requiredCapability = EngineCapability.FORCE_ENCRYPTION,
            ),
        ),
    )

    /**
     * `libtorrent4j` implements all capabilities declared in [EngineCapability].
     */
    val libtorrent: EngineDescriptor = EngineDescriptor(
        id = EngineId.LIBTORRENT,
        displayName = "libtorrent4j",
        shortLabel = "libtorrent4j",
        description = "稳定均衡，推荐日常使用",
        badge = "默认",
        isExperimental = false,
        capabilities = EngineCapability.entries.toSet(),
        settingGroups = listOf(
            commonTransferGroup,
            libtorrentNetworkGroup,
            commonDiscoveryGroup,
        ),
    )

    /**
     * `anacrolix/torrent` (Go/gomobile):
     * - Ignores `preferTcpSpeed` (`TCP_PRIORITY`) and `streamingStrategy` (`STREAMING_STRATEGY`)
     *   in `AnacrolixEngineManager.updateNetworkConfig`.
     * - Only maps `Ipv6Mode.IPV4_ONLY` to `disableIpv6` and reports `0.0.0.0:<port>` with no
     *   live IPv6 probe or bound endpoint list, so it does NOT declare full `IPV6_POLICY`.
     */
    val anacrolix: EngineDescriptor = EngineDescriptor(
        id = EngineId.ANACROLIX,
        displayName = "anacrolix",
        shortLabel = "anacrolix",
        description = "实验性引擎，拖动进度条更快",
        badge = "实验",
        isExperimental = true,
        capabilities = setOf(
            EngineCapability.CONCURRENT_LIMIT,
            EngineCapability.SPEED_LIMIT,
            EngineCapability.MAX_CONNECTIONS,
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
        settingGroups = listOf(
            commonTransferGroup,
            anacrolixNetworkGroup,
            commonDiscoveryGroup,
        ),
    )

    val allBuiltinDescriptors: List<EngineDescriptor> = listOf(libtorrent, anacrolix)

    fun descriptorFor(type: TorrentEngineType): EngineDescriptor = when (type) {
        TorrentEngineType.LIBTORRENT -> libtorrent
        TorrentEngineType.ANACROLIX -> anacrolix
    }

    fun isCapabilitySupported(
        engineType: TorrentEngineType,
        capability: EngineCapability,
    ): Boolean = descriptorFor(engineType).supports(capability)
}
