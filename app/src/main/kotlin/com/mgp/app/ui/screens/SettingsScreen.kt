package com.mgp.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Sensors
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mgp.app.domain.model.AppSettings
import com.mgp.app.domain.model.SearchSource
import com.mgp.app.domain.model.SearchSourceType
import com.mgp.app.domain.repository.SettingsRepository
import com.mgp.app.player.ExternalPlayerLauncher
import com.mgp.app.player.InstalledPlayer
import com.mgp.app.server.LocalStreamServer
import com.mgp.app.server.StreamServerStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.koin.androidx.compose.koinViewModel
import java.util.UUID

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val installedPlayers: List<InstalledPlayer> = emptyList(),
    val streamStatus: StreamServerStatus = StreamServerStatus(),
)

class SettingsViewModel(
    private val appContext: Context,
    private val settingsRepository: SettingsRepository,
    localStreamServer: LocalStreamServer,
) : ViewModel() {
    private val playersFlow = MutableStateFlow(ExternalPlayerLauncher.queryInstalledPlayers(appContext))

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settings,
        playersFlow,
        localStreamServer.status,
    ) { settings, players, stream ->
        SettingsUiState(
            settings = settings,
            installedPlayers = players,
            streamStatus = stream,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(),
    )

    fun refreshPlayers() {
        playersFlow.value = ExternalPlayerLauncher.queryInstalledPlayers(appContext)
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setDynamicColorEnabled(enabled) }
    }

    fun setSequentialStreaming(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setSequentialStreaming(enabled) }
    }

    fun setPreferredPlayer(packageName: String) {
        viewModelScope.launch { settingsRepository.setPreferredPlayerPackage(packageName) }
    }

    fun toggleSource(sourceId: String, enabled: Boolean) {
        viewModelScope.launch {
            val next = uiState.value.settings.sources.map { s ->
                if (s.id == sourceId) s.copy(enabled = enabled) else s
            }
            settingsRepository.saveSources(next)
        }
    }

    fun updateSourceUrl(sourceId: String, baseUrl: String, apiKey: String) {
        viewModelScope.launch {
            val next = uiState.value.settings.sources.map { s ->
                if (s.id == sourceId) s.copy(baseUrl = baseUrl.trim(), apiKey = apiKey.trim()) else s
            }
            settingsRepository.saveSources(next)
        }
    }

    fun addCustomSource(name: String, type: SearchSourceType, baseUrl: String, apiKey: String) {
        if (name.isBlank() || baseUrl.isBlank()) return
        viewModelScope.launch {
            val next = uiState.value.settings.sources + SearchSource(
                id = "custom_${UUID.randomUUID().toString().take(8)}",
                name = name.trim(),
                type = type,
                baseUrl = baseUrl.trim(),
                apiKey = apiKey.trim(),
                enabled = true,
            )
            settingsRepository.saveSources(next)
        }
    }

    fun removeSource(sourceId: String) {
        viewModelScope.launch {
            val next = uiState.value.settings.sources.filterNot { it.id == sourceId }
            settingsRepository.saveSources(next)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    contentPadding: PaddingValues,
    viewModel: SettingsViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = uiState.settings

    var hasAllFilesAccess by remember { mutableStateOf(Environment.isExternalStorageManager()) }
    var editingSource by remember { mutableStateOf<SearchSource?>(null) }
    var showAddSourceDialog by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasAllFilesAccess = Environment.isExternalStorageManager()
                viewModel.refreshPlayers()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp),
        contentPadding = PaddingValues(
            top = contentPadding.calculateTopPadding() + 14.dp,
            bottom = contentPadding.calculateBottomPadding(),
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = "设置",
                style = MaterialTheme.typography.displaySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "搜索源与镜像",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                FilledTonalButton(
                    onClick = { showAddSourceDialog = true },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp),
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("添加源", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
        }

        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    settings.sources.forEach { source ->
                        val isBuiltin = source.id in setOf(
                            "knaben", "torrentscsv", "yts", "nyaa", "sukebei", "tpb10", "mikan", "acgrip", "apibay",
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = source.name,
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = source.baseUrl,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { editingSource = source }) {
                                Icon(Icons.Rounded.Edit, contentDescription = "编辑镜像", modifier = Modifier.size(18.dp))
                            }
                            if (!isBuiltin) {
                                IconButton(onClick = { viewModel.removeSource(source.id) }) {
                                    Icon(Icons.Rounded.DeleteOutline, contentDescription = "删除", modifier = Modifier.size(18.dp))
                                }
                            }
                            Switch(
                                checked = source.enabled,
                                onCheckedChange = { viewModel.toggleSource(source.id, it) },
                            )
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "播放与流服务",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "默认外置播放器",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "点击播放时通过本地 HTTP 流拉起外置播放器",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = settings.preferredPlayerPackage.isBlank(),
                            onClick = { viewModel.setPreferredPlayer("") },
                            shape = CircleShape,
                            leadingIcon = if (settings.preferredPlayerPackage.isBlank()) {
                                { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                            } else {
                                null
                            },
                            label = { Text("跟随系统", maxLines = 1) },
                        )
                        uiState.installedPlayers.forEach { player ->
                            val selected = settings.preferredPlayerPackage == player.packageName
                            FilterChip(
                                selected = selected,
                                onClick = { viewModel.setPreferredPlayer(player.packageName) },
                                shape = CircleShape,
                                leadingIcon = if (selected) {
                                    { Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else {
                                    null
                                },
                                label = { Text(player.label, maxLines = 1) },
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "本地 HTTP 流服务",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = if (uiState.streamStatus.running) {
                                    "127.0.0.1:${uiState.streamStatus.port} · 随机 Token 鉴权"
                                } else {
                                    "127.0.0.1 · 播放时自动拉起"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(
                            imageVector = Icons.Rounded.Sensors,
                            contentDescription = null,
                            tint = if (uiState.streamStatus.running) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "顺序分片优先下载",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                text = "优先下载首尾关键元数据，支持随时拖放",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.sequentialStreaming,
                            onCheckedChange = viewModel::setSequentialStreaming,
                        )
                    }
                }
            }
        }

        item {
            Text(
                text = "存储与外观",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }

        item {
            Card(
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "下载保存目录", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "${settings.downloadSubDir}/",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "所有文件访问权限", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = if (hasAllFilesAccess) "已授权，可直接写入公共 Download/mgp/" else "未授权，暂存应用私有目录",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        FilledTonalButton(
                            onClick = {
                                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                                    data = Uri.parse("package:${context.packageName}")
                                }
                                runCatching { context.startActivity(intent) }.onFailure {
                                    context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                                }
                            },
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Text(if (hasAllFilesAccess) "已授权" else "去授权", maxLines = 1)
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "Material You 动态取色", style = MaterialTheme.typography.titleSmall)
                            Text(
                                text = "跟随 Android 12+ 壁纸提取色调",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.dynamicColorEnabled,
                            onCheckedChange = viewModel::setDynamicColor,
                        )
                    }
                }
            }
        }
    }

    editingSource?.let { src ->
        var urlInput by remember(src.id) { mutableStateOf(src.baseUrl) }
        var keyInput by remember(src.id) { mutableStateOf(src.apiKey) }
        AlertDialog(
            onDismissRequest = { editingSource = null },
            title = { Text("编辑 ${src.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("Base URL / 镜像地址") },
                        singleLine = true,
                    )
                    if (src.type == SearchSourceType.TORZNAB_RSS) {
                        OutlinedTextField(
                            value = keyInput,
                            onValueChange = { keyInput = it },
                            label = { Text("API Key（可选）") },
                            singleLine = true,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.updateSourceUrl(src.id, urlInput, keyInput)
                        editingSource = null
                    },
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { editingSource = null }) {
                    Text("取消")
                }
            },
        )
    }

    if (showAddSourceDialog) {
        var nameInput by remember { mutableStateOf("") }
        var urlInput by remember { mutableStateOf("") }
        var keyInput by remember { mutableStateOf("") }
        var selectedType by remember { mutableStateOf(SearchSourceType.TORZNAB_RSS) }

        AlertDialog(
            onDismissRequest = { showAddSourceDialog = false },
            title = { Text("添加自定义源") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = selectedType == SearchSourceType.TORZNAB_RSS,
                            onClick = { selectedType = SearchSourceType.TORZNAB_RSS },
                            label = { Text("Torznab") },
                        )
                        FilterChip(
                            selected = selectedType == SearchSourceType.NYAA_RSS,
                            onClick = { selectedType = SearchSourceType.NYAA_RSS },
                            label = { Text("RSS") },
                        )
                    }
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("名称（如 Jackett）") },
                        singleLine = true,
                    )
                    OutlinedTextField(
                        value = urlInput,
                        onValueChange = { urlInput = it },
                        label = { Text("接口地址") },
                        singleLine = true,
                    )
                    if (selectedType == SearchSourceType.TORZNAB_RSS) {
                        OutlinedTextField(
                            value = keyInput,
                            onValueChange = { keyInput = it },
                            label = { Text("API Key（可选）") },
                            singleLine = true,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.addCustomSource(nameInput, selectedType, urlInput, keyInput)
                        showAddSourceDialog = false
                    },
                    enabled = nameInput.isNotBlank() && urlInput.isNotBlank(),
                ) {
                    Text("添加")
                }
            },
            dismissButton = {
                TextButton(onClick = { showAddSourceDialog = false }) {
                    Text("取消")
                }
            },
        )
    }
}
