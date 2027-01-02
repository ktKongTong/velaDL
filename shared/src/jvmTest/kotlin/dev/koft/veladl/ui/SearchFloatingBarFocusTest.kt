package dev.koft.veladl.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import dev.koft.veladl.data.plugin.PluginManager
import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.data.plugin.QuickJsPluginRuntime
import dev.koft.veladl.domain.model.SearchSource
import dev.koft.veladl.domain.plugin.PluginFilterState
import dev.koft.veladl.ui.platform.DesktopThemeBackend
import dev.koft.veladl.ui.platform.DesktopThemeBackendHolder
import dev.koft.veladl.ui.screens.SearchSortOrder
import dev.koft.veladl.ui.screens.search.SearchFloatingBar
import dev.koft.veladl.ui.theme.VelaTheme
import io.ktor.client.HttpClient
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SearchFloatingBarFocusTest {
    @Test
    fun wideSearchBarExpandsAndFocusesOnButtonClickAndFieldClick() {
        val tempDir = Files.createTempDirectory("vela-search-focus-").toFile()
        val prevBackend = DesktopThemeBackendHolder.backend
        val json = Json { ignoreUnknownKeys = true }
        val registry = PluginRegistry()
        val http = HttpClient()
        val pluginManager = PluginManager(registry, QuickJsPluginRuntime(http, json), http, json)
        val queryState = TextFieldState()
        val events = mutableListOf<String>()
        var expandedState = false
        var focusedState = false

        try {
            DesktopThemeBackend(tempDir)
            val scene = ImageComposeScene(width = 1000, height = 120, density = Density(1f)) {
                VelaTheme(darkTheme = false, dynamicColor = false) {
                    val focusManager = LocalFocusManager.current
                    val backdrop = rememberLayerBackdrop {
                        drawRect(Color.White)
                        drawContent()
                    }
                    var manualExpanded by remember { mutableStateOf(false) }
                    var isFocused by remember { mutableStateOf(false) }
                    val focusRequester = remember { FocusRequester() }
                    val expanded = manualExpanded || isFocused || queryState.text.isNotEmpty()
                    expandedState = expanded
                    focusedState = isFocused

                    LaunchedEffect(manualExpanded) {
                        events += "effect:manual=$manualExpanded"
                        if (manualExpanded) {
                            withFrameNanos { }
                            val res = runCatching { focusRequester.requestFocus() }
                            events += "requestFocus:${res.isSuccess}:${res.exceptionOrNull()}"
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.White)
                            .pointerInput(focusManager) {
                                detectTapGestures(onTap = {
                                    events += "outerTap"
                                    focusManager.clearFocus()
                                })
                            },
                    ) {
                        SearchFloatingBar(
                            backdrop = backdrop,
                            queryState = queryState,
                            isSearching = false,
                            isRefreshing = false,
                            enabledSources = listOf(SearchSource("s1", "JavBus API", true)),
                            activeSearchSource = SearchSource("s1", "JavBus API", true),
                            selectedSearchSourceId = "s1",
                            loadedPlugins = emptyList(),
                            pluginManager = pluginManager,
                            activePluginManifest = null,
                            activePluginItems = emptyList(),
                            pluginFilterState = PluginFilterState(),
                            liveFilterStateProvider = { PluginFilterState() },
                            sortOrder = SearchSortOrder.DEFAULT,
                            availableSortOrders = listOf(SearchSortOrder.DEFAULT),
                            hasResults = false,
                            liquidMenu = null,
                            splitLayout = true,
                            isSearchExpanded = expanded,
                            searchFocusRequester = focusRequester,
                            onExpandSearch = {
                                events += "expandClick"
                                manualExpanded = true
                            },
                            onDismissKeyboard = { focusManager.clearFocus() },
                            onFocusChanged = { f ->
                                val was = isFocused
                                isFocused = f
                                events += "focus:$was->$f"
                                if (was && !f && queryState.text.isEmpty()) {
                                    manualExpanded = false
                                }
                            },
                            onSubmitQuery = {},
                            onCancelSearch = {},
                            onSelectSource = {},
                            onSelectSortOrder = {},
                            onSelectSingleFilter = { _, _ -> },
                            onToggleMultiFilter = { _, _ -> },
                            onToggleSwitchFilter = {},
                            onClearFilters = {},
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .fillMaxWidth()
                                .padding(top = 10.dp, start = 20.dp, end = 20.dp),
                        )
                    }
                }
            }
            try {
                var t = 0L
                fun pump(frames: Int, stepMs: Long = 16L) {
                    repeat(frames) {
                        t += stepMs * 1_000_000L
                        scene.render(t)
                    }
                }
                pump(3)
                // Search icon button sits at top-right: x = 1000 - 20 - 22 = 958, y = 10 + 22 = 32
                scene.sendPointerEvent(PointerEventType.Press, Offset(958f, 32f), timeMillis = t / 1_000_000L)
                pump(1)
                scene.sendPointerEvent(PointerEventType.Release, Offset(958f, 32f), timeMillis = t / 1_000_000L)
                pump(30)
                println("AFTER BUTTON CLICK: expanded=$expandedState focused=$focusedState events=$events")

                // Click inside expanded search bar: x = 800, y = 32
                scene.sendPointerEvent(PointerEventType.Press, Offset(800f, 32f), timeMillis = t / 1_000_000L)
                pump(1)
                scene.sendPointerEvent(PointerEventType.Release, Offset(800f, 32f), timeMillis = t / 1_000_000L)
                pump(10)
                println("AFTER FIELD CLICK: expanded=$expandedState focused=$focusedState events=$events")

                // Click outside to blur and collapse
                scene.sendPointerEvent(PointerEventType.Press, Offset(500f, 100f), timeMillis = t / 1_000_000L)
                pump(1)
                scene.sendPointerEvent(PointerEventType.Release, Offset(500f, 100f), timeMillis = t / 1_000_000L)
                pump(30)
                println("AFTER OUTER CLICK: expanded=$expandedState focused=$focusedState events=$events")

                // Click search button again and verify it re-expands and re-focuses
                events.clear()
                scene.sendPointerEvent(PointerEventType.Press, Offset(958f, 32f), timeMillis = t / 1_000_000L)
                pump(1)
                scene.sendPointerEvent(PointerEventType.Release, Offset(958f, 32f), timeMillis = t / 1_000_000L)
                pump(30)
                println("AFTER RE-EXPAND: expanded=$expandedState focused=$focusedState events=$events")

                // Click inside expanded search bar top padding area: x = 800, y = 16
                events.clear()
                scene.sendPointerEvent(PointerEventType.Press, Offset(800f, 16f), timeMillis = t / 1_000_000L)
                pump(1)
                scene.sendPointerEvent(PointerEventType.Release, Offset(800f, 16f), timeMillis = t / 1_000_000L)
                pump(25)
                println("AFTER TOP PADDING CLICK: expanded=$expandedState focused=$focusedState events=$events")

                assertTrue("Expected expanded=true after clicking search bar padding, events=$events", expandedState)
                assertTrue("Expected focused=true after clicking search bar padding, events=$events", focusedState)
            } finally {
                scene.close()
            }
        } finally {
            DesktopThemeBackendHolder.backend = prevBackend
            tempDir.deleteRecursively()
        }
    }
}
