package dev.koft.veladl.domain.model

data class ParsedTorrentMetadata(
    val infoHash: String,
    val title: String,
    val magnetUri: String,
    val totalBytes: Long,
    val files: List<TorrentFileEntry>,
    val torrentBytes: ByteArray?,
)
