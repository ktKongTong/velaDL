package com.mgp.app.ui.screens.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.mgp.app.R
import com.mgp.app.data.prefs.ScraperProviderKey
import com.mgp.app.domain.model.AppSettings
import kotlinx.coroutines.launch
import com.mgp.app.ui.components.AppBottomSheet
import com.mgp.app.ui.components.AppSheetAction
import com.mgp.app.ui.components.LocalAppToastController
import com.mgp.app.ui.components.PrismSection

@Composable
private fun ProviderLogo(@DrawableRes resId: Int, contentDescription: String) {
    Image(
        painter = painterResource(id = resId),
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        modifier = Modifier
            .size(24.dp)
            .clip(RoundedCornerShape(5.dp)),
    )
}

@Composable
private fun logoResFor(provider: ScraperProviderKey): Int = when (provider) {
    ScraperProviderKey.METATUBE -> R.drawable.provider_metatube
    ScraperProviderKey.BANGUMI -> R.drawable.provider_bangumi
    ScraperProviderKey.IMDB -> R.drawable.provider_imdb
    ScraperProviderKey.TMDB -> R.drawable.provider_tmdb
}

@Composable
internal fun ScraperSectionCard(
    settings: AppSettings,
    onEditProvider: (ScraperProviderKey) -> Unit,
) {
    SettingsTonalCard {
        SettingsValueRow(
            title = "Metatube",
            leading = { ProviderLogo(logoResFor(ScraperProviderKey.METATUBE), "Metatube") },
            value = if (settings.metaTubeBaseUrl.isNotBlank()) "已配置" else "未配置",
            onClick = { onEditProvider(ScraperProviderKey.METATUBE) },
        )

        SettingsDivider(insetStartDp = 52)

        SettingsValueRow(
            title = "Bangumi",
            leading = { ProviderLogo(logoResFor(ScraperProviderKey.BANGUMI), "Bangumi") },
            value = "默认",
            onClick = { onEditProvider(ScraperProviderKey.BANGUMI) },
        )

        SettingsDivider(insetStartDp = 52)

        SettingsValueRow(
            title = "TMDB",
            leading = { ProviderLogo(logoResFor(ScraperProviderKey.TMDB), "TMDB") },
            value = if (settings.tmdbApiKey.isNotBlank()) "已配置 Key" else "未配置 Key",
            onClick = { onEditProvider(ScraperProviderKey.TMDB) },
        )

        SettingsDivider(insetStartDp = 52)

        SettingsValueRow(
            title = "IMDb",
            leading = { ProviderLogo(logoResFor(ScraperProviderKey.IMDB), "IMDb") },
            value = "默认",
            onClick = { onEditProvider(ScraperProviderKey.IMDB) },
        )
    }
}

@Composable
internal fun ScraperProviderSheet(
    provider: ScraperProviderKey,
    settings: AppSettings,
    onSave: (baseUrl: String, token: String) -> Unit,
    onProbe: suspend (baseUrl: String, token: String) -> Result<String>,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toast = LocalAppToastController.current

    val title: String
    val initialBaseUrl: String
    val initialToken: String
    val baseUrlLabel: String
    val baseUrlPlaceholder: String
    val hasTokenField: Boolean
    val tokenLabel: String
    val tokenPlaceholder: String
    val footerText: String

    when (provider) {
        ScraperProviderKey.METATUBE -> {
            title = "Metatube"
            initialBaseUrl = settings.metaTubeBaseUrl
            initialToken = settings.metaTubeToken
            baseUrlLabel = "服务地址"
            baseUrlPlaceholder = "https://metatube.example.com"
            hasTokenField = true
            tokenLabel = "Bearer Token"
            tokenPlaceholder = "可选（无鉴权时留空）"
            footerText = "用于成人影视元数据（番号识别、封面代理、评分与演员）。需指定 metatube-server 地址，未配置时不参与刮削。"
        }
        ScraperProviderKey.BANGUMI -> {
            title = "Bangumi"
            initialBaseUrl = settings.bangumiBaseUrl
            initialToken = settings.bangumiToken
            baseUrlLabel = "接口地址"
            baseUrlPlaceholder = "https://api.bgm.tv"
            hasTokenField = true
            tokenLabel = "Access Token"
            tokenPlaceholder = "可选（留空匿名访问）"
            footerText = "用于番剧元数据（简介、评分、封面、集数）。Access Token 可选，留空则匿名访问。"
        }
        ScraperProviderKey.TMDB -> {
            title = "TMDB"
            initialBaseUrl = settings.tmdbBaseUrl
            initialToken = settings.tmdbApiKey
            baseUrlLabel = "接口地址"
            baseUrlPlaceholder = "https://api.themoviedb.org/3"
            hasTokenField = true
            tokenLabel = "API Key"
            tokenPlaceholder = "填入 TMDB API Key 或 v4 Token"
            footerText = "用于电影与剧集中文元数据（简介、评分、海报）。填写 API Key（或 v4 长 Token）后优先使用 TMDB，未配置或未命中时自动回退 IMDb。"
        }
        ScraperProviderKey.IMDB -> {
            title = "IMDb"
            initialBaseUrl = settings.imdbCinemetaBaseUrl
            initialToken = ""
            baseUrlLabel = "Cinemeta 地址"
            baseUrlPlaceholder = "https://v3-cinemeta.strem.io"
            hasTokenField = false
            tokenLabel = ""
            tokenPlaceholder = ""
            footerText = "用于电影与剧集元数据（IMDb 评分、简介、封面），默认使用免 Key 的 IMDb Suggestion + Cinemeta 服务，作为 TMDB 的后备源。"
        }
    }

    var baseUrl by remember(provider) { mutableStateOf(initialBaseUrl) }
    var token by remember(provider) { mutableStateOf(initialToken) }
    var probing by remember { mutableStateOf(false) }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        onLeadingClick = onDismiss,
        title = title,
        actions = listOf(
            AppSheetAction(
                icon = Icons.Rounded.NetworkCheck,
                description = "测试连接",
                enabled = !probing && (provider == ScraperProviderKey.BANGUMI || provider == ScraperProviderKey.IMDB ||
                    (provider == ScraperProviderKey.METATUBE && baseUrl.isNotBlank()) ||
                    (provider == ScraperProviderKey.TMDB && token.isNotBlank())),
                isLoading = probing,
                onClick = {
                    if (probing) return@AppSheetAction
                    if (provider == ScraperProviderKey.METATUBE && baseUrl.trim().isBlank()) {
                        toast?.show("请先填写 Metatube 服务地址")
                        return@AppSheetAction
                    }
                    if (provider == ScraperProviderKey.TMDB && token.trim().isBlank()) {
                        toast?.show("请先填写 TMDB API Key")
                        return@AppSheetAction
                    }
                    scope.launch {
                        probing = true
                        onProbe(baseUrl.trim(), token.trim())
                            .onSuccess { msg -> toast?.show(msg) }
                            .onFailure { err ->
                                toast?.show("连接失败：${err.message?.takeIf { it.isNotBlank() } ?: "请检查地址与网络"}")
                            }
                        probing = false
                    }
                },
            ),
            AppSheetAction(
                icon = Icons.Rounded.Check,
                description = "保存",
                onClick = {
                    onSave(baseUrl.trim(), token.trim())
                },
            ),
        ),
    ) {
        PrismSection(
            title = "常规",
            isFirst = true,
            footer = footerText,
        ) {
            textFieldRow(
                title = baseUrlLabel,
                value = baseUrl,
                placeholder = baseUrlPlaceholder,
                isUrl = true,
                onValueChange = { baseUrl = it },
            )

            if (hasTokenField) {
                textFieldRow(
                    title = tokenLabel,
                    value = token,
                    placeholder = tokenPlaceholder,
                    isSecret = true,
                    onValueChange = { token = it },
                )
            }
        }
    }
}
