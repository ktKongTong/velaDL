package com.mgp.app.ui.screens.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.ui.screens.SourceProbeState

@Composable
internal fun SourcesSectionHeader(
    enabledCount: Int,
    totalCount: Int,
    isBatchProbing: Boolean,
    onTestAll: () -> Unit,
    onAddSource: () -> Unit,
) {
    SettingsSectionHeader(
        title = "搜索源与镜像",
        countBadge = "$enabledCount/$totalCount",
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedButton(
                    onClick = onTestAll,
                    enabled = enabledCount > 0 && !isBatchProbing,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    if (isBatchProbing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Icon(Icons.Rounded.NetworkCheck, contentDescription = null, modifier = Modifier.size(15.dp))
                    }
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("测速", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                }
                FilledTonalButton(
                    onClick = onAddSource,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("添加源", style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
                }
            }
        },
    )
}

@Composable
internal fun SourcesSectionCard(
    sources: List<SearchSource>,
    defaultSourcesById: Map<String, SearchSource>,
    probeStates: Map<String, SourceProbeState>,
    onEditSource: (SearchSource) -> Unit,
    onRemoveSource: (String) -> Unit,
    onToggleSource: (String, Boolean) -> Unit,
    onSetAllEnabled: (Boolean) -> Unit,
    onResetSources: () -> Unit,
) {
    SettingsTonalCard(
        verticalSpacing = 0,
        contentPaddingHorizontal = 16,
        contentPaddingVertical = 10,
    ) {
        sources.forEachIndexed { index, source ->
            val defaultSource = defaultSourcesById[source.id]
            val isBuiltin = defaultSource != null
            val isCustomMirror = defaultSource != null && source.baseUrl != defaultSource.baseUrl
            val probe = probeStates[source.id]

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(MaterialTheme.shapes.small)
                    .clickable { onEditSource(source) }
                    .padding(vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = source.name,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!isBuiltin) {
                            SettingsStatusPill(
                                text = "自定义",
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        } else if (isCustomMirror) {
                            SettingsStatusPill(
                                text = "镜像",
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        when (probe) {
                            SourceProbeState.Probing -> Text(
                                text = "检测中...",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            is SourceProbeState.Ok -> Text(
                                text = "${probe.latencyMs}ms",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            is SourceProbeState.Failed -> Text(
                                text = "不可用",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                            null -> Unit
                        }
                    }
                    Text(
                        text = source.baseUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(
                    onClick = { onEditSource(source) },
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(Icons.Rounded.Edit, contentDescription = "编辑镜像", modifier = Modifier.size(18.dp))
                }
                if (!isBuiltin) {
                    IconButton(
                        onClick = { onRemoveSource(source.id) },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除", modifier = Modifier.size(18.dp))
                    }
                }
                Switch(
                    checked = source.enabled,
                    onCheckedChange = { onToggleSource(source.id, it) },
                )
            }
            if (index < sources.lastIndex) {
                SettingsDivider()
            }
        }

        SettingsDivider(modifier = Modifier.padding(top = 4.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val allEnabled = sources.isNotEmpty() && sources.all { it.enabled }
            TextButton(
                onClick = { onSetAllEnabled(!allEnabled) },
                enabled = sources.isNotEmpty(),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(
                    text = if (allEnabled) "全部停用" else "全部启用",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            TextButton(
                onClick = onResetSources,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = "恢复默认源",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}
