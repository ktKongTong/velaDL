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
    private val streamingStrategyChoices: List<EngineSettingChoice> =
        StreamingStrategy.entries.map {
            EngineSettingChoice(value = it.name, label = it.label, description = it.description)
        }

    private val ipv6ModeChoices: List<EngineSettingChoice> =
        Ipv6Mode.entries.map {
            EngineSettingChoice(value = it.name, label = it.label, description = it.description)
        }

    private val commonTransferGroup = EngineSettingGroup(
        id = "transfer",
        title = "连接与传输",
        subtitle = "按当前引擎命名空间独立保存",
        items = listOf(
            EngineSettingItem.IntRange(
                key = EngineSettingKeys.MAX_CONNECTIONS,
                title = "最大连接数",
                description = "控制单引擎允许建立的最大 Peer 连接数",
                defaultValue = AppSettings.DEFAULT_MAX_CONNECTIONS.toString(),
                min = 50,
                max = 2000,
                step = 50,
                requiredCapability = EngineCapability.MAX_CONNECTIONS,
            ),
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.SEQUENTIAL_STREAMING,
                title = "顺序下载",
                description = "优先拉取靠前分片以改善边下边播体验",
                defaultValue = "false",
                requiredCapability = EngineCapability.SEQUENTIAL_DOWNLOAD,
            ),
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.WEB_SEED_ENABLED,
                title = "WebSeed / HTTP 镜像加速",
                description = "允许从磁力 ws 参数或云端镜像地址并发拉取",
                defaultValue = "true",
                requiredCapability = EngineCapability.WEB_SEED,
            ),
            EngineSettingItem.Text(
                key = EngineSettingKeys.CLOUD_SEED_BASE_URL,
                title = "全局云端镜像根地址",
                description = "可选，作为任务未单独配置镜像时的 HTTP 加速基址",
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
                description = "启用分布式哈希表发现 Peer 与磁力元数据",
                defaultValue = "true",
                requiredCapability = EngineCapability.DHT,
            ),
            EngineSettingItem.Text(
                key = EngineSettingKeys.DHT_BOOTSTRAP_NODES,
                title = "DHT 引导节点",
                description = "逗号分隔的 host:port 节点列表",
                defaultValue = AppSettings.DEFAULT_DHT_BOOTSTRAP_NODES,
                multiline = true,
                requiredCapability = EngineCapability.DHT_BOOTSTRAP,
            ),
            EngineSettingItem.Action(
                key = EngineSettingKeys.NETWORK_DIAGNOSTICS,
                title = "网络与 DHT 诊断",
                description = "查看当前引擎 DHT 节点数与监听状态",
                actionLabel = "查看",
                requiredCapability = EngineCapability.NETWORK_DIAGNOSTICS,
            ),
        ),
    )

    private val libtorrentNetworkGroup = EngineSettingGroup(
        id = "network_tuning",
        title = "流式与协议调优",
        subtitle = "仅 libtorrent4j 原生支持",
        items = listOf(
            EngineSettingItem.SingleChoice(
                key = EngineSettingKeys.STREAMING_STRATEGY,
                title = "流媒体读取策略",
                description = "选择 16 KB 块级直出或严格整片 SHA-1 校验",
                defaultValue = StreamingStrategy.FAST_SUBPIECE.name,
                options = streamingStrategyChoices,
                requiredCapability = EngineCapability.STREAMING_STRATEGY,
            ),
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.PREFER_TCP_SPEED,
                title = "TCP 优先并发调度",
                description = "优先通过 TCP 建立高速连接以减少弱网抖动",
                defaultValue = "true",
                requiredCapability = EngineCapability.TCP_PRIORITY,
            ),
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.ENABLE_UTP,
                title = "启用 uTP",
                description = "允许基于 UDP 的 uTP 传输协议",
                defaultValue = "false",
                requiredCapability = EngineCapability.UTP,
            ),
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.FORCE_ENCRYPTION,
                title = "强制协议加密",
                description = "仅接受加密的 Peer 连接",
                defaultValue = "false",
                requiredCapability = EngineCapability.FORCE_ENCRYPTION,
            ),
            EngineSettingItem.SingleChoice(
                key = EngineSettingKeys.IPV6_MODE,
                title = "IPv6 监听策略",
                description = "支持智能公网探测、强制双栈、仅 IPv4 与仅 IPv6",
                defaultValue = Ipv6Mode.AUTO.name,
                options = ipv6ModeChoices,
                requiredCapability = EngineCapability.IPV6_POLICY,
            ),
        ),
    )

    private val anacrolixNetworkGroup = EngineSettingGroup(
        id = "network_tuning",
        title = "协议与安全",
        subtitle = "anacrolix/torrent 当前忽略 TCP 优先级、流媒体策略及完整 IPv6 探测监听",
        items = listOf(
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.ENABLE_UTP,
                title = "启用 uTP",
                description = "变更后将重启 Go 引擎会话生效",
                defaultValue = "false",
                requiredCapability = EngineCapability.UTP,
            ),
            EngineSettingItem.Toggle(
                key = EngineSettingKeys.FORCE_ENCRYPTION,
                title = "强制协议加密",
                description = "变更后将重启 Go 引擎会话生效",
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
        displayName = "libtorrent4j（默认 C++ 引擎）",
        shortLabel = "libtorrent4j",
        description = "支持 16 KB 块级直出、完整 IPv6 双栈探测与 DHT 路由缓存，综合兼容性与稳定性最佳",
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
        displayName = "anacrolix/torrent（Go 流式引擎）",
        shortLabel = "anacrolix",
        description = "原生 Responsive Reader 块级拉取与请求窃取，优先响应播放 Seek 偏移（实验）",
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
