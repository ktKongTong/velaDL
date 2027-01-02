package dev.koft.veladl.desktop

import dev.koft.veladl.data.engineplugin.EngineHostTarget
import dev.koft.veladl.data.engineplugin.EnginePluginIndexDocument
import dev.koft.veladl.data.engineplugin.EnginePluginRuntime
import dev.koft.veladl.data.engineplugin.SharedEnginePluginManager
import dev.koft.veladl.data.plugin.PluginRegistry
import dev.koft.veladl.data.repository.SettingsRepositoryImpl
import dev.koft.veladl.desktop.data.createDesktopSettingsDataStore
import dev.koft.veladl.desktop.engine.JvmEnginePluginAdapter
import dev.koft.veladl.desktop.platform.DesktopOs
import dev.koft.veladl.desktop.platform.DesktopPlatformInfo
import dev.koft.veladl.engine.EngineRegistry
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.tools.ToolProvider

class DesktopEnginePluginTest {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private fun macArm64Info(rootDir: File) = DesktopPlatformInfo(
        os = DesktopOs.MACOS,
        osName = "Mac OS X",
        osVersion = "15.0",
        arch = "aarch64",
        jvmVersion = "21",
        appDataDir = rootDir,
        defaultDownloadDir = rootDir,
    )

    @Test
    fun resolvesExactPlatformBeforeJvmFallbackAndRejectsWrongRuntimeAndLegacyV1() {
        val v2Json = """
            {
              "schemaVersion": 2,
              "updatedAt": "2027-01-02T00:00:00Z",
              "plugins": [
                {
                  "id": "hybrid-engine",
                  "name": "Hybrid Engine",
                  "version": "2.0.0",
                  "versions": [
                    {
                      "version": "2.0.0",
                      "apiVersion": 1,
                      "artifacts": {
                        "android-arm64": { "runtime": "dex", "downloadUrl": "https://example.com/android.zip", "sha256": "aa", "size": 10 },
                        "macos-arm64": { "runtime": "jvm", "downloadUrl": "https://example.com/mac-arm64.zip", "sha256": "bb", "size": 20 },
                        "windows-x64": { "runtime": "jvm", "downloadUrl": "https://example.com/win-x64.zip", "sha256": "cc", "size": 30 },
                        "jvm": { "runtime": "jvm", "downloadUrl": "https://example.com/generic-jvm.zip", "sha256": "dd", "size": 40 }
                      }
                    },
                    {
                      "version": "1.9.0",
                      "apiVersion": 1,
                      "artifacts": {
                        "macos-arm64": { "runtime": "dex", "downloadUrl": "https://example.com/bad-runtime.zip", "sha256": "ee", "size": 50 }
                      }
                    }
                  ]
                },
                {
                  "id": "legacy-android",
                  "name": "Legacy Android",
                  "version": "1.0.0",
                  "downloadUrl": "https://example.com/legacy-dex.zip",
                  "sha256": "ff",
                  "size": 60
                }
              ]
            }
        """.trimIndent()

        val doc = json.decodeFromString(EnginePluginIndexDocument.serializer(), v2Json)
        val hybrid = doc.plugins.first { it.id == "hybrid-engine" }
        val v200 = hybrid.effectiveVersions().first { it.version == "2.0.0" }
        val v190 = hybrid.effectiveVersions().first { it.version == "1.9.0" }

        val macTarget = EngineHostTarget.forDesktop("Mac OS X", "aarch64")
        val winTarget = EngineHostTarget.forDesktop("Windows 11", "amd64")
        val linuxTarget = EngineHostTarget.forDesktop("Linux", "amd64")
        val androidTarget = EngineHostTarget.forAndroidAbis(listOf("arm64-v8a"))

        // Exact target beats generic jvm fallback.
        assertEquals("https://example.com/mac-arm64.zip", v200.resolveArtifact(macTarget)?.downloadUrl)
        assertEquals("https://example.com/win-x64.zip", v200.resolveArtifact(winTarget)?.downloadUrl)
        assertEquals("https://example.com/generic-jvm.zip", v200.resolveArtifact(linuxTarget)?.downloadUrl)
        assertEquals("https://example.com/android.zip", v200.resolveArtifact(androidTarget)?.downloadUrl)

        // Wrong runtime under macos-arm64 is rejected.
        assertNull(v190.resolveArtifact(macTarget))

        // Legacy v1 flat entry resolves on Android DEX only.
        val legacy = doc.plugins.first { it.id == "legacy-android" }
        val legacyVer = legacy.effectiveVersions().single()
        assertEquals(EnginePluginRuntime.DEX, legacyVer.resolveArtifact(androidTarget)?.runtime)
        assertNull(legacyVer.resolveArtifact(macTarget))
        assertNull(legacy.recommendedVersion(hostApiVersion = 1, hostVersionCode = 30000, hostTarget = macTarget))
    }

    @Test
    fun installsLoadsAndRemovesRealJvmEnginePluginZip() = runTest {
        val tempDir = Files.createTempDirectory("vela-jvm-engine-test-").toFile()
        val client = HttpClient(OkHttp)
        try {
            val jarBytes = compileDummyEngineJar("dev.test.DummyEngineEntry", "dummy_jvm")
            val jarSha = sha256Hex(jarBytes)
            val zipBytes = buildPluginZip(
                manifestJson = """
                    {
                      "schemaVersion": 2,
                      "id": "dummy_jvm",
                      "name": "Dummy JVM Engine",
                      "version": "1.0.0",
                      "apiVersion": 1,
                      "runtime": "jvm",
                      "targets": ["macos-arm64"],
                      "codeFile": "engine.jar",
                      "entryClass": "dev.test.DummyEngineEntry",
                      "files": { "engine.jar": "$jarSha" }
                    }
                """.trimIndent(),
                extraEntries = mapOf("engine.jar" to jarBytes),
            )

            val store = SettingsRepositoryImpl(
                createDesktopSettingsDataStore(
                    storageFile = File(tempDir, "prefs.preferences_pb"),
                    json = json,
                    pluginRegistry = PluginRegistry(),
                ),
            )
            val rootDir = File(tempDir, "engine_plugins")
            val adapter = JvmEnginePluginAdapter(macArm64Info(tempDir), hostVersionCode = 30000)

            // Install into manager 1.
            val manager1 = SharedEnginePluginManager({ rootDir }, client, json, store, adapter)
            val installRes = manager1.installFromBytes(zipBytes)
            assertTrue("Expected install success: $installRes", installRes.isSuccess)
            assertTrue(manager1.restartRequiredFlow.value)
            assertEquals("1.0.0", manager1.pluginsFlow.value.single().pendingVersion)

            // Fresh manager simulates process restart and loads the JAR via URLClassLoader.
            val manager2 = SharedEnginePluginManager({ rootDir }, client, json, store, adapter)
            val registry = EngineRegistry()
            manager2.initializeAndLoad(registry)

            val loaded = manager2.pluginsFlow.value.single()
            assertTrue("Expected loaded, error=${loaded.loadError}", loaded.loaded)
            assertEquals("1.0.0", loaded.activeVersion)
            assertNull(loaded.loadError)
            assertNotNull(registry.get("dummy_jvm"))

            // Schedule removal and verify pruning on next startup.
            manager2.scheduleRemoval("dummy_jvm")
            assertTrue(manager2.pluginsFlow.value.single().pendingRemoval)

            val manager3 = SharedEnginePluginManager({ rootDir }, client, json, store, adapter)
            val registry3 = EngineRegistry()
            manager3.initializeAndLoad(registry3)
            assertTrue(manager3.pluginsFlow.value.isEmpty())
            assertNull(registry3.get("dummy_jvm"))
        } finally {
            client.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun rejectsPlatformMismatchWrongRuntimeAndTamperedSha256() = runTest {
        val tempDir = Files.createTempDirectory("vela-jvm-engine-reject-").toFile()
        val client = HttpClient(OkHttp)
        try {
            val store = SettingsRepositoryImpl(
                createDesktopSettingsDataStore(
                    storageFile = File(tempDir, "prefs.preferences_pb"),
                    json = json,
                    pluginRegistry = PluginRegistry(),
                ),
            )
            val rootDir = File(tempDir, "engine_plugins")
            val manager = SharedEnginePluginManager(
                rootDirProvider = { rootDir },
                httpClient = client,
                json = json,
                settingsRepository = store,
                adapter = JvmEnginePluginAdapter(macArm64Info(tempDir), hostVersionCode = 30000),
            )

            val fakeJar = "not-really-needed".toByteArray()
            val goodSha = sha256Hex(fakeJar)

            // Wrong platform target (windows-x64 only on macos-arm64 host).
            val wrongPlatformZip = buildPluginZip(
                """
                    {
                      "schemaVersion": 2,
                      "id": "win_only",
                      "name": "Win Only",
                      "version": "1.0.0",
                      "apiVersion": 1,
                      "runtime": "jvm",
                      "targets": ["windows-x64"],
                      "codeFile": "engine.jar",
                      "entryClass": "dev.test.Win",
                      "files": { "engine.jar": "$goodSha" }
                    }
                """.trimIndent(),
                mapOf("engine.jar" to fakeJar),
            )
            val resPlatform = manager.installFromBytes(wrongPlatformZip)
            assertTrue(resPlatform.isFailure)
            assertTrue(resPlatform.exceptionOrNull()?.message.orEmpty().contains("macos-arm64"))

            // Wrong runtime (dex on Desktop host).
            val dexZip = buildPluginZip(
                """
                    {
                      "schemaVersion": 2,
                      "id": "dex_only",
                      "name": "Dex Only",
                      "version": "1.0.0",
                      "apiVersion": 1,
                      "runtime": "dex",
                      "targets": ["android-arm64"],
                      "entryClass": "dev.test.Dex"
                    }
                """.trimIndent(),
                mapOf("classes.dex" to fakeJar),
            )
            val resDex = manager.installFromBytes(dexZip)
            assertTrue(resDex.isFailure)
            assertTrue(resDex.exceptionOrNull()?.message.orEmpty().contains("运行时"))

            // Bad SHA-256 in manifest.files.
            val badShaZip = buildPluginZip(
                """
                    {
                      "schemaVersion": 2,
                      "id": "bad_sha",
                      "name": "Bad SHA",
                      "version": "1.0.0",
                      "apiVersion": 1,
                      "runtime": "jvm",
                      "targets": ["jvm"],
                      "codeFile": "engine.jar",
                      "entryClass": "dev.test.Bad",
                      "files": { "engine.jar": "0000000000000000000000000000000000000000000000000000000000000000" }
                    }
                """.trimIndent(),
                mapOf("engine.jar" to fakeJar),
            )
            val resSha = manager.installFromBytes(badShaZip)
            assertTrue(resSha.isFailure)
            assertFalse(File(rootDir, "bad_sha/active").exists())
        } finally {
            client.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun fetchesV2IndexAndInstallsMatchingTargetArtifact() = runTest {
        val server = MockWebServer()
        server.start()
        val tempDir = Files.createTempDirectory("vela-jvm-engine-index-").toFile()
        val client = HttpClient(OkHttp)
        try {
            val jarBytes = compileDummyEngineJar("dev.test.RemoteEngineEntry", "remote_jvm")
            val zipBytes = buildPluginZip(
                """
                    {
                      "schemaVersion": 2,
                      "id": "remote_jvm",
                      "name": "Remote JVM",
                      "version": "1.2.0",
                      "apiVersion": 1,
                      "runtime": "jvm",
                      "targets": ["jvm"],
                      "codeFile": "engine.jar",
                      "entryClass": "dev.test.RemoteEngineEntry",
                      "files": { "engine.jar": "${sha256Hex(jarBytes)}" }
                    }
                """.trimIndent(),
                mapOf("engine.jar" to jarBytes),
            )
            val zipSha = sha256Hex(zipBytes)
            val zipUrl = server.url("/remote_jvm-1.2.0-jvm.zip").toString()
            val indexBody = """
                {
                  "schemaVersion": 2,
                  "plugins": [
                    {
                      "id": "remote_jvm",
                      "name": "Remote JVM",
                      "version": "1.2.0",
                      "versions": [
                        {
                          "version": "1.2.0",
                          "apiVersion": 1,
                          "artifacts": {
                            "jvm": {
                              "runtime": "jvm",
                              "downloadUrl": "$zipUrl",
                              "sha256": "$zipSha",
                              "size": ${zipBytes.size}
                            }
                          }
                        }
                      ]
                    }
                  ]
                }
            """.trimIndent()
            server.enqueue(MockResponse(code = 200, body = indexBody))
            server.enqueue(MockResponse.Builder().code(200).body(Buffer().write(zipBytes)).build())

            val store = SettingsRepositoryImpl(
                createDesktopSettingsDataStore(
                    storageFile = File(tempDir, "prefs.preferences_pb"),
                    json = json,
                    pluginRegistry = PluginRegistry(),
                ),
            )
            val manager = SharedEnginePluginManager(
                rootDirProvider = { File(tempDir, "engine_plugins") },
                httpClient = client,
                json = json,
                settingsRepository = store,
                adapter = JvmEnginePluginAdapter(macArm64Info(tempDir), hostVersionCode = 30000),
            )
            val doc = manager.fetchIndex(server.url("/dlengine.json").toString()).getOrThrow()
            assertEquals(2, doc.schemaVersion)
            val entry = doc.plugins.single()
            val result = manager.installFromIndexEntry(entry).getOrThrow()
            assertEquals("remote_jvm", result.id)
            assertEquals("1.2.0", result.version)
        } finally {
            server.close()
            client.close()
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun liveStagingIndexEndToEnd() = runTest {
        val indexUrl = System.getenv("VELA_STAGING_INDEX_URL")?.trim().orEmpty()
        assumeFalse("Set VELA_STAGING_INDEX_URL to run live staging E2E", indexUrl.isEmpty())

        val tempDir = Files.createTempDirectory("vela-live-staging-").toFile()
        val client = HttpClient(OkHttp)
        try {
            val store = SettingsRepositoryImpl(
                createDesktopSettingsDataStore(
                    storageFile = File(tempDir, "prefs.preferences_pb"),
                    json = json,
                    pluginRegistry = PluginRegistry(),
                ),
            )
            val rootDir = File(tempDir, "engine_plugins")
            val adapter = JvmEnginePluginAdapter(macArm64Info(tempDir), hostVersionCode = 30000)

            val m1 = SharedEnginePluginManager({ rootDir }, client, json, store, adapter)
            val doc = m1.fetchIndex(indexUrl).getOrThrow()
            assertEquals(2, doc.schemaVersion)
            assertTrue(doc.plugins.size >= 4)

            val hybrid = doc.plugins.first { it.id == "test_jvm_hybrid" }
            val recHybrid = hybrid.recommendedVersion(1, 30000, adapter.hostTarget)
            assertNotNull(recHybrid)
            assertEquals("1.1.0", recHybrid!!.version)
            assertTrue(
                recHybrid.resolveArtifact(adapter.hostTarget)!!.downloadUrl
                    .endsWith("test_jvm_hybrid-1.1.0-macos-arm64.zip"),
            )
            m1.installFromIndexEntry(hybrid).getOrThrow()

            val universal = doc.plugins.first { it.id == "test_jvm_universal" }
            m1.installFromIndexEntry(universal).getOrThrow()

            val winOnly = doc.plugins.first { it.id == "test_win_only" }
            assertTrue(m1.installFromIndexEntry(winOnly).isFailure)

            val androidV1 = doc.plugins.first { it.id == "test_android_v1" }
            assertTrue(m1.installFromIndexEntry(androidV1).isFailure)

            // Simulate restart and verify loaded EngineDescriptors.
            val m2 = SharedEnginePluginManager({ rootDir }, client, json, store, adapter)
            val reg2 = EngineRegistry()
            m2.initializeAndLoad(reg2)
            assertEquals("Staging Hybrid (macOS arm64)", reg2.get("test_jvm_hybrid")?.descriptor?.displayName)
            assertEquals("Staging Universal JVM", reg2.get("test_jvm_universal")?.descriptor?.displayName)

            // Rollback test_jvm_hybrid to 1.0.0 and reload.
            val v100 = hybrid.effectiveVersions().first { it.version == "1.0.0" }
            m2.installFromIndexEntry(hybrid, v100).getOrThrow()
            val m3 = SharedEnginePluginManager({ rootDir }, client, json, store, adapter)
            val reg3 = EngineRegistry()
            m3.initializeAndLoad(reg3)
            assertEquals("Staging Hybrid v1.0.0 (macOS arm64)", reg3.get("test_jvm_hybrid")?.descriptor?.displayName)

            // Schedule removal and verify cleanup.
            m3.scheduleRemoval("test_jvm_hybrid")
            m3.scheduleRemoval("test_jvm_universal")
            val m4 = SharedEnginePluginManager({ rootDir }, client, json, store, adapter)
            val reg4 = EngineRegistry()
            m4.initializeAndLoad(reg4)
            assertTrue(m4.pluginsFlow.value.isEmpty())
            assertNull(reg4.get("test_jvm_hybrid"))
            assertNull(reg4.get("test_jvm_universal"))
        } finally {
            client.close()
            tempDir.deleteRecursively()
        }
    }

    private fun compileDummyEngineJar(fqcn: String, engineId: String): ByteArray {
        val workDir = Files.createTempDirectory("vela-dummy-engine-src-").toFile()
        try {
            val pkg = fqcn.substringBeforeLast('.')
            val cls = fqcn.substringAfterLast('.')
            val srcFile = File(workDir, "${pkg.replace('.', '/')}/$cls.java")
            srcFile.parentFile.mkdirs()
            srcFile.writeText(
                """
                package $pkg;
                import dev.koft.veladl.engine.DownloadEngine;
                import dev.koft.veladl.engine.EngineDescriptor;
                import dev.koft.veladl.engine.ProtocolFamily;
                import dev.koft.veladl.engine.plugin.JvmEngineHostContext;
                import dev.koft.veladl.engine.plugin.JvmEnginePluginEntry;
                import kotlin.jvm.internal.DefaultConstructorMarker;
                import kotlinx.coroutines.flow.StateFlowKt;
                import java.lang.reflect.Constructor;
                import java.lang.reflect.Proxy;
                import java.util.Collections;
                import java.util.Set;

                public class $cls implements JvmEnginePluginEntry {
                    @Override
                    public DownloadEngine createEngine(JvmEngineHostContext host) {
                        EngineDescriptor descriptor;
                        try {
                            Constructor<EngineDescriptor> ctor = EngineDescriptor.class.getConstructor(
                                String.class,
                                Set.class,
                                String.class,
                                String.class,
                                String.class,
                                String.class,
                                boolean.class,
                                Set.class,
                                DefaultConstructorMarker.class
                            );
                            descriptor = ctor.newInstance(
                                "$engineId",
                                Set.of(ProtocolFamily.HTTP),
                                "Dummy $engineId",
                                "$engineId",
                                "Test engine",
                                null,
                                Boolean.FALSE,
                                Collections.emptySet(),
                                null
                            );
                        } catch (ReflectiveOperationException e) {
                            throw new RuntimeException(e);
                        }
                        var running = StateFlowKt.MutableStateFlow(Boolean.TRUE);
                        return (DownloadEngine) Proxy.newProxyInstance(
                            getClass().getClassLoader(),
                            new Class<?>[] { DownloadEngine.class },
                            (proxy, method, args) -> {
                                String name = method.getName();
                                if ("getDescriptor".equals(name)) return descriptor;
                                if ("isRunning".equals(name)) return running;
                                if ("canHandle".equals(name)) return Boolean.FALSE;
                                if ("getFileSize".equals(name)) return 0L;
                                if ("availableFreeSpaceBytes".equals(name)) return 0L;
                                if ("inferFileName".equals(name)) return args != null && args.length > 0 ? args[0] : "";
                                if ("toString".equals(name)) return "DummyEngine($engineId)";
                                if ("hashCode".equals(name)) return System.identityHashCode(proxy);
                                if ("equals".equals(name)) return proxy == (args != null && args.length > 0 ? args[0] : null);
                                return null;
                            }
                        );
                    }
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            val outDir = File(workDir, "classes").apply { mkdirs() }
            val compiler = ToolProvider.getSystemJavaCompiler()
                ?: error("System Java compiler is required for DesktopEnginePluginTest")
            val classpath = System.getProperty("java.class.path")
            val errStream = ByteArrayOutputStream()
            val exitCode = compiler.run(
                null,
                null,
                errStream,
                "-cp",
                classpath,
                "-d",
                outDir.absolutePath,
                srcFile.absolutePath,
            )
            check(exitCode == 0) {
                "Failed to compile dummy engine plugin Java source:\n${errStream.toString(Charsets.UTF_8)}"
            }
            val baos = ByteArrayOutputStream()
            JarOutputStream(baos).use { jos ->
                outDir.walkTopDown().filter { it.isFile }.forEach { f ->
                    val rel = f.relativeTo(outDir).path.replace('\\', '/')
                    jos.putNextEntry(JarEntry(rel))
                    jos.write(f.readBytes())
                    jos.closeEntry()
                }
            }
            return baos.toByteArray()
        } finally {
            workDir.deleteRecursively()
        }
    }

    private fun buildPluginZip(manifestJson: String, extraEntries: Map<String, ByteArray>): ByteArray {
        val baos = ByteArrayOutputStream()
        ZipOutputStream(baos).use { zos ->
            zos.putNextEntry(ZipEntry("manifest.json"))
            zos.write(manifestJson.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
            extraEntries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
        return baos.toByteArray()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
