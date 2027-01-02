package dev.koft.veladl.data.backup

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class WebDavClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: WebDavClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = WebDavClient(OkHttpClient())
    }

    @After
    fun tearDown() {
        server.close()
    }

    private fun testConfig(retainCount: Int = 2) = WebDavConfig(
        url = server.url("/dav").toString().trimEnd('/'),
        username = "alice",
        password = "app-password",
        remotePath = "/velaDL/backups",
        retainCount = retainCount,
    )

    @Test
    fun parsePropfindResponse_filtersCollectionsAndExtractsMetadata() {
        val xml = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:multistatus xmlns:D="DAV:">
              <D:response>
                <D:href>/dav/velaDL/backups/</D:href>
                <D:propstat>
                  <D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/velaDL/backups/subdir</D:href>
                <D:propstat>
                  <D:prop><D:resourcetype><D:collection/></D:resourcetype></D:prop>
                </D:propstat>
              </D:response>
              <D:response>
                <D:href>/dav/velaDL/backups/veladl-backup-20261228-120000.json</D:href>
                <D:propstat>
                  <D:prop>
                    <D:resourcetype/>
                    <D:getcontentlength>4096</D:getcontentlength>
                    <D:getlastmodified>Mon, 28 Dec 2026 04:00:00 GMT</D:getlastmodified>
                  </D:prop>
                </D:propstat>
              </D:response>
            </D:multistatus>
        """.trimIndent()
        val files = WebDavClient.parsePropfindResponse(xml, "https://dav.example.com/dav/velaDL/backups/")
        assertEquals(1, files.size)
        assertEquals("veladl-backup-20261228-120000.json", files[0].name)
        assertEquals(4096L, files[0].sizeBytes)
        assertTrue(files[0].lastModifiedMs > 0L)
        assertEquals("https://dav.example.com/dav/velaDL/backups/veladl-backup-20261228-120000.json", files[0].remoteUrl)
    }

    @Test
    fun uploadBackup_createsDirsSendsAuthAndPrunesOldSnapshots() = runBlocking {
        // 1. MKCOL /dav/velaDL/
        server.enqueue(MockResponse.Builder().code(201).build())
        // 2. MKCOL /dav/velaDL/backups/
        server.enqueue(MockResponse.Builder().code(405).build()) // already exists
        // 3. PUT new backup
        server.enqueue(MockResponse.Builder().code(201).build())
        // 4. PROPFIND to prune old backups (3 files, retainCount=2)
        val propfindXml = """
            <d:multistatus xmlns:d="DAV:">
              <d:response><d:href>/dav/velaDL/backups/veladl-backup-20261226-010000.json</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontentlength>10</d:getcontentlength></d:prop></d:propstat></d:response>
              <d:response><d:href>/dav/velaDL/backups/veladl-backup-20261227-010000.json</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontentlength>10</d:getcontentlength></d:prop></d:propstat></d:response>
              <d:response><d:href>/dav/velaDL/backups/veladl-backup-20261228-010000.json</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontentlength>10</d:getcontentlength></d:prop></d:propstat></d:response>
            </d:multistatus>
        """.trimIndent()
        server.enqueue(MockResponse.Builder().code(207).body(propfindXml).build())
        // 5. DELETE oldest backup
        server.enqueue(MockResponse.Builder().code(204).build())

        val result = client.uploadBackup(testConfig(retainCount = 2), "veladl-backup-20261228-010000.json", """{"ok":true}""")
        assertTrue(result.isSuccess)

        val r1 = server.takeRequest()
        assertEquals("MKCOL", r1.method)
        assertEquals("/dav/velaDL/", r1.target)
        assertTrue(r1.headers["Authorization"]?.startsWith("Basic ") == true)

        val r2 = server.takeRequest()
        assertEquals("MKCOL", r2.method)
        assertEquals("/dav/velaDL/backups/", r2.target)

        val r3 = server.takeRequest()
        assertEquals("PUT", r3.method)
        assertEquals("/dav/velaDL/backups/veladl-backup-20261228-010000.json", r3.target)
        assertEquals("""{"ok":true}""", r3.body?.utf8())

        val r4 = server.takeRequest()
        assertEquals("PROPFIND", r4.method)
        assertEquals("1", r4.headers["Depth"])

        val r5 = server.takeRequest()
        assertEquals("DELETE", r5.method)
        assertEquals("/dav/velaDL/backups/veladl-backup-20261226-010000.json", r5.target)
    }

    @Test
    fun listBackups_on404_returnsEmptyList() = runBlocking {
        server.enqueue(MockResponse.Builder().code(404).build())
        val result = client.listBackups(testConfig())
        assertTrue(result.isSuccess)
        assertEquals(emptyList<WebDavBackupFile>(), result.getOrNull())
    }
}
