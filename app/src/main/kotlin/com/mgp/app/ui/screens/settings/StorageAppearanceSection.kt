package com.mgp.app.ui.screens.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.mgp.app.domain.model.DownloadStorageMode
import com.mgp.app.download.DownloadTaskManager

@Composable
internal fun StorageAppearanceSectionHeader() {
    SettingsSectionHeader(title = "存储与外观")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StorageAppearanceSectionCard(
    storageMode: DownloadStorageMode,
    hasAllFilesAccess: Boolean,
    dynamicColorEnabled: Boolean,
    onSelectStorageMode: (DownloadStorageMode) -> Unit,
    onRequestStoragePermission: () -> Unit,
    onToggleDynamicColor: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val resolvedDirPath = remember(context, storageMode, hasAllFilesAccess) {
        DownloadTaskManager.resolveAndroidDownloadDirectory(context, storageMode).absolutePath
    }

    SettingsTonalCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(text = "下载保存位置", style = MaterialTheme.typography.titleSmall)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                DownloadStorageMode.entries.forEach { mode ->
                    val shortLabel = when (mode) {
                        DownloadStorageMode.PRIVATE -> "应用私有目录（推荐）"
                        DownloadStorageMode.PUBLIC_DOWNLOAD -> "公共 Download/mgp"
                    }
                    FilterChip(
                        selected = storageMode == mode,
                        onClick = { onSelectStorageMode(mode) },
                        shape = CircleShape,
                        label = { Text(shortLabel, maxLines = 1, softWrap = false) },
                    )
                }
            }
            Text(
                text = resolvedDirPath,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = if (storageMode == DownloadStorageMode.PUBLIC_DOWNLOAD && !hasAllFilesAccess) {
                    "需授权，暂存私有目录"
                } else {
                    when (storageMode) {
                        DownloadStorageMode.PRIVATE -> "无需权限，读写更快"
                        DownloadStorageMode.PUBLIC_DOWNLOAD -> "可在文件管理器查看"
                    }
                },
                style = MaterialTheme.typography.labelSmall,
                color = if (storageMode == DownloadStorageMode.PUBLIC_DOWNLOAD && !hasAllFilesAccess) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        }

        SettingsDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                Text(
                    text = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        "所有文件访问权限"
                    } else {
                        "存储读写权限"
                    },
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = when {
                        hasAllFilesAccess -> "已授权"
                        storageMode == DownloadStorageMode.PUBLIC_DOWNLOAD -> "请授权以写入公共目录"
                        else -> "切换公共目录时需要"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FilledTonalButton(
                onClick = onRequestStoragePermission,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(34.dp),
            ) {
                Text(if (hasAllFilesAccess) "已授权" else "去授权", maxLines = 1, softWrap = false)
            }
        }

        SettingsDivider()

        SettingsToggleRow(
            title = "Material You 动态取色",
            subtitle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                "跟随壁纸配色"
            } else {
                "需 Android 12+"
            },
            checked = dynamicColorEnabled,
            onCheckedChange = onToggleDynamicColor,
            modifier = Modifier.padding(vertical = 2.dp),
        )
    }
}
