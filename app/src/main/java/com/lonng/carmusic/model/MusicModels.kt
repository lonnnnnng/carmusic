package com.lonng.carmusic.model

import kotlinx.serialization.Serializable

@Serializable
data class SourceId(val value: String)

@Serializable
enum class Quality(val lxName: String) {
    K128("128k"),
    K320("320k"),
    FLAC("flac"),
    FLAC_24BIT("flac24bit");

    companion object {
        fun fromLxName(name: String): Quality? = entries.firstOrNull { it.lxName == name }
    }
}

@Serializable
data class MusicItem(
    val id: String,
    val source: SourceId,
    val name: String,
    val singers: List<String>,
    val albumName: String? = null,
    val durationMs: Long? = null,
    val artworkUrl: String? = null,
    val qualities: Set<Quality> = emptySet(),
    val sourceExtra: Map<String, String> = emptyMap(),
)

fun MusicItem.playbackIdentityKey(): String {
    val stableId = id.takeIf { it.isNotBlank() }
        ?: sourceExtra["songmid"]?.takeIf { it.isNotBlank() }
        ?: sourceExtra["hash"]?.takeIf { it.isNotBlank() }
        ?: sourceExtra["uri"]?.takeIf { it.isNotBlank() }
        ?: sourceExtra["mediaStoreId"]?.takeIf { it.isNotBlank() }
        ?: listOf(
            name,
            singers.joinToString("/"),
            albumName.orEmpty(),
            durationMs?.toString().orEmpty(),
        ).joinToString("|")
    return "${source.value}:$stableId"
}

@Serializable
data class ResolvedMusicUrl(
    val music: MusicItem,
    val url: String,
    val quality: Quality,
    val fromCache: Boolean,
    val toggled: Boolean,
    val resolverSourceId: String? = null,
)

@Serializable
data class LyricInfo(
    val musicKey: String,
    val source: SourceId,
    val lyric: String,
    val translatedLyric: String? = null,
    val romanizedLyric: String? = null,
    val updatedAt: Long,
)

@Serializable
data class ArtworkInfo(
    val musicKey: String,
    val source: SourceId,
    val remoteUrl: String? = null,
    val localPath: String,
    val mimeType: String? = null,
    val byteSize: Long,
    val updatedAt: Long,
)

@Serializable
data class AudioCacheInfo(
    val musicKey: String,
    val source: SourceId,
    val quality: Quality,
    val localPath: String,
    val sourceUrl: String,
    val mimeType: String? = null,
    val byteSize: Long,
    val updatedAt: Long,
)

@Serializable
data class PlaybackPositionInfo(
    val musicKey: String,
    val positionMs: Long,
    val durationMs: Long? = null,
    val updatedAt: Long,
)

@Serializable
data class ParsedLyric(
    val metadata: Map<String, String>,
    val lines: List<LyricLine>,
)

@Serializable
data class LyricLine(
    val timeMs: Long,
    val text: String,
)
