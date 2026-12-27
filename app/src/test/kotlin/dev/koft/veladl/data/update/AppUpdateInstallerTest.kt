package dev.koft.veladl.data.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppUpdateInstallerTest {
    @Test
    fun parseSha256Sums_matchesTargetFileAndValidatesHex() {
        val hash = "a".repeat(64)
        val text = """
            # comment line
            $hash  velaDL-v0.2.0-arm64-v8a.apk
            ${"b".repeat(64)} *dist/other.zip
            notahash velaDL-bad.apk
        """.trimIndent()

        assertEquals(hash, AppUpdateChecker.parseSha256Sums(text, "velaDL-v0.2.0-arm64-v8a.apk"))
        assertEquals("b".repeat(64), AppUpdateChecker.parseSha256Sums(text, "other.zip"))
        assertNull(AppUpdateChecker.parseSha256Sums(text, "velaDL-bad.apk"))
        assertNull(AppUpdateChecker.parseSha256Sums(text, "missing.apk"))
    }

    @Test
    fun sanitizeApkFileName_stripsPathsAndInvalidChars() {
        assertEquals("velaDL-v0.2.0.apk", AppUpdateInstaller.sanitizeApkFileName("../evil/velaDL-v0.2.0.apk"))
        assertEquals("my_app_1.apk", AppUpdateInstaller.sanitizeApkFileName("my app:1"))
    }
}
