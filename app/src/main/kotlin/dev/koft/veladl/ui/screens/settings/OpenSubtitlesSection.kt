package dev.koft.veladl.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import dev.koft.veladl.domain.model.AppSettings
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppSheetAction
import dev.koft.veladl.ui.components.LocalAppToastController
import dev.koft.veladl.ui.components.PrismSection
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.components.PrismText
import kotlinx.coroutines.launch

@Composable
internal fun OpenSubtitlesConfigSheet(
    settings: AppSettings,
    onSave: (apiKey: String, username: String, password: String) -> Unit,
    onProbe: suspend (apiKey: String, username: String, password: String) -> Result<String>,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val toast = LocalAppToastController.current
    val uriHandler = LocalUriHandler.current

    var apiKey by remember { mutableStateOf(settings.openSubtitlesApiKey) }
    var username by remember { mutableStateOf(settings.openSubtitlesUsername) }
    var password by remember { mutableStateOf(settings.openSubtitlesPassword) }
    var probing by remember { mutableStateOf(false) }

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
                enabled = !probing && apiKey.isNotBlank(),
                isLoading = probing,
                onClick = {
                    if (probing) return@AppSheetAction
                    if (apiKey.trim().isBlank()) {
                        toast?.show("请先填写 OpenSubtitles API Key")
                        return@AppSheetAction
                    }
                    scope.launch {
                        probing = true
                        onProbe(apiKey.trim(), username.trim(), password)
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
                    onSave(apiKey.trim(), username.trim(), password)
                },
            ),
        ),
    ) {
        PrismSection(
            title = "接口鉴权",
            isFirst = true,
            footer = "仅填 API Key 时为匿名模式（每日 5 次下载）；填写账号可享账号额度（免费 20 次/天，VIP 1000 次/天）。密码不会写入 WebDAV 备份。",
        ) {
            textFieldRow(
                title = "API Key",
                value = apiKey,
                placeholder = "在 OpenSubtitles 后台创建 Consumer",
                isSecret = true,
                onValueChange = { apiKey = it },
            )
            textFieldRow(
                title = "用户名",
                value = username,
                placeholder = "可选（留空走匿名模式）",
                onValueChange = { username = it },
            )
            textFieldRow(
                title = "密码",
                value = password,
                placeholder = "可选（与用户名配套）",
                isSecret = true,
                onValueChange = { password = it },
            )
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
                    runCatching { uriHandler.openUri("https://www.opensubtitles.com/consumers") }
                        .onFailure { toast?.show("无法打开链接") }
                },
        ) {
            Text(
                text = "前往 OpenSubtitles 申请 API Key",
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
