package dev.koft.veladl.player

import android.content.Context
import android.content.Intent
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class PlayerSubtitleItem(
    val id: String,
    val label: String,
    val uri: String,
    val mimeType: String,
    val language: String? = null,
    val isLocalFile: Boolean = false,
)

@Serializable
data class PlayerEpisodeItem(
    val fileIndex: Int,
    val fileName: String,
    val title: String,
    val sizeBytes: Long = 0L,
)

@Serializable
data class PlayerRequest(
    val taskId: String,
    val fileIndex: Int,
    val title: String,
    val fileName: String,
    val sourceUri: String,
    val isLocalFile: Boolean,
    val sequentialStreaming: Boolean = false,
    val preferredExternalPackage: String = "",
    val subtitles: List<PlayerSubtitleItem> = emptyList(),
    val episodes: List<PlayerEpisodeItem> = emptyList(),
) {
    val positionKey: String
        get() = if (taskId.isNotBlank()) "${taskId.lowercase()}:$fileIndex" else sourceUri

    fun toIntent(context: Context): Intent = Intent(context, PlayerActivity::class.java).apply {
        putExtra(EXTRA_REQUEST_JSON, playerJson.encodeToString(this@PlayerRequest))
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    }

    companion object {
        private const val EXTRA_REQUEST_JSON = "vela_player_request_json"

        private val playerJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        fun fromIntent(intent: Intent?): PlayerRequest? {
            val raw = intent?.getStringExtra(EXTRA_REQUEST_JSON)?.takeIf { it.isNotBlank() } ?: return null
            return runCatching { playerJson.decodeFromString<PlayerRequest>(raw) }.getOrNull()
        }
    }
}
