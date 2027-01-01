package dev.koft.veladl.network

enum class NetworkType(val displayLabel: String) {
    NONE("未连接"),
    WIFI("Wi-Fi"),
    CELLULAR("移动网络"),
    OTHER("其他网络"),
}

data class NetworkSnapshot(
    val type: NetworkType,
    val isConnected: Boolean,
    val isMetered: Boolean,
) {
    val isCellular: Boolean
        get() = isConnected && type == NetworkType.CELLULAR

    val displayLabel: String
        get() = type.displayLabel

    companion object {
        val DISCONNECTED = NetworkSnapshot(
            type = NetworkType.NONE,
            isConnected = false,
            isMetered = false,
        )

        val DESKTOP_DEFAULT = NetworkSnapshot(
            type = NetworkType.WIFI,
            isConnected = true,
            isMetered = false,
        )
    }
}
