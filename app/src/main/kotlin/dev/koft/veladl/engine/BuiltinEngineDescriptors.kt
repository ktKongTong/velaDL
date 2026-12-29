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
}
