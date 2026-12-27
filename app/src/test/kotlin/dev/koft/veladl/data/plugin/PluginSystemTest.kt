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
            File("app/build/generated/builtin-plugins/plugins/$id"),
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
            ?: error("plugin '$id' not found — run :app:buildBuiltinPlugins first")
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
    fun javbusPlugin_isNotBundledAsBuiltin() {
        val builtinDirs = listOf(
            File("build/generated/builtin-plugins/plugins/javbus_api"),
            File("app/build/generated/builtin-plugins/plugins/javbus_api"),
        )
        assertTrue(builtinDirs.none { it.exists() })
    }

    @Test
    fun builtinPlugins_declareBareOriginBaseUrls() {
        val originRegex = Regex("^https://[^/?#]+$")
        listOf(
            "nyaa_rss",
            "sukebei_rss",
            "acgrip_rss",
            "mikan_rss",
            "knaben",
            "torrentscsv",
            "yts",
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
        val plugin = loadPlugin("torrentscsv")
        assertTrue(plugin.scriptSource.contains("FC2-PPV-"))
        assertFalse(plugin.scriptSource.contains("RELEASE_CODE_REGEX"))
        assertFalse(plugin.scriptSource.contains("FC2_PPV_REGEX"))
    }

    @Test
    fun builtinPlugins_doNotUseHostObjectAndBundleOwnXmlParser() {
        listOf(
            "acgrip_rss", "knaben", "mikan_rss", "nyaa_rss",
            "sukebei_rss", "torrentscsv", "torznab_rss", "yts",
        ).forEach { id ->
            val plugin = loadPlugin(id)
            assertFalse("$id should not call host.*", plugin.scriptSource.contains("host."))
        }
        listOf("nyaa_rss", "sukebei_rss", "torznab_rss", "acgrip_rss", "mikan_rss").forEach { id ->
            val plugin = loadPlugin(id)
            assertTrue("$id should bundle its own XML parser", plugin.scriptSource.contains("selfClosingTags"))
        }
    }
}
