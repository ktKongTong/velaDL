package dev.koft.veladl.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicSecureTextField
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldDecorator
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.koft.veladl.ui.components.liquid.LiquidSwitch

@Composable
fun PrismListHeader(
    title: String,
    modifier: Modifier = Modifier,
    isFirst: Boolean = false,
    trailing: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                top = if (isFirst) 0.dp else PrismSpacing.sectionGap,
                bottom = PrismSpacing.headerBottomGap,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = PrismText.header,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
    }
}

internal sealed class PrismRowEntry {
    abstract val key: Any?

    class Standard(
        override val key: Any? = null,
        val rowModifier: Modifier = Modifier,
        val icon: String? = null,
        val leading: (@Composable () -> Unit)? = null,
        val title: String,
        val subtitle: String? = null,
        val trailingText: String? = null,
        val trailingColor: Color? = null,
        val trailing: (@Composable () -> Unit)? = null,
        val showChevron: Boolean = false,
        val chevronTintOverride: Color? = null,
        val enabled: Boolean = true,
        val onClick: (() -> Unit)? = null,
        val onLongClick: (() -> Unit)? = null,
        val onLongClickAt: ((androidx.compose.ui.geometry.Offset) -> Unit)? = null,
    ) : PrismRowEntry()

    class InlineTextField(
        override val key: Any? = null,
        val title: String,
        val value: String,
        val placeholder: String,
        val isSecret: Boolean,
        val keyboardType: KeyboardType,
        val onValueChange: (String) -> Unit,
        val isError: Boolean = false,
        val imeAction: ImeAction = ImeAction.Done,
        val onImeAction: (() -> Unit)? = null,
        val focusRequester: FocusRequester? = null,
        val showClearButton: Boolean = false,
    ) : PrismRowEntry()
}

class PrismGroupScope {
    internal val entries = mutableListOf<PrismRowEntry>()

    fun actionRow(
        title: String,
        icon: String? = null,
        leading: (@Composable () -> Unit)? = null,
        subtitle: String? = null,
        value: String? = null,
        valueColor: Color? = null,
        trailing: (@Composable () -> Unit)? = null,
        showChevron: Boolean = true,
        enabled: Boolean = true,
        modifier: Modifier = Modifier,
        key: Any? = null,
        onLongClick: (() -> Unit)? = null,
        onLongClickAt: ((androidx.compose.ui.geometry.Offset) -> Unit)? = null,
        onClick: (() -> Unit)? = null,
    ) {
        entries.add(
            PrismRowEntry.Standard(
                key = key,
                rowModifier = modifier,
                icon = icon,
                leading = leading,
                title = title,
                subtitle = subtitle,
                trailingText = value,
                trailingColor = valueColor,
                trailing = trailing,
                showChevron = showChevron && onClick != null,
                enabled = enabled,
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickAt = onLongClickAt,
            ),
        )
    }

    fun switchRow(
        title: String,
        checked: Boolean,
        onCheckedChange: (Boolean) -> Unit,
        icon: String? = null,
        subtitle: String? = null,
        enabled: Boolean = true,
        key: Any? = null,
    ) {
        entries.add(
            PrismRowEntry.Standard(
                key = key,
                icon = icon,
                title = title,
                subtitle = subtitle,
                showChevron = false,
                enabled = enabled,
                trailing = {
                    LiquidSwitch(
                        checked = checked,
                        onCheckedChange = onCheckedChange,
                        enabled = enabled,
                    )
                },
                onClick = { if (enabled) onCheckedChange(!checked) },
            ),
        )
    }

    fun textFieldRow(
        title: String,
        value: String,
        placeholder: String = "",
        isSecret: Boolean = false,
        isUrl: Boolean = false,
        isError: Boolean = false,
        keyboardType: KeyboardType = when {
            isUrl -> KeyboardType.Uri
            isSecret -> KeyboardType.Password
            else -> KeyboardType.Text
        },
        imeAction: ImeAction = ImeAction.Done,
        onImeAction: (() -> Unit)? = null,
        focusRequester: FocusRequester? = null,
        showClearButton: Boolean = false,
        onValueChange: (String) -> Unit,
    ) {
        entries.add(
            PrismRowEntry.InlineTextField(
                title = title,
                value = value,
                placeholder = placeholder,
                isSecret = isSecret,
                keyboardType = keyboardType,
                onValueChange = onValueChange,
                isError = isError,
                imeAction = imeAction,
                onImeAction = onImeAction,
                focusRequester = focusRequester,
                showClearButton = showClearButton,
            ),
        )
    }
}

@Composable
fun PrismGroup(
    modifier: Modifier = Modifier,
    content: PrismGroupScope.() -> Unit,
) {
    val scope = PrismGroupScope()
    scope.apply(content)
    val count = scope.entries.size
    if (count > 0) {

    val levelColor = prismSurfaceColor(LocalPrismSurfaceLevel.current.next)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    val separatorColor = onSurface.copy(alpha = 0.14f)
    val pageMargin = PrismSpacing.pageMargin

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        scope.entries.forEachIndexed { index, entry ->
            key(entry.key ?: index) {
            val interactionSource = remember { MutableInteractionSource() }
            val isPressed by interactionSource.collectIsPressedAsState()
            val shapeSpec = prismGroupItemShape(index, count)
            val shape = shapeSpec.shape()
            val isStandard = entry is PrismRowEntry.Standard
            val hasLeadingVisual = entry is PrismRowEntry.Standard && (entry.leading != null || entry.icon != null)
            val separatorInset = pageMargin +
                if (hasLeadingVisual) (PrismSpacing.leadingSlot + PrismSpacing.leadingTitleGap) else 0.dp

            // Separators stay static on press so item boundaries never shift during long-press.
            if (index > 0) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = separatorInset, end = pageMargin)
                        .height(0.5.dp)
                        .background(separatorColor),
                )
            }

            val stdEntry = entry as? PrismRowEntry.Standard
            val rowMod = stdEntry?.rowModifier ?: Modifier
            val lastDownInRow = remember(entry) { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
            val hasLongPos = stdEntry?.onLongClickAt != null
            val touchTrackerModifier = Modifier.pointerInput(hasLongPos) {
                if (!hasLongPos) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        event.changes.firstOrNull { it.pressed }?.let { change ->
                            lastDownInRow.value = change.position
                        }
                    }
                }
            }
            val baseModifier = Modifier
                .fillMaxWidth()
                .then(rowMod)
                .then(touchTrackerModifier)
                .then(
                    if (entry is PrismRowEntry.Standard && (entry.onClick != null || entry.onLongClick != null || entry.onLongClickAt != null)) {
                        Modifier.combinedClickable(
                            enabled = entry.enabled,
                            interactionSource = interactionSource,
                            indication = null,
                            onClick = { entry.onClick?.invoke() },
                            onLongClick = { entry.onLongClick?.invoke(); entry.onLongClickAt?.invoke(lastDownInRow.value) },
                        )
                    } else {
                        Modifier
                    },
                )

            val rowBackground = if (isPressed) {
                lerp(levelColor, onSurface, 0.06f)
            } else {
                levelColor
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(shape)
                    .background(rowBackground),
            ) {

                when (entry) {
                    is PrismRowEntry.Standard -> {
                        val enabled = entry.enabled
                        Row(
                            modifier = baseModifier
                                .heightIn(min = PrismSpacing.rowMinHeight)
                                .padding(
                                    start = PrismSpacing.rowHorizontalPadding,
                                    end = if (entry.showChevron) 12.dp else PrismSpacing.rowHorizontalPadding,
                                    top = if (entry.subtitle != null) PrismSpacing.rowTwoLineVPadding else PrismSpacing.rowSingleLineVPadding,
                                    bottom = if (entry.subtitle != null) PrismSpacing.rowTwoLineVPadding else PrismSpacing.rowSingleLineVPadding,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(
                                if (hasLeadingVisual) PrismSpacing.leadingTitleGap else PrismSpacing.titleValueGap,
                            ),
                        ) {
                            val leadingContent: @Composable () -> Unit = {
                                when {
                                    entry.leading != null -> Box(
                                        modifier = Modifier.widthIn(min = PrismSpacing.leadingSlot),
                                        contentAlignment = Alignment.Center,
                                    ) { entry.leading.invoke() }
                                    entry.icon != null -> Icon(
                                        imageVector = pluginIconVector(entry.icon),
                                        contentDescription = null,
                                        tint = if (enabled) onSurfaceVariant else onSurfaceVariant.copy(alpha = 0.4f),
                                        modifier = Modifier.size(PrismSpacing.leadingSlot),
                                    )
                                }
                            }
                            if (entry.leading != null || entry.icon != null) {
                                leadingContent()
                            }

                            Column(modifier = Modifier.weight(1f, fill = true)) {
                                Text(
                                    text = entry.title,
                                    style = PrismText.body,
                                    color = if (enabled) onSurface else onSurfaceVariant.copy(alpha = 0.7f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (entry.subtitle != null) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = entry.subtitle,
                                        style = PrismText.subheadline,
                                        color = onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.4f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }

                            

                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                if (entry.trailingText != null) {
                                    Text(
                                        text = entry.trailingText,
                                        style = PrismText.body,
                                        color = when {
                                            !enabled -> onSurfaceVariant.copy(alpha = 0.7f)
                                            entry.trailingColor != null -> entry.trailingColor
                                            else -> onSurfaceVariant
                                        },
                                        textAlign = TextAlign.End,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 215.dp),
                                    )
                                }
                                entry.trailing?.invoke()
                                if (entry.showChevron) {
                                    Icon(
                                        imageVector = Icons.Rounded.ChevronRight,
                                        contentDescription = null,
                                        tint = entry.chevronTintOverride
                                            ?: onSurface.copy(alpha = if (enabled) 0.6f else 0.25f),
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            }
                        }
                    }

                    is PrismRowEntry.InlineTextField -> {
                        InlineTextFieldContent(
                            entry = entry,
                            modifier = baseModifier,
                            onSurface = onSurface,
                            onSurfaceVariant = onSurfaceVariant,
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
private fun InlineTextFieldContent(
    entry: PrismRowEntry.InlineTextField,
    modifier: Modifier,
    onSurface: Color,
    onSurfaceVariant: Color,
) {
    var visible by remember(entry.title) { mutableStateOf(false) }
    val internalFocusRequester = remember(entry.title) { FocusRequester() }
    val effectiveFocusRequester = entry.focusRequester ?: internalFocusRequester
    val textFieldState = remember(entry.title) {
        TextFieldState(
            initialText = entry.value,
            initialSelection = TextRange(entry.value.length),
        )
    }
    val scrollState = rememberScrollState()
    val currentEntryValue by rememberUpdatedState(entry.value)
    val currentOnValueChange by rememberUpdatedState(entry.onValueChange)

    // Sync user edits outward and reconcile post-frame if the caller filters or splits the text.
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }
            .collect { currentText ->
                if (currentText != currentEntryValue) {
                    currentOnValueChange(currentText)
                    withFrameNanos { }
                    val latestExternal = currentEntryValue
                    if (textFieldState.text.toString() != latestExternal) {
                        textFieldState.edit {
                            replace(0, length, latestExternal)
                            selection = TextRange(length)
                        }
                    }
                }
            }
    }

    // Sync external programmatic changes (e.g. preset selection, filtering, or paste auto-split).
    LaunchedEffect(entry.value) {
        if (textFieldState.text.toString() != entry.value) {
            textFieldState.edit {
                replace(0, length, entry.value)
                selection = TextRange(length)
            }
        }
    }

    val textColor = if (entry.isError) MaterialTheme.colorScheme.error else onSurface
    val hasTrailingAction = entry.isSecret || (entry.showClearButton && textFieldState.text.isNotEmpty())
    val fieldStyle = PrismText.body.copy(color = textColor, textAlign = TextAlign.End)
    val fieldCursorBrush = SolidColor(MaterialTheme.colorScheme.primary)
    val fieldKeyboardOptions = KeyboardOptions(
        keyboardType = entry.keyboardType,
        imeAction = entry.imeAction,
    )
    val fieldKeyboardActionHandler = entry.onImeAction?.let { handler ->
        KeyboardActionHandler { handler() }
    }
    val fieldModifier = Modifier
        .focusRequester(effectiveFocusRequester)
    val fieldDecorator = TextFieldDecorator { innerTextField ->
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 28.dp),
            contentAlignment = Alignment.CenterEnd,
        ) {
            if (textFieldState.text.isEmpty() && entry.placeholder.isNotEmpty()) {
                Text(
                    text = entry.placeholder,
                    style = PrismText.body,
                    color = onSurfaceVariant.copy(alpha = 0.8f),
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Box(
                modifier = Modifier.fillMaxWidth(),
                propagateMinConstraints = true,
            ) {
                innerTextField()
            }
        }
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = PrismSpacing.rowMinHeight)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) {
                effectiveFocusRequester.requestFocus()
            }
            .padding(
                start = PrismSpacing.rowHorizontalPadding,
                end = if (hasTrailingAction) 8.dp else PrismSpacing.rowHorizontalPadding,
                top = PrismSpacing.rowSingleLineVPadding,
                bottom = PrismSpacing.rowSingleLineVPadding,
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(PrismSpacing.titleValueGap),
    ) {
        Text(
            text = entry.title,
            style = PrismText.body,
            color = onSurface,
            maxLines = 1,
        )
        if (entry.isSecret) {
            BasicSecureTextField(
                state = textFieldState,
                textObfuscationMode = if (visible) {
                    TextObfuscationMode.Visible
                } else {
                    TextObfuscationMode.Hidden
                },
                scrollState = scrollState,
                textStyle = fieldStyle,
                cursorBrush = fieldCursorBrush,
                keyboardOptions = fieldKeyboardOptions,
                onKeyboardAction = fieldKeyboardActionHandler,
                decorator = fieldDecorator,
                modifier = fieldModifier.weight(1f),
            )
        } else {
            BasicTextField(
                state = textFieldState,
                lineLimits = TextFieldLineLimits.SingleLine,
                scrollState = scrollState,
                textStyle = fieldStyle,
                cursorBrush = fieldCursorBrush,
                keyboardOptions = fieldKeyboardOptions,
                onKeyboardAction = fieldKeyboardActionHandler,
                decorator = fieldDecorator,
                modifier = fieldModifier.weight(1f),
            )
        }
        if (entry.isSecret) {
            Icon(
                imageVector = if (visible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                contentDescription = if (visible) "隐藏" else "显示",
                tint = onSurfaceVariant,
                modifier = Modifier
                    .size(32.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { visible = !visible }
                    .padding(6.dp),
            )
        } else if (entry.showClearButton && textFieldState.text.isNotEmpty()) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "清除",
                tint = onSurfaceVariant.copy(alpha = 0.7f),
                modifier = Modifier
                    .size(32.dp)
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                        textFieldState.edit {
                            replace(0, length, "")
                        }
                        entry.onValueChange("")
                    }
                    .padding(6.dp),
            )
        }
    }
}


@Composable
fun PrismSection(
    title: String? = null,
    footer: String? = null,
    footerColor: Color? = null,
    onFooterClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    isFirst: Boolean = false,
    headerTrailing: @Composable (() -> Unit)? = null,
    content: PrismGroupScope.() -> Unit,
) {
    Column(modifier = modifier.fillMaxWidth().padding(horizontal = PrismSpacing.pageMargin)) {
        if (title != null) {
            PrismListHeader(title = title, isFirst = isFirst, trailing = headerTrailing)
        } else {
            Spacer(modifier = Modifier.height(if (isFirst) 0.dp else 20.dp))
        }
        PrismGroup(content = content)
        if (!footer.isNullOrBlank()) {
            Text(
                text = footer,
                style = PrismText.footnote,
                color = footerColor ?: MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .padding(top = PrismSpacing.footerTopGap)
                    .then(
                        if (onFooterClick != null) Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onFooterClick) else Modifier,
                    ),
            )
        }
    }
}
