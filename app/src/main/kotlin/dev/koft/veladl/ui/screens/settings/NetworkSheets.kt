package dev.koft.veladl.ui.screens.settings

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.koft.veladl.data.remote.AppProxyConfig
import dev.koft.veladl.data.remote.AppProxyMode
import dev.koft.veladl.ui.components.AppBottomSheet
import dev.koft.veladl.ui.components.AppSheetAction
import dev.koft.veladl.ui.components.PrismSection

@Composable
internal fun DhtBootstrapSheet(
    rawNodes: String,
    onAddNodes: (String) -> Unit,
    onRemoveNode: (String) -> Unit,
    onResetDefault: () -> Unit,
    onDismiss: () -> Unit,
) {
    val nodes = remember(rawNodes) {
        rawNodes.split(',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
    }
    var showAddDialog by remember { mutableStateOf(false) }

    AppBottomSheet(
        onDismissRequest = onDismiss,
        title = "DHT 引导节点",
        actions = listOf(
            AppSheetAction(
                icon = Icons.Rounded.Restore,
                description = "恢复默认",
                onClick = onResetDefault,
            ),
            AppSheetAction(
                icon = Icons.Rounded.Add,
                description = "添加节点",
                onClick = { showAddDialog = true },
            ),
        ),
    ) {
        PrismSection(
            title = null,
            isFirst = true,
        ) {
            nodes.forEach { node ->
                actionRow(
                    title = node,
                    trailing = {
                        val deleteInteraction = remember { MutableInteractionSource() }
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = "删除",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(34.dp)
                                .clickable(
                                    interactionSource = deleteInteraction,
                                    indication = null,
                                ) { onRemoveNode(node) }
                                .padding(8.dp),
                        )
                    },
                    showChevron = false,
                    onClick = null,
                )
            }
            if (nodes.isEmpty()) {
                actionRow(title = "暂无节点", showChevron = false)
            }
        }
    }

    if (showAddDialog) {
        var input by remember { mutableStateOf("") }
        AppBottomSheet(
            onDismissRequest = { showAddDialog = false },
            onLeadingClick = { showAddDialog = false },
            title = "添加 DHT 节点",
            actions = listOf(
                AppSheetAction(
                    icon = Icons.Rounded.Check,
                    description = "添加",
                    enabled = input.isNotBlank(),
                    onClick = {
                        if (input.isNotBlank()) {
                            onAddNodes(input)
                            showAddDialog = false
                        }
                    },
                ),
            ),
        ) {
            PrismSection(title = null, isFirst = true) {
                textFieldRow(
                    title = "节点地址",
                    value = input,
                    placeholder = "host:port，支持逗号分隔",
                    onValueChange = { input = it },
                )
            }
        }
    }
}

private enum class ProxySubPage { Form, Protocol }

@Composable
internal fun SearchProxySheet(
    currentUrl: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val initial = remember(currentUrl) { AppProxyConfig.parse(currentUrl) ?: AppProxyConfig.DIRECT }
    var subPage by remember { mutableStateOf(ProxySubPage.Form) }
    var mode by remember(initial) { mutableStateOf(initial.mode) }
    var host by remember(initial) { mutableStateOf(initial.host) }
    var port by remember(initial) {
        mutableStateOf(if (initial.port in 1..65535) initial.port.toString() else "")
    }
    var authEnabled by remember(initial) { mutableStateOf(initial.hasAuth) }
    var username by remember(initial) { mutableStateOf(initial.username) }
    var password by remember(initial) { mutableStateOf(initial.password) }

    val focusManager = LocalFocusManager.current
    val portFocus = remember { FocusRequester() }
    val usernameFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }

    val resolvedConfig = remember(mode, host, port, authEnabled, username, password) {
        AppProxyConfig.fromParts(
            mode = mode,
            hostInput = host,
            portInput = port,
            authEnabled = authEnabled,
            username = username,
            password = password,
        )
    }
    val canSave = mode == AppProxyMode.DIRECT || (resolvedConfig != null && resolvedConfig.isEnabled)
    val portNumber = port.toIntOrNull()
    val isHostError = mode != AppProxyMode.DIRECT && host.isNotBlank() && !AppProxyConfig.isValidHostInput(host)
    val isPortError = mode != AppProxyMode.DIRECT && port.isNotBlank() && portNumber !in 1..65535
    val isUserMissing = mode != AppProxyMode.DIRECT &&
        authEnabled &&
        host.isNotBlank() &&
        portNumber in 1..65535 &&
        username.isBlank()
    val errorText = when {
        isHostError -> "请输入有效的主机名或 IP 地址"
        isPortError -> "端口范围需为 1 ~ 65535"
        isUserMissing -> "开启身份验证后请填写用户名"
        else -> null
    }

    fun applyPastedConfig(pasted: AppProxyConfig) {
        mode = pasted.mode
        host = pasted.host
        port = pasted.port.toString()
        if (pasted.hasAuth) {
            authEnabled = true
            username = pasted.username
            password = pasted.password
        }
    }

    val handleBack: () -> Unit = {
        if (subPage == ProxySubPage.Protocol) {
            subPage = ProxySubPage.Form
        } else {
            onDismiss()
        }
    }

    AppBottomSheet(
        onDismissRequest = handleBack,
        onLeadingClick = handleBack,
        title = if (subPage == ProxySubPage.Form) "代理" else "选择协议",
        pageKey = subPage.name,
        leadingIcon = if (subPage == ProxySubPage.Form) {
            Icons.Rounded.Close
        } else {
            Icons.AutoMirrored.Rounded.ArrowBack
        },
        leadingDescription = if (subPage == ProxySubPage.Form) "关闭" else "返回",
        actions = if (subPage == ProxySubPage.Form) {
            listOf(
                AppSheetAction(
                    icon = Icons.Rounded.Check,
                    description = "保存",
                    enabled = canSave,
                    highlighted = canSave,
                    onClick = {
                        if (canSave) {
                            onSave(resolvedConfig?.toUrlString().orEmpty())
                        }
                    },
                ),
            )
        } else {
            emptyList()
        },
    ) {
        when (subPage) {
            ProxySubPage.Form -> {
                PrismSection(
                    title = null,
                    isFirst = true,
                    footer = if (mode == AppProxyMode.DIRECT) "直连模式下不经过代理" else null,
                    modifier = Modifier.animateContentSize(),
                ) {
                    actionRow(
                        title = "协议",
                        value = mode.label,
                        showChevron = true,
                        onClick = {
                            focusManager.clearFocus()
                            subPage = ProxySubPage.Protocol
                        },
                    )
                    if (mode != AppProxyMode.DIRECT) {
                        textFieldRow(
                            title = "主机 / IP",
                            value = host,
                            placeholder = "127.0.0.1",
                            isUrl = true,
                            isError = isHostError,
                            imeAction = ImeAction.Next,
                            onImeAction = { portFocus.requestFocus() },
                            showClearButton = true,
                            onValueChange = { next ->
                                val pasted = AppProxyConfig.parsePastedLink(
                                    raw = next,
                                    fallbackMode = mode,
                                    isPasteLike = (next.length - host.length) >= 2,
                                )
                                if (pasted != null) {
                                    applyPastedConfig(pasted)
                                } else {
                                    host = next
                                }
                            },
                        )
                        textFieldRow(
                            title = "端口",
                            value = port,
                            placeholder = "7890",
                            isError = isPortError,
                            keyboardType = KeyboardType.Number,
                            imeAction = if (authEnabled) ImeAction.Next else ImeAction.Done,
                            onImeAction = {
                                if (authEnabled) usernameFocus.requestFocus() else focusManager.clearFocus()
                            },
                            focusRequester = portFocus,
                            onValueChange = { next ->
                                val pasted = AppProxyConfig.parsePastedLink(
                                    raw = next,
                                    fallbackMode = mode,
                                    isPasteLike = (next.length - port.length) >= 2,
                                )
                                if (pasted != null) {
                                    applyPastedConfig(pasted)
                                } else {
                                    port = next.filter { it.isDigit() }.take(5)
                                }
                            },
                        )
                    }
                }

                if (mode != AppProxyMode.DIRECT) {
                    PrismSection(
                        title = null,
                        isFirst = false,
                        footer = errorText ?: "支持粘贴完整链接自动拆分填充",
                        footerColor = if (errorText != null) MaterialTheme.colorScheme.error else null,
                        modifier = Modifier.animateContentSize(),
                    ) {
                        switchRow(
                            title = "身份验证",
                            checked = authEnabled,
                            onCheckedChange = { authEnabled = it },
                        )
                        if (authEnabled) {
                            textFieldRow(
                                title = "用户名",
                                value = username,
                                placeholder = "用户名",
                                isError = isUserMissing,
                                keyboardType = KeyboardType.Ascii,
                                imeAction = ImeAction.Next,
                                onImeAction = { passwordFocus.requestFocus() },
                                focusRequester = usernameFocus,
                                showClearButton = true,
                                onValueChange = { username = it },
                            )
                            textFieldRow(
                                title = "密码",
                                value = password,
                                placeholder = "密码",
                                isSecret = true,
                                keyboardType = KeyboardType.Password,
                                imeAction = ImeAction.Done,
                                onImeAction = { focusManager.clearFocus() },
                                focusRequester = passwordFocus,
                                onValueChange = { password = it },
                            )
                        }
                    }
                }
            }

            ProxySubPage.Protocol -> {
                val primaryColor = MaterialTheme.colorScheme.primary
                PrismSection(title = null, isFirst = true) {
                    AppProxyMode.entries.forEach { entry ->
                        actionRow(
                            title = entry.label,
                            subtitle = when (entry) {
                                AppProxyMode.DIRECT -> "不使用代理"
                                AppProxyMode.HTTP -> "HTTP 代理"
                                AppProxyMode.SOCKS5 -> "SOCKS5 代理"
                            },
                            value = if (mode == entry) "✓" else "",
                            valueColor = primaryColor,
                            showChevron = false,
                            onClick = {
                                mode = entry
                                subPage = ProxySubPage.Form
                            },
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}
