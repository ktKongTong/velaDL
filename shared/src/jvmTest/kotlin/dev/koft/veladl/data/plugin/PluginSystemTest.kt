package dev.koft.veladl.data.plugin

import dev.koft.veladl.domain.model.SearchSource
import dev.koft.veladl.domain.plugin.PluginCardModel
import dev.koft.veladl.domain.plugin.PluginFilterState
import dev.koft.veladl.domain.plugin.PluginManifest
import dev.koft.veladl.domain.plugin.PluginSearchItem
import dev.koft.veladl.domain.plugin.PluginSourceOverride
import dev.koft.veladl.domain.plugin.buildDynamicFilterOptions
import dev.koft.veladl.domain.plugin.matchesPluginFilters
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PluginSystemTest {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private fun loadPlugin(id: String): LoadedPlugin {
        val dir = listOf(
            File("build/generated/builtin-plugins/plugins/$id"),
            File("../androidApp/build/generated/builtin-plugins/plugins/$id"),
            File("../desktopApp/build/generated/builtin-plugins/plugins/$id"),
        ).firstOrNull { it.isDirectory }
        if (dir != null) {
            val manifest = json.decodeFromString(
                PluginManifest.serializer(),
                File(dir, "manifest.json").readText(),
            )
            return LoadedPlugin(manifest, File(dir, "main.js").readText())
        }
        // Non-built-in plugins are distributed separately and are not bundled into assets.
        val sourceDir = listOf(
            File("../plugins/$id"),
            File("plugins/$id"),
        ).firstOrNull { it.isDirectory }
            ?: error("plugin '$id' not found — run :androidApp:buildBuiltinPlugins first")
        val manifest = json.decodeFromString(
            PluginManifest.serializer(),
            File(sourceDir, "manifest.json").readText(),
        )
        return LoadedPlugin(manifest, "")
    }

    @Test
    fun coreBtAndMikanPlugins_resolveDefaultsOverridesAndImageHeaders() {
        val knaben = loadPlugin("knaben")
        val mikan = loadPlugin("mikan_rss")
        val registry = PluginRegistry(listOf(knaben, mikan))

        val defaults = registry.resolveSources(emptyMap())
        assertEquals(listOf("knaben", "mikan_rss"), defaults.map { it.id })
        assertTrue(knaben.manifest.capabilities.pagination)
        assertTrue(knaben.manifest.capabilities.supportsSeeders)
        assertFalse(mikan.manifest.capabilities.pagination)
        assertFalse(mikan.manifest.capabilities.supportsSeeders)
        assertEquals("mikan", mikan.manifest.mediaEnrich.strategy)

        val overridden = registry.resolveSources(
            mapOf(
                "mikan_rss" to PluginSourceOverride(
                    enabled = false,
                    config = mapOf("baseUrl" to "https://mikanime.tv"),
                ),
                "removed_plugin" to PluginSourceOverride(enabled = true),
            ),
        )
        assertEquals(2, overridden.size)
        val mikanResolved = overridden.first { it.id == "mikan_rss" }
        assertFalse(mikanResolved.enabled)
        assertEquals("https://mikanime.tv", mikanResolved.baseUrl)
    }

    @Test
    fun declarativeFilters_matchMikanAndDynamicOptionsCorrectly() {
        val mikan = loadPlugin("mikan_rss").manifest
        val items = listOf(
            PluginSearchItem(
                id = "1",
                title = "Show A 4K CHS CHT",
                card = PluginCardModel(title = "Show A"),
                filterData = mapOf(
                    "resolution" to JsonPrimitive("4k"),
                    "languages" to JsonArray(listOf(JsonPrimitive("CHS"), JsonPrimitive("CHT"))),
                    "releaseGroup" to JsonPrimitive("GroupA"),
                    "isBatch" to JsonPrimitive(true),
                ),
            ),
            PluginSearchItem(
                id = "2",
                title = "Show B 1080p CHS",
                card = PluginCardModel(title = "Show B"),
                filterData = mapOf(
                    "resolution" to JsonPrimitive("1080p"),
                    "languages" to JsonArray(listOf(JsonPrimitive("CHS"))),
                    "releaseGroup" to JsonPrimitive("GroupA"),
                    "isBatch" to JsonPrimitive(false),
                ),
            ),
            PluginSearchItem(
                id = "3",
                title = "Show C 2160p JPN",
                card = PluginCardModel(title = "Show C"),
                filterData = mapOf(
                    "resolution" to JsonPrimitive("2160p"),
                    "languages" to JsonArray(listOf(JsonPrimitive("JPN"))),
                    "releaseGroup" to JsonPrimitive("GroupB"),
                    "isBatch" to JsonPrimitive(true),
                ),
            ),
        )

        val quality2160 = PluginFilterState().withSingle("quality", "2160p")
        assertEquals(listOf("1", "3"), items.filter { matchesPluginFilters(it, mikan.filters, quality2160) }.map { it.id })

        val chsAndCht = PluginFilterState().toggleMulti("languages", "CHS").toggleMulti("languages", "CHT")
        assertEquals(listOf("1"), items.filter { matchesPluginFilters(it, mikan.filters, chsAndCht) }.map { it.id })

        val batchOnly = PluginFilterState().toggleSwitch("batchOnly")
        assertEquals(listOf("1", "3"), items.filter { matchesPluginFilters(it, mikan.filters, batchOnly) }.map { it.id })

        val groupSpec = mikan.filters.first { it.id == "releaseGroup" }
        val dynamic = buildDynamicFilterOptions(items, groupSpec)
        assertEquals("GroupA", dynamic[0].value)
        assertEquals(2, dynamic[0].count)
        assertEquals("GroupB", dynamic[1].value)
        assertEquals(1, dynamic[1].count)
    }

    @Test
    fun urlGuard_blocksSsrfAndEnforcesAllowlist() {
        val allowed = setOf("mikanani.me", "*.example.com")
        QuickJsPluginRuntime.validatePluginUrl("https://mikanani.me/RSS/Search?searchstr=test", allowed)
        QuickJsPluginRuntime.validatePluginUrl("https://sub.example.com/api", allowed)

        listOf(
            "file:///etc/passwd",
            "http://127.0.0.1:8080/secret",
            "http://localhost/admin",
            "http://10.0.0.1/internal",
            "http://192.168.1.1/",
            "http://169.254.169.254/latest/meta-data/",
            "http://[::1]/test",
            "https://evil.org/steal",
        ).forEach { badUrl ->
            val threw = runCatching { QuickJsPluginRuntime.validatePluginUrl(badUrl, allowed) }.isFailure
            assertTrue("Expected blocked URL: $badUrl", threw)
        }
    }

    @Test
    fun detailCacheKey_isolatesBySourceConfig() {
        val s1 = SearchSource("src_a", "A1", true, mapOf("baseUrl" to "https://mirror1.example.com"))
        val s2 = SearchSource("src_a", "A2", true, mapOf("baseUrl" to "https://mirror2.example.com"))
        assertNotEquals(
            QuickJsPluginRuntime.buildDetailCacheKey("src_a", s1, "item-1"),
            QuickJsPluginRuntime.buildDetailCacheKey("src_a", s2, "item-1"),
        )
    }

    @Test
    fun javbusPlugin_requiresUserConfigurationAndNeverShipsADefaultEndpoint() {
        val javbus = loadPlugin("javbus_api")
        assertFalse(javbus.manifest.defaultEnabled)
        assertTrue(javbus.manifest.defaultBaseUrl.isBlank())
        assertTrue(javbus.manifest.configSchema.any { it.key == "baseUrl" && it.required })

        val registry = PluginRegistry(listOf(javbus))
        val defaults = registry.resolveSources(emptyMap())
        assertFalse(defaults.single().enabled)
        assertTrue(defaults.single().baseUrl.isBlank())

        val forcedEnabled = registry.resolveSources(
            mapOf("javbus_api" to PluginSourceOverride(enabled = true)),
        )
        assertFalse(forcedEnabled.single().enabled)

        val configured = registry.resolveSources(
            mapOf("javbus_api" to PluginSourceOverride(config = mapOf("baseUrl" to "https://javbus.example"))),
        )
        assertFalse(configured.single().enabled)

        val configuredAndEnabled = registry.resolveSources(
            mapOf(
                "javbus_api" to PluginSourceOverride(
                    enabled = true,
                    config = mapOf("baseUrl" to "https://javbus.example"),
                ),
            ),
        )
        assertTrue(configuredAndEnabled.single().enabled)
    }

    @Test
    fun pluginManifestDocsUrl_isDeclaredInJavbusAndRejectsUnsafeSchemes() {
        val javbus = loadPlugin("javbus_api")
        assertEquals("https://github.com/ovnrain/javbus-api", javbus.manifest.safeDocsUrl)
        assertEquals("查看 JavBus API 文档", javbus.manifest.docsLabel)

        val httpAllowed = PluginManifest(id = "a", name = "A", docsUrl = " http://example.com/docs ")
        assertEquals("http://example.com/docs", httpAllowed.safeDocsUrl)

        listOf("javascript:alert(1)", "file:///etc/passwd", "intent://foo", "   ", null).forEach { bad ->
            val m = PluginManifest(id = "x", name = "X", docsUrl = bad)
            assertEquals("Expected null for docsUrl=$bad", null, m.safeDocsUrl)
        }
    }

    @Test
    fun onlyCorePlugins_areBundledAsBuiltin() {
        val root = listOf(
            File("build/generated/builtin-plugins/plugins"),
            File("../androidApp/build/generated/builtin-plugins/plugins"),
            File("../desktopApp/build/generated/builtin-plugins/plugins"),
        ).firstOrNull { it.isDirectory }
            ?: error("builtin-plugins directory not found — run :androidApp:buildBuiltinPlugins first")
        val bundled = root.listFiles { f -> f.isDirectory }?.map { it.name }?.sorted().orEmpty()
        assertEquals(listOf("anime_garden", "therarbg"), bundled)
    }

    @Test
    fun builtinPlugins_declareBareOriginBaseUrls() {
        val originRegex = Regex("^https://[^/?#]+$")
        listOf(
            "anime_garden",
            "therarbg",
        ).forEach { id ->
            val manifest = loadPlugin(id).manifest
            assertTrue("$id defaultBaseUrl should be bare origin: ${manifest.defaultBaseUrl}", originRegex.matches(manifest.defaultBaseUrl))
            manifest.baseUrlPresets.forEach { preset ->
                assertTrue("$id preset '${preset.label}' should be bare origin: ${preset.value}", originRegex.matches(preset.value))
                assertFalse("$id preset '${preset.label}' should not contain 镜像", preset.label.contains("镜像"))
                assertFalse("$id preset '${preset.label}' should not contain 官方", preset.label.contains("官方"))
            }
            manifest.configSchema.forEach { field ->
                assertFalse("$id field '${field.label}' should not contain 镜像", field.label.contains("镜像"))
            }
        }
    }

    @Test
    fun torrentscsvPlugin_delegatesAdultCodeExtractionToSharedHelper() {
        val sourceDir = listOf(
            File("../plugins/torrentscsv/dist/main.js"),
            File("plugins/torrentscsv/dist/main.js"),
        ).firstOrNull { it.isFile }
        val script = sourceDir?.readText() ?: return
        assertTrue(script.contains("FC2-PPV-"))
        assertFalse(script.contains("RELEASE_CODE_REGEX"))
        assertFalse(script.contains("FC2_PPV_REGEX"))
    }

    @Test
    fun builtinPlugins_doNotUseHostObjectAndBundleOwnXmlParser() {
        listOf("anime_garden", "therarbg").forEach { id ->
            val plugin = loadPlugin(id)
            assertFalse("$id should not call host.*", plugin.scriptSource.contains("host."))
        }
        val therarbg = loadPlugin("therarbg")
        assertTrue("therarbg should bundle its own XML parser", therarbg.scriptSource.contains("selfClosingTags"))
    }

    @Test
    fun multiInstancePlugin_parsesLegacyAndExpandsSearchSources() {
        val manifest = loadPlugin("torznab_rss").manifest
        assertTrue(manifest.multiInstance)
        assertFalse(manifest.isConfigured(emptyMap()))
        assertTrue(manifest.isConfigured(mapOf("baseUrl" to "https://jackett.example/api")))

        val legacy = PluginManifest.parseInstances(
            mapOf("baseUrl" to "https://jackett.example/api", "apiKey" to "k1"),
        )
        assertEquals(1, legacy.size)
        assertEquals("jackett.example", legacy[0].name)
        assertEquals("k1", legacy[0].apiKey)

        // Explicit empty JSON list overrides legacy keys.
        val cleared = PluginManifest.parseInstances(
            mapOf(
                "baseUrl" to "https://jackett.example/api",
                PluginManifest.INSTANCES_CONFIG_KEY to "[]",
            ),
        )
        assertTrue(cleared.isEmpty())
        assertFalse(
            manifest.isConfigured(
                mapOf(
                    "baseUrl" to "https://jackett.example/api",
                    PluginManifest.INSTANCES_CONFIG_KEY to "[]",
                ),
            ),
        )

        val encoded = PluginManifest.encodeInstances(
            listOf(
                dev.koft.veladl.domain.plugin.PluginInstanceConfig(
                    id = "j1",
                    name = "Jackett",
                    baseUrl = "https://j.example/api",
                    apiKey = "secret1",
                ),
                dev.koft.veladl.domain.plugin.PluginInstanceConfig(
                    id = "p1",
                    name = "Prowlarr",
                    baseUrl = "https://p.example/api",
                    apiKey = "",
                ),
            ),
        )
        val torznab = loadPlugin("torznab_rss")
        val registry = PluginRegistry(listOf(torznab))
        val settingsSources = registry.resolveSources(
            mapOf(
                "torznab_rss" to PluginSourceOverride(
                    enabled = true,
                    config = mapOf(PluginManifest.INSTANCES_CONFIG_KEY to encoded),
                ),
            ),
        )
        assertEquals(1, settingsSources.size)
        assertEquals("torznab_rss", settingsSources[0].id)

        val expanded = registry.expandSearchSources(settingsSources)
        assertEquals(listOf("torznab_rss#j1", "torznab_rss#p1"), expanded.map { it.id })
        assertEquals(listOf("Jackett", "Prowlarr"), expanded.map { it.name })
        assertEquals("https://j.example/api", expanded[0].baseUrl)
        assertEquals("secret1", expanded[0].apiKey)
        assertEquals("torznab_rss", registry.resolveForSource(expanded[1])?.id)

        val disabledExpanded = registry.expandSearchSources(
            listOf(settingsSources[0].copy(enabled = false)),
        )
        assertTrue(disabledExpanded.isEmpty())
    }

    @Test
    fun remoteFilter_mapsToRequestPayloadAndSkipsLocalFiltering() {
        val therarbg = loadPlugin("therarbg")
        val catSpec = therarbg.manifest.filters.first { it.id == "category" }
        assertEquals("remote", catSpec.scope)
        assertTrue(catSpec.options.any { it.value == "adult" })

        val state = PluginFilterState()
            .withSingle("category", "adult")
            .withSingle("quality", "1080p")
        val remote = state.toRemoteFiltersMap(therarbg.manifest.filters)
        assertEquals(mapOf("category" to JsonPrimitive("adult")), remote)

        // Remote category filter is NOT double-checked locally; local quality filter still applies.
        val item = PluginSearchItem(
            id = "therarbg:1",
            title = "Sample",
            card = PluginCardModel(title = "Sample"),
            filterData = mapOf(
                "category" to JsonPrimitive("other"),
                "resolution" to JsonPrimitive("1080p"),
            ),
        )
        assertTrue(matchesPluginFilters(item, therarbg.manifest.filters, state))
    }
}
