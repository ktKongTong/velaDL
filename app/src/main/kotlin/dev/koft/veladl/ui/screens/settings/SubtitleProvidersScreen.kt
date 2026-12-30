package dev.koft.veladl.ui.screens.settings

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudQueue
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.rounded.Translate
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.player.OnlineSubtitleProviderId
import dev.koft.veladl.player.OpenSubtitlesAuthMode
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppDetailScaffold
import dev.koft.veladl.ui.components.AppSheetAction
import dev.koft.veladl.ui.components.LocalAppToastController
import dev.koft.veladl.ui.components.PrismSection
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.components.PrismText
import kotlinx.coroutines.launch

@Composable
internal fun SubtitleProvidersDetailScreen(
    settings: AppSettings,
    onSaveOpenSubtitles: (authMode: String, apiKey: String, username: String, password: String) -> Unit,
    onProbeOpenSubtitles: suspend (authMode: String, apiKey: String, username: String, password: String) -> Result<String>,
    onSaveAssrtToken: (token: String) -> Unit,
    onProbeAssrtToken: suspend (token: String) -> Result<String>,
    onBack: () -> Unit,
) {
    val toast = LocalAppToastController.current
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    var editingProvider by remember { mutableStateOf<OnlineSubtitleProviderId?>(null) }

    AppDetailScaffold(
        title = "字幕",
        onBack = onBack,
    ) { topContentPadding, _ ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(
                top = topContentPadding + 8.dp,
                bottom = navBarBottom + 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item { SettingsSectionHeader(title = "字幕源") }
            item {
                SettingsTonalCard {
                    SettingsValueRow(
                        title = "迅雷",
                        icon = Icons.Rounded.CloudQueue,
                        subtitle = "内置公共搜索，免配置",
                        value = "内置",
                        showChevron = false,
                        enabled = false,
                        onClick = {},
                    )

                    SettingsDivider(insetStartDp = 52)

                    SettingsValueRow(
                        title = "OpenSubtitles",
                        icon = Icons.Rounded.Subtitles,
                        subtitle = "api.opensubtitles.com/api/v1",
                        value = if (settings.openSubtitlesApiKey.isNotBlank()) "已配置" else "未配置",
                        onClick = { editingProvider = OnlineSubtitleProviderId.OPENSUBTITLES },
                    )

                    SettingsDivider(insetStartDp = 52)

                    SettingsValueRow(
                        title = "ASSRT",
                        icon = Icons.Rounded.Translate,
                        subtitle = "api.assrt.net/v1（射手网）",
                        value = if (settings.assrtApiToken.isNotBlank()) "已配置" else "未配置",
                        onClick = { editingProvider = OnlineSubtitleProviderId.ASSRT },
                    )
                }
            }
        }
    }

    when (editingProvider) {
        OnlineSubtitleProviderId.OPENSUBTITLES -> {
            OpenSubtitlesConfigSheet(
                settings = settings,
                onSave = { authMode, apiKey, username, password ->
                    onSaveOpenSubtitles(authMode, apiKey, username, password)
                    editingProvider = null
                    toast?.show("已保存 OpenSubtitles 设置")
                },
                onProbe = onProbeOpenSubtitles,
                onDismiss = { editingProvider = null },
            )
        }
        OnlineSubtitleProviderId.ASSRT -> {
            AssrtConfigSheet(
                initialToken = settings.assrtApiToken,
                onSave = { token ->
                    onSaveAssrtToken(token)
                    editingProvider = null
                    toast?.show("已保存 ASSRT 设置")
                },
                onProbe = onProbeAssrtToken,
                onDismiss = { editingProvider = null },
            )
        }
        OnlineSubtitleProviderId.XUNLEI, null -> Unit
    }
}

@Composable
private fun OpenSubtitlesConfigSheet(
    settings: AppSettings,
    onSave: (authMode: String, apiKey: String, username: String, password: String) -> Unit,
    onProbe: suspend (authMode: String, apiKey: String, username: String, password: String) -> Result<String>,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toast = LocalAppToastController.current
    val uriHandler = LocalUriHandler.current

    var authMode by remember {
        mutableStateOf(
            OpenSubtitlesAuthMode.resolve(
                raw = settings.openSubtitlesAuthMode,
                username = settings.openSubtitlesUsername,
                password = settings.openSubtitlesPassword,
            ),
        )
    }
    var apiKey by remember { mutableStateOf(settings.openSubtitlesApiKey) }
    var username by remember { mutableStateOf(settings.openSubtitlesUsername) }
    var password by remember { mutableStateOf(settings.openSubtitlesPassword) }
    var probing by remember { mutableStateOf(false) }

    val canProbe = !probing && apiKey.isNotBlank() &&
        (authMode == OpenSubtitlesAuthMode.API_KEY || (username.isNotBlank() && password.isNotBlank()))

    AppBottomSheet(
        onDismissRequest = onDismiss,
        onLeadingClick = onDismiss,
        title = "OpenSubtitles",
        leadingIcon = Icons.Rounded.Close,
        leadingDescription = "关闭",
        actions = listOf(
            AppSheetAction(
                icon = Icons.Rounded.NetworkCheck,
                description = "测试连接",
                enabled = canProbe,
                isLoading = probing,
                onClick = {
                    if (probing) return@AppSheetAction
                    if (apiKey.trim().isBlank()) {
                        toast?.show("请先填写 OpenSubtitles API Key")
                        return@AppSheetAction
                    }
                    if (authMode == OpenSubtitlesAuthMode.ACCOUNT && (username.trim().isBlank() || password.isBlank())) {
                        toast?.show("请填写用户名和密码")
                        return@AppSheetAction
                    }
                    scope.launch {
                        probing = true
                        onProbe(authMode.wireValue, apiKey.trim(), username.trim(), password)
                            .onSuccess { msg -> toast?.show(msg) }
                            .onFailure { err ->
                                toast?.show(
                                    "连接失败：${err.message?.takeIf { it.isNotBlank() } ?: "请检查配置与网络"}",
                                )
                            }
                        probing = false
                    }
                },
            ),
            AppSheetAction(
                icon = Icons.Rounded.Check,
                description = "保存",
                onClick = {
                    onSave(authMode.wireValue, apiKey.trim(), username.trim(), password)
                },
            ),
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin)
                .padding(top = 6.dp, bottom = 4.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f))
                .padding(3.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            OpenSubtitlesAuthMode.entries.forEach { mode ->
                val selected = mode == authMode
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.surface
                            else Color.Transparent,
                        )
                        .clickable { authMode = mode }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = mode.label,
                        style = PrismText.subheadline.copy(
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        ),
                        color = if (selected) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        PrismSection(
            title = "鉴权凭据",
            isFirst = false,
            footer = "OpenSubtitles REST v1（https://api.opensubtitles.com/api/v1）所有接口（含登录）均要求 API Key；账号仅用于叠加提升下载额度。密码不会写入 WebDAV 备份。",
            modifier = Modifier.animateContentSize(),
        ) {
            textFieldRow(
                title = "API Key",
                value = apiKey,
                placeholder = "在 OpenSubtitles 后台创建 Consumer",
                isSecret = true,
                onValueChange = { apiKey = it },
            )

            if (authMode == OpenSubtitlesAuthMode.ACCOUNT) {
                textFieldRow(
                    title = "用户名",
                    value = username,
                    placeholder = "OpenSubtitles 用户名",
                    onValueChange = { username = it },
                )
                textFieldRow(
                    title = "密码",
                    value = password,
                    placeholder = "OpenSubtitles 密码",
                    isSecret = true,
                    onValueChange = { password = it },
                )
            }
        }

        ExternalDocLink(
            label = "前往 OpenSubtitles 申请 API Key",
            url = "https://www.opensubtitles.com/consumers",
            uriHandler = uriHandler,
            toast = toast,
        )
    }
}

@Composable
private fun AssrtConfigSheet(
    initialToken: String,
    onSave: (token: String) -> Unit,
    onProbe: suspend (token: String) -> Result<String>,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toast = LocalAppToastController.current
    val uriHandler = LocalUriHandler.current

    var token by remember { mutableStateOf(initialToken) }
    var probing by remember { mutableStateOf(false) }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        onLeadingClick = onDismiss,
        title = "ASSRT",
        leadingIcon = Icons.Rounded.Close,
        leadingDescription = "关闭",
        actions = listOf(
            AppSheetAction(
                icon = Icons.Rounded.NetworkCheck,
                description = "测试连接",
                enabled = !probing && token.isNotBlank(),
                isLoading = probing,
                onClick = {
                    if (probing) return@AppSheetAction
                    if (token.trim().isBlank()) {
                        toast?.show("请先填写 ASSRT API Token")
                        return@AppSheetAction
                    }
                    scope.launch {
                        probing = true
                        onProbe(token.trim())
                            .onSuccess { msg -> toast?.show(msg) }
                            .onFailure { err ->
                                toast?.show(
                                    "连接失败：${err.message?.takeIf { it.isNotBlank() } ?: "请检查 Token 与网络"}",
                                )
                            }
                        probing = false
                    }
                },
            ),
            AppSheetAction(
                icon = Icons.Rounded.Check,
                description = "保存",
                onClick = { onSave(token.trim()) },
            ),
        ),
    ) {
        PrismSection(
            title = "接口鉴权",
            isFirst = true,
            footer = "登录 assrt.net 后在用户面板获取 API Token。Token 不会写入 WebDAV 备份。",
        ) {
            textFieldRow(
                title = "API Token",
                value = token,
                placeholder = "32 位随机字母数字",
                isSecret = true,
                onValueChange = { token = it },
            )
        }

        ExternalDocLink(
            label = "前往 ASSRT 获取 API Token",
            url = "https://assrt.net/usercp.php",
            uriHandler = uriHandler,
            toast = toast,
        )
    }
}

@Composable
private fun ExternalDocLink(
    label: String,
    url: String,
    uriHandler: androidx.compose.ui.platform.UriHandler,
    toast: dev.koft.veladl.ui.components.AppToastController?,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(horizontal = PrismSpacing.pageMargin)
            .padding(top = PrismSpacing.footerTopGap)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                runCatching { uriHandler.openUri(url) }
                    .onFailure { toast?.show("无法打开链接") }
            },
    ) {
        Text(
            text = label,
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
