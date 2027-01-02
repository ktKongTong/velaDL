package dev.koft.veladl.ui.platform

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.koft.veladl.BuildConfig
import dev.koft.veladl.download.hasAndroidPublicStorageAccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File

fun buildAndroidAppBuildInfo(): AppBuildInfo = AppBuildInfo(
    versionName = BuildConfig.VERSION_NAME,
    versionCode = BuildConfig.VERSION_CODE,
    buildType = BuildConfig.BUILD_TYPE,
    releaseTag = BuildConfig.RELEASE_TAG,
    githubUpdateRepo = BuildConfig.GITHUB_UPDATE_REPO,
    pluginIndexUrl = BuildConfig.PLUGIN_INDEX_URL,
    enginePluginIndexUrl = BuildConfig.ENGINE_PLUGIN_INDEX_URL,
    releaseR2BaseUrl = BuildConfig.RELEASE_R2_BASE_URL,
    platformSummary = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
)

@Composable
fun rememberAndroidPlatformActions(): PlatformActions {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pendingTorrentCallback by remember { mutableStateOf<((PickedFile?) -> Unit)?>(null) }
    var pendingPluginCallback by remember { mutableStateOf<((PickedFile?) -> Unit)?>(null) }
    var pendingEnginePluginCallback by remember { mutableStateOf<((PickedFile?) -> Unit)?>(null) }
    var pendingImageCallback by remember { mutableStateOf<((PickedFile?) -> Unit)?>(null) }
    var pendingBackupExportCallback by remember { mutableStateOf<((suspend (String) -> Result<Unit>) -> Unit)?>(null) }
    var pendingBackupImportCallback by remember { mutableStateOf<((Result<String>?) -> Unit)?>(null) }

    val legacyStorageLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { }

    fun readPickedFile(uri: Uri, maxBytes: Int = 20 * 1024 * 1024): PickedFile? = runCatching {
        val name = queryDisplayName(context, uri) ?: uri.lastPathSegment.orEmpty().ifBlank { "file" }
        val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                require(total <= maxBytes) { "文件过大" }
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: return null
        PickedFile(name = name, bytes = bytes, uriString = uri.toString())
    }.getOrNull()

    val torrentPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingTorrentCallback
        pendingTorrentCallback = null
        if (cb != null) {
            if (uri == null) cb(null)
            else scope.launch { cb(withContext(Dispatchers.IO) { readPickedFile(uri, 10 * 1024 * 1024) }) }
        }
    }

    val pluginPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingPluginCallback
        pendingPluginCallback = null
        if (cb != null) {
            if (uri == null) cb(null)
            else scope.launch { cb(withContext(Dispatchers.IO) { readPickedFile(uri) }) }
        }
    }

    val enginePluginPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingEnginePluginCallback
        pendingEnginePluginCallback = null
        if (cb != null) {
            if (uri == null) cb(null)
            else scope.launch { cb(withContext(Dispatchers.IO) { readPickedFile(uri, 128 * 1024 * 1024) }) }
        }
    }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val cb = pendingImageCallback
        pendingImageCallback = null
        if (cb != null) {
            if (uri == null) cb(null)
            else scope.launch { cb(withContext(Dispatchers.IO) { readPickedFile(uri, 32 * 1024 * 1024) }) }
        }
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        val cb = pendingBackupExportCallback
        pendingBackupExportCallback = null
        if (cb != null && uri != null) {
            cb { jsonContent ->
                withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                            out.write(jsonContent.toByteArray(Charsets.UTF_8))
                            out.flush()
                        } ?: error("无法写入所选文件")
                    }
                }
            }
        }
    }

    val backupImportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingBackupImportCallback
        pendingBackupImportCallback = null
        if (cb != null) {
            if (uri == null) cb(null)
            else scope.launch {
                val res = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input ->
                            input.readBytes().toString(Charsets.UTF_8)
                        } ?: error("无法读取所选文件")
                    }
                }
                cb(res)
            }
        }
    }

    return remember(context) {
        object : PlatformActions {
            override val supportsDynamicColor: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
            override val supportsDesktopWallpaperSync: Boolean = true
            override val supportsAppUpdateInstall: Boolean = true
            override val supportsEnginePlugins: Boolean = true
            override val supportsStorageModeSwitch: Boolean = true
            override val supportsBuiltinPlayerToggle: Boolean = true
            override val supportsCellularLimit: Boolean = true
            override val defaultUserAgent: String = "velaDL/0.1 (Android)"

            override fun appFilesDir(): File = context.applicationContext.filesDir
            override fun appCacheDir(): File = context.applicationContext.cacheDir

            override fun copyText(text: String, label: String): Boolean {
                if (text.isBlank()) return false
                val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
                clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
                return true
            }

            override fun readClipboardText(): String? {
                val cm = context.getSystemService(ClipboardManager::class.java) ?: return null
                return cm.primaryClip?.getItemAt(0)?.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            }

            override fun openUrl(url: String): Boolean = runCatching {
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            }.getOrDefault(false)

            override fun hasPublicStorageAccess(): Boolean =
                hasAndroidPublicStorageAccess(context)

            override fun requestPublicStorageAccess() {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    runCatching { context.startActivity(intent) }.onFailure {
                        context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                } else if (!hasPublicStorageAccess()) {
                    legacyStorageLauncher.launch(
                        arrayOf(
                            android.Manifest.permission.READ_EXTERNAL_STORAGE,
                            android.Manifest.permission.WRITE_EXTERNAL_STORAGE,
                        ),
                    )
                } else {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:${context.packageName}")
                    }
                    context.startActivity(intent)
                }
            }

            override fun getPreference(namespace: String, key: String): String? =
                context.getSharedPreferences(namespace, Context.MODE_PRIVATE).getString(key, null)

            override fun putPreference(namespace: String, key: String, value: String?) {
                val editor = context.getSharedPreferences(namespace, Context.MODE_PRIVATE).edit()
                if (value == null) editor.remove(key) else editor.putString(key, value)
                editor.apply()
            }

            override fun pickTorrentFile(onResult: (PickedFile?) -> Unit) {
                pendingTorrentCallback = onResult
                torrentPicker.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*"))
            }

            override fun pickPluginFile(onResult: (PickedFile?) -> Unit) {
                pendingPluginCallback = onResult
                pluginPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
            }

            override fun pickEnginePluginFile(onResult: (PickedFile?) -> Unit) {
                pendingEnginePluginCallback = onResult
                enginePluginPicker.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
            }

            override fun pickImageFile(onResult: (PickedFile?) -> Unit) {
                pendingImageCallback = onResult
                imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }

            override fun pickBackupForExport(
                suggestedName: String,
                onTargetReady: (suspend (String) -> Result<Unit>) -> Unit,
            ) {
                pendingBackupExportCallback = onTargetReady
                backupExportLauncher.launch(suggestedName)
            }

            override fun pickBackupForImport(onResult: (Result<String>?) -> Unit) {
                pendingBackupImportCallback = onResult
                backupImportLauncher.launch(arrayOf("application/json", "*/*"))
            }
        }
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()
