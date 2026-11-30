package com.lonng.carmusic.resolver

import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.Quality
import com.lonng.carmusic.model.ResolvedMusicUrl

interface MusicResolver {
    suspend fun resolve(
        music: MusicItem,
        preferredQuality: Quality,
        refresh: Boolean = false,
        allowToggleSource: Boolean = false,
    ): ResolvedMusicUrl

    suspend fun invalidate(
        music: MusicItem,
        quality: Quality,
        url: String,
        resolverSourceId: String? = null,
    ) = Unit
}
