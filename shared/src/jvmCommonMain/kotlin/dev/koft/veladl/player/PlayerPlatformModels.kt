package dev.koft.veladl.player

data class InstalledVideoPlayer(
    val packageName: String,
    val label: String,
)

sealed interface PlayerLaunchResult {
    data object Launched : PlayerLaunchResult
    data class NotFound(val message: String = "未找到可用的外置播放器") : PlayerLaunchResult
}
