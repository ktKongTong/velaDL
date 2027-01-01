package dev.koft.veladl.ui.screens.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AltRoute
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import dev.koft.veladl.ui.platform.LocalPlatformActions
import dev.koft.veladl.ui.platform.VelaAppBuildInfo
import dev.koft.veladl.ui.platform.platformAppIconBackgroundColor
import dev.koft.veladl.ui.platform.platformAppIconPainter
import dev.koft.veladl.data.update.AppReleaseInfo
import dev.koft.veladl.data.update.AppUpdateInstallState
import dev.koft.veladl.domain.model.UpdateChannel
import dev.koft.veladl.domain.model.formatBytes
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppDetailScaffold
import dev.koft.veladl.ui.components.LocalAppToastController
import dev.koft.veladl.ui.components.PrismCorner
import dev.koft.veladl.ui.components.PrismSpacing
import dev.koft.veladl.ui.components.PrismSurfaceLevel
import dev.koft.veladl.ui.components.PrismText
import dev.koft.veladl.ui.components.liquid.LiquidMenuItem
import dev.koft.veladl.ui.components.liquid.LiquidSwitch
import dev.koft.veladl.ui.components.liquid.LocalLiquidMenuController
import dev.koft.veladl.ui.components.prismSurfaceColor

@Composable
internal fun OtherSectionCard(
    versionName: String,
    hasUpdate: Boolean = false,
    onOpenBackup: () -> Unit = {},
    onOpenAbout: () -> Unit,
) {
    SettingsTonalCard {
        SettingsValueRow(
            title = "备份与恢复",
            icon = Icons.Rounded.CloudSync,
            value = "本地 / WebDAV",
            onClick = onOpenBackup,
        )
        SettingsDivider(insetStartDp = 52)
        SettingsValueRow(
            title = "关于",
            icon = Icons.Rounded.Info,
            value = if (hasUpdate) "有新版本" else "v$versionName",
            valueColor = if (hasUpdate) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            onClick = onOpenAbout,
        )
    }
}

@Composable
internal fun AboutDetailScreen(
    autoCheckUpdate: Boolean,
    updateChannel: UpdateChannel,
    isCheckingUpdate: Boolean,
    availableUpdate: AppReleaseInfo?,
    onToggleAutoCheckUpdate: (Boolean) -> Unit,
    onSelectUpdateChannel: (UpdateChannel) -> Unit,
    onCheckForUpdate: () -> Unit,
    onOpenAvailableUpdate: (AppReleaseInfo) -> Unit,
    onBack: () -> Unit,
) {
    val actions = LocalPlatformActions.current
    val uriHandler = LocalUriHandler.current
    val toast = LocalAppToastController.current
    val liquidMenu = LocalLiquidMenuController.current
    var channelAnchor by remember { mutableStateOf(Rect.Zero) }
    val buildInfo = VelaAppBuildInfo.current
    val installedVersionLabel = remember(buildInfo) {
        buildInfo.releaseTag.trim().ifEmpty { "v${buildInfo.versionName}" }
    }
    val versionCopyText = remember(buildInfo, installedVersionLabel) {
        buildString {
            append("velaDL ")
            append(installedVersionLabel)
            append(" (")
            append(buildInfo.versionCode)
            append(") · ")
            append(buildInfo.buildType)
            if (buildInfo.platformSummary.isNotBlank()) {
                append(" · ")
                append(buildInfo.platformSummary)
            }
        }
    }
    val repoUrl = "https://github.com/${buildInfo.githubUpdateRepo}"
    val issuesUrl = "$repoUrl/issues"
    val docsUrl = "https://veladl.koft.dev"
    val telegramUrl = "https://t.me/vela_downloader"
    val qqGroupUrl = "https://qm.qq.com/q/jn9csUbcIw"

    fun openExternalUrl(url: String) {
        if (!actions.openUrl(url)) {
            runCatching { uriHandler.openUri(url) }
                .onFailure { toast?.show("无法打开浏览器") }
        }
    }

    fun copyText(label: String, text: String, toastMessage: String) {
        actions.copyText(text = text, label = label)
        toast?.show(toastMessage)
    }

    val cardColor = prismSurfaceColor(PrismSurfaceLevel.card)
    val iconBgColor = prismSurfaceColor(PrismSurfaceLevel.block)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val dividerColor = onSurface.copy(alpha = 0.08f)

    AppDetailScaffold(
        title = "关于",
        onBack = onBack,
    ) { topContentPadding, _ ->
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                top = topContentPadding + 12.dp,
                bottom = navBottom + 48.dp,
            ),
        ) {
            item(key = "hero") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Surface(
                        shape = RoundedCornerShape(22.dp),
                        color = platformAppIconBackgroundColor(),
                        shadowElevation = 2.dp,
                        modifier = Modifier.size(84.dp),
                    ) {
                        platformAppIconPainter()?.let { iconPainter ->
                            Image(
                                painter = iconPainter,
                                contentDescription = "velaDL",
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer {
                                        scaleX = 1.32f
                                        scaleY = 1.32f
                                    },
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "velaDL",
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        color = onSurface,
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .clickable {
                                    copyText(
                                        label = "version",
                                        text = versionCopyText,
                                        toastMessage = "已复制版本信息",
                                    )
                                },
                        ) {
                            Text(
                                text = installedVersionLabel,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(cardColor),
                        ) {
                            Text(
                                text = if (buildInfo.buildType.equals("debug", ignoreCase = true)) "Debug" else "Release",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "轻量级 Android 多源搜索与多引擎下载器，支持边下边播与元数据刮削。",
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                        color = onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 12.dp),
                    )

                    Spacer(modifier = Modifier.height(20.dp))

                    Surface(
                        shape = CircleShape,
                        color = cardColor,
                        shadowElevation = 0.dp,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = !isCheckingUpdate, onClick = onCheckForUpdate),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
                        ) {
                            if (isCheckingUpdate) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = onSurface,
                                )
                                Text(
                                    text = "检查中…",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                    color = onSurface,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    tint = onSurface,
                                    modifier = Modifier.size(18.dp),
                                )
                                Text(
                                    text = "检查更新",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                    color = onSurface,
                                )
                            }
                        }
                    }
                }
            }

            item(key = "update_section") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(modifier = Modifier.height(28.dp))
                    Text(
                        text = "更新",
                        style = PrismText.header,
                        color = onSurfaceVariant,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = PrismSpacing.pageMargin)
                            .clip(RoundedCornerShape(PrismCorner.listGroup))
                            .background(cardColor),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onToggleAutoCheckUpdate(!autoCheckUpdate) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(iconBgColor),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Update,
                                    contentDescription = null,
                                    tint = onSurfaceVariant,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                            Text(
                                text = "自动检查更新",
                                style = MaterialTheme.typography.bodyLarge,
                                color = onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            LiquidSwitch(
                                checked = autoCheckUpdate,
                                onCheckedChange = onToggleAutoCheckUpdate,
                            )
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 68.dp, end = 16.dp)
                                .height(0.5.dp)
                                .background(dividerColor),
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { channelAnchor = it.boundsInRoot() }
                                .clickable {
                                    if (channelAnchor != Rect.Zero) {
                                        liquidMenu?.show(
                                            anchorBoundsInRoot = channelAnchor,
                                            alignEnd = true,
                                            items = UpdateChannel.entries.map { channel ->
                                                LiquidMenuItem(
                                                    label = channel.label,
                                                    selected = channel == updateChannel,
                                                    onClick = { onSelectUpdateChannel(channel) },
                                                )
                                            },
                                        )
                                    }
                                }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(iconBgColor),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.AltRoute,
                                    contentDescription = null,
                                    tint = onSurfaceVariant,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                            Text(
                                text = "更新渠道",
                                style = MaterialTheme.typography.bodyLarge,
                                color = onSurface,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = updateChannel.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                                Icon(
                                    imageVector = Icons.Rounded.UnfoldMore,
                                    contentDescription = null,
                                    tint = onSurfaceVariant.copy(alpha = 0.72f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }

                        if (availableUpdate != null) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 68.dp, end = 16.dp)
                                    .height(0.5.dp)
                                    .background(dividerColor),
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenAvailableUpdate(availableUpdate) }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.NewReleases,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "发现新版本 ${availableUpdate.tagName}",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = if (availableUpdate.isPrerelease) {
                                            "点击查看 Nightly 更新说明并前往下载"
                                        } else {
                                            "点击查看更新说明并前往下载"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Rounded.ChevronRight,
                                    contentDescription = null,
                                    tint = onSurfaceVariant.copy(alpha = 0.72f),
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }

            item(key = "more_section") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(modifier = Modifier.height(24.dp))
                    Text(
                        text = "更多",
                        style = PrismText.header,
                        color = onSurfaceVariant,
                        modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 8.dp),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = PrismSpacing.pageMargin)
                            .clip(RoundedCornerShape(PrismCorner.listGroup))
                            .background(cardColor),
                    ) {
                        val links = listOf(
                            Triple("项目", "github.com/${buildInfo.githubUpdateRepo}", repoUrl to Icons.Rounded.Code),
                            Triple("文档", "veladl.koft.dev", docsUrl to Icons.AutoMirrored.Rounded.MenuBook),
                            Triple("Telegram", "t.me/vela_downloader", telegramUrl to Icons.AutoMirrored.Rounded.Send),
                            Triple("QQ 群", "499185186", qqGroupUrl to Icons.Rounded.Groups),
                            Triple("问题反馈", "github.com/${buildInfo.githubUpdateRepo}/issues", issuesUrl to Icons.Rounded.BugReport),
                        )
                        links.forEachIndexed { index, (title, subtitle, urlAndIcon) ->
                            val (url, icon) = urlAndIcon
                            if (index > 0) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 68.dp, end = 16.dp)
                                        .height(0.5.dp)
                                        .background(dividerColor),
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { openExternalUrl(url) }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(iconBgColor),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = icon,
                                        contentDescription = null,
                                        tint = onSurfaceVariant,
                                        modifier = Modifier.size(19.dp),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = title,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = subtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                Icon(
                                    imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                    contentDescription = null,
                                    tint = onSurfaceVariant.copy(alpha = 0.72f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AppUpdateSheet(
    release: AppReleaseInfo,
    installState: AppUpdateInstallState = AppUpdateInstallState.Idle,
    onStartDownload: () -> Unit = {},
    onRetryInstall: (java.io.File) -> Unit = {},
    onOpenPermissionSettings: () -> Unit = {},
    onIgnore: () -> Unit,
    onDismiss: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val toast = LocalAppToastController.current
    val cardColor = prismSurfaceColor(PrismSurfaceLevel.card)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant

    fun openUrl(url: String) {
        runCatching { uriHandler.openUri(url) }
            .onFailure { toast?.show("无法打开浏览器") }
    }

    val installedVersionLabel = remember {
        VelaAppBuildInfo.current.let { info ->
            info.releaseTag.trim().ifEmpty { "v${info.versionName}" }
        }
    }
    val hasApkUrl = release.apkDownloadUrls.isNotEmpty()
    val showReleasePageButton = release.htmlUrl.isNotBlank() &&
        release.htmlUrl != release.preferredDownloadUrl

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = "发现新版本",
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = PrismSpacing.pageMargin)
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Text(
                        text = "$installedVersionLabel → ${release.tagName}",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
                if (release.isPrerelease) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.secondaryContainer),
                    ) {
                        Text(
                            text = "Nightly",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                release.apkSizeBytes?.takeIf { it > 0L }?.let { bytes ->
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(cardColor),
                    ) {
                        Text(
                            text = formatBytes(bytes),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(cardColor)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (release.title.isNotBlank() && release.title != release.tagName) {
                    Text(
                        text = release.title,
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = onSurface,
                    )
                }
                if (release.releaseNotes.isNotBlank()) {
                    val safeUriHandler = remember(uriHandler, toast) {
                        object : UriHandler {
                            override fun openUri(uri: String) {
                                openUrl(uri)
                            }
                        }
                    }
                    CompositionLocalProvider(LocalUriHandler provides safeUriHandler) {
                        Markdown(
                            content = release.releaseNotes,
                            colors = markdownColor(
                                text = onSurfaceVariant,
                                codeBackground = MaterialTheme.colorScheme.surfaceContainerHighest,
                                inlineCodeBackground = MaterialTheme.colorScheme.surfaceContainerHighest,
                                dividerColor = MaterialTheme.colorScheme.outlineVariant,
                            ),
                            typography = markdownTypography(
                                h1 = MaterialTheme.typography.titleMedium.copy(
                                    color = onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                h2 = MaterialTheme.typography.titleSmall.copy(
                                    color = onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                h3 = MaterialTheme.typography.bodyLarge.copy(
                                    color = onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                h4 = MaterialTheme.typography.bodyMedium.copy(
                                    color = onSurface,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                paragraph = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                ordered = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                bullet = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                list = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                                inlineCode = MaterialTheme.typography.bodySmall.copy(
                                    color = onSurface,
                                    fontFamily = FontFamily.Monospace,
                                ),
                                textLink = TextLinkStyles(
                                    style = SpanStyle(
                                        color = MaterialTheme.colorScheme.primary,
                                        textDecoration = TextDecoration.Underline,
                                    ),
                                ),
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    Text(
                        text = "前往 GitHub Release 查看本次更新详情。",
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
                        color = onSurfaceVariant,
                    )
                }
            }

            when (installState) {
                is AppUpdateInstallState.Downloading -> {
                    val progress = if (installState.totalBytes > 0L) {
                        (installState.downloadedBytes.toFloat() / installState.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        null
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (progress != null) {
                            LinearProgressIndicator(
                                progress = { progress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                        val baseLabel = if (installState.totalBytes > 0L) {
                            "正在下载 ${formatBytes(installState.downloadedBytes)} / ${formatBytes(installState.totalBytes)}"
                        } else {
                            "正在下载 ${formatBytes(installState.downloadedBytes)}"
                        }
                        val label = if (installState.sourceCount > 1 && !installState.sourceHost.isNullOrBlank()) {
                            "$baseLabel · ${installState.sourceHost} (${installState.sourceIndex}/${installState.sourceCount})"
                        } else {
                            baseLabel
                        }
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant,
                        )
                    }
                }

                is AppUpdateInstallState.Verifying -> {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = "正在校验安装包 SHA-256…",
                            style = MaterialTheme.typography.bodySmall,
                            color = onSurfaceVariant,
                        )
                    }
                }

                is AppUpdateInstallState.NeedsInstallPermission -> {
                    Text(
                        text = "下载完成，请先允许 velaDL 安装未知应用后再继续安装。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Button(
                        onClick = onOpenPermissionSettings,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("前往授权", modifier = Modifier.padding(vertical = 4.dp))
                    }
                    TextButton(
                        onClick = { onRetryInstall(installState.apkFile) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("已授权，立即安装")
                    }
                }

                is AppUpdateInstallState.ReadyToInstall -> {
                    Button(
                        onClick = { onRetryInstall(installState.apkFile) },
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("重新拉起安装器", modifier = Modifier.padding(vertical = 4.dp))
                    }
                }

                is AppUpdateInstallState.Failed -> {
                    Text(
                        text = installState.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Button(
                        onClick = if (hasApkUrl) onStartDownload else ({ openUrl(release.preferredDownloadUrl) }),
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (hasApkUrl) "重试下载" else "前往浏览器下载",
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                }

                is AppUpdateInstallState.Idle -> {
                    Button(
                        onClick = if (hasApkUrl) onStartDownload else ({ openUrl(release.preferredDownloadUrl) }),
                        shape = CircleShape,
                        enabled = release.preferredDownloadUrl.isNotBlank(),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = if (hasApkUrl) "立即下载并安装" else "前往浏览器下载",
                            modifier = Modifier.padding(vertical = 4.dp),
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onIgnore) {
                    Text("忽略此版本", color = onSurfaceVariant)
                }
                if (showReleasePageButton || hasApkUrl) {
                    TextButton(onClick = { openUrl(release.htmlUrl.ifBlank { release.preferredDownloadUrl }) }) {
                        Text("打开发布页", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
