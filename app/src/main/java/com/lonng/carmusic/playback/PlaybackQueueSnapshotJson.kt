package com.lonng.carmusic.playback

import kotlinx.serialization.json.Json

object PlaybackQueueSnapshotJson {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    fun encode(snapshot: PlaybackQueueSnapshot): String = json.encodeToString(PlaybackQueueSnapshot.serializer(), snapshot)
    fun decode(value: String): PlaybackQueueSnapshot = json.decodeFromString(PlaybackQueueSnapshot.serializer(), value)
}
