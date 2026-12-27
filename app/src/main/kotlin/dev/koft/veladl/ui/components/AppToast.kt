package dev.koft.veladl.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.fetchAndIncrement
import kotlin.concurrent.atomics.incrementAndFetch
import kotlin.concurrent.atomics.updateAndFetch

data class AppToastMessage(
    val id: Long,
    val message: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    val autoDismissMs: Long = 3_000L,
)

/**
 * App-wide floating toast controller shared across screens and ViewModels.
 * Safe to call from any screen or coroutine without tying feedback lifetime to one route.
 */
@OptIn(ExperimentalAtomicApi::class)
class AppToastController {
    private val nextId = AtomicLong(1L)
    private val currentFlow = MutableStateFlow<AppToastMessage?>(null)
    val current: StateFlow<AppToastMessage?> = currentFlow.asStateFlow()

    fun show(
        message: String,
        actionLabel: String? = null,
        onAction: (() -> Unit)? = null,
        autoDismissMs: Long = 3_000L,
    ) {
        if (message.isBlank()) return
        currentFlow.value = AppToastMessage(
            id = nextId.fetchAndIncrement(),
            message = message,
            actionLabel = actionLabel,
            onAction = onAction,
            autoDismissMs = autoDismissMs,
        )
    }

    fun dismiss(id: Long? = null) {
        if (id == null || currentFlow.value?.id == id) {
            currentFlow.value = null
        }
    }
}

val LocalAppToastController = staticCompositionLocalOf<AppToastController?> { null }

/**
 * Tracks how many separate Dialog/Modal windows (e.g. ModalBottomSheet) are currently open on top of
 * the Activity window. While any modal window is open, only the top modal window renders [AppToastHost],
 * preventing duplicate toast bars at different positions or replaying after dismiss.
 */
@OptIn(ExperimentalAtomicApi::class)
object AppToastWindowRegistry {
    private val count = AtomicInt(0)
    private val _modalOpen = MutableStateFlow(false)
    val isModalOpen: StateFlow<Boolean> = _modalOpen

    fun onModalWindowAttached() {
        _modalOpen.value = count.incrementAndFetch() > 0
    }

    fun onModalWindowDetached() {
        _modalOpen.value = count.updateAndFetch { (it - 1).coerceAtLeast(0) } > 0
    }
}

@Composable
fun AppToastHost(
    controller: AppToastController,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
) {
    val toast by controller.current.collectAsStateWithLifecycle()

    LaunchedEffect(toast?.id) {
        val current = toast ?: return@LaunchedEffect
        delay(current.autoDismissMs)
        controller.dismiss(current.id)
    }

    AnimatedVisibility(
        visible = toast != null,
        enter = fadeIn() + expandVertically(),
        exit = fadeOut() + shrinkVertically(),
        modifier = modifier
            .padding(horizontal = 20.dp)
            .padding(bottom = bottomPadding),
    ) {
        toast?.let { current ->
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface,
                contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = current.message,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (!current.actionLabel.isNullOrBlank() && current.onAction != null) {
                        TextButton(
                            onClick = {
                                controller.dismiss(current.id)
                                current.onAction.invoke()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 2.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text(
                                text = current.actionLabel,
                                color = MaterialTheme.colorScheme.inversePrimary,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                    IconButton(
                        onClick = { controller.dismiss(current.id) },
                        modifier = Modifier.size(28.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "关闭",
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }
            }
        }
    }
}
