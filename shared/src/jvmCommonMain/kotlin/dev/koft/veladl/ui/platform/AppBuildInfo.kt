package dev.koft.veladl.ui.platform

/**
 * Platform-independent build metadata replacing direct `BuildConfig` references in shared UI.
 */
data class AppBuildInfo(
    val versionName: String = "0.1.0",
    val versionCode: Int = 1,
    val buildType: String = "release",
    val releaseTag: String = "",
    val githubUpdateRepo: String = "ktKongTong/velaDL",
    val pluginIndexUrl: String = "https://veladl.koft.dev/plugins/search.json",
    val enginePluginIndexUrl: String = "https://veladl.koft.dev/plugins/dlengine.json",
    val releaseR2BaseUrl: String = "https://veladl.koft.dev/releases",
    val platformSummary: String = "",
)

object VelaAppBuildInfo {
    @Volatile
    var current: AppBuildInfo = AppBuildInfo()
}
