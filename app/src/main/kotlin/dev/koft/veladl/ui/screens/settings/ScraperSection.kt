package dev.koft.veladl.ui.screens.settings

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import dev.koft.veladl.R
import dev.koft.veladl.domain.model.ScraperProviderKey
import dev.koft.veladl.domain.model.AppSettings
import kotlinx.coroutines.launch
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppSheetAction
import dev.koft.veladl.ui.components.LocalAppToastController
import dev.koft.veladl.ui.components.PrismSection
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.components.PrismText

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
    val uriHandler = LocalUriHandler.current

    val title: String
    val initialBaseUrl: String
    val initialToken: String
    val baseUrlLabel: String
    val baseUrlPlaceholder: String
    val hasTokenField: Boolean
    val tokenLabel: String
    val tokenPlaceholder: String
    val docLinkLabel: String
    val docUrl: String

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
            docLinkLabel = "查看 Metatube 文档"
            docUrl = "https://metatube-community.github.io/"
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
            docLinkLabel = "前往 Bangumi 主站"
            docUrl = "https://bgm.tv/"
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
            docLinkLabel = "查看 TMDB API 文档"
            docUrl = "https://developer.themoviedb.org/docs/getting-started"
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
            docLinkLabel = "查看 Cinemeta / Stremio 文档"
            docUrl = "https://github.com/Stremio/stremio-addon-sdk"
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
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .padding(horizontal = PrismSpacing.pageMargin)
                .padding(top = PrismSpacing.footerTopGap)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    runCatching { uriHandler.openUri(docUrl) }
                        .onFailure { toast?.show("无法打开文档链接") }
                },
        ) {
            Text(
                text = docLinkLabel,
                style = PrismText.footnote,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}
