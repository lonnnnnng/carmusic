package com.lonng.carmusic.playback

import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.PlaybackPositionInfo
import com.lonng.carmusic.model.Quality
import com.lonng.carmusic.model.ResolvedMusicUrl
import com.lonng.carmusic.model.SourceId
import com.lonng.carmusic.resolver.MusicResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackControllerTest {
    @Test
    fun seekingBackToZeroReplacesPreviousResumePoint() = runTest {
        val music= song("start-again").copy(durationMs=180000)
        val player=RecordingPlayerEngine()
        val saved=mutableListOf<Long>()
        val controller=PlaybackController(DeferredResolver(mapOf(music.id to CompletableDeferred(resolved(music,"https://example.test/song.mp3")))),player,
            savePlaybackPosition={_,position,_->saved+=position})
        controller.resolveAndPlay(music,Quality.K128)
        player.state.value=player.state.value.copy(currentPositionMs=120000)
        controller.saveCurrentPlaybackPosition()
        player.state.value=player.state.value.copy(currentPositionMs=0)
        controller.saveCurrentPlaybackPosition()
        assertEquals(listOf(120000L,0L),saved)
    }
    @Test
    fun clearingPlaybackRejectsLateResolvedUrl() = runTest {
        val music = song("stopped")
        val result = CompletableDeferred<ResolvedMusicUrl>()
        val player = RecordingPlayerEngine()
        val controller = PlaybackController(DeferredResolver(mapOf(music.id to result)), player)
        val request = async { controller.resolveAndPlay(music, Quality.K320) }
        runCurrent()
        controller.clearCurrentPlayback()
        result.complete(resolved(music, "https://example.test/stale.mp3"))
        assertTrue(request.await() is PlaybackRequestResult.Ignored)
        assertTrue(player.played.isEmpty())
        assertEquals(PlaybackUiState.Idle, controller.state.value)
    }

    @Test
    fun ignoresStaleResolvedRequestWhenNewerRequestHasAlreadyStartedPlayback() = runTest {
        val firstMusic = song("first")
        val secondMusic = song("second")
        val firstResultDeferred = CompletableDeferred<ResolvedMusicUrl>()
        val secondResultDeferred = CompletableDeferred<ResolvedMusicUrl>()
        val resolver = DeferredResolver(
            mapOf(
                firstMusic.id to firstResultDeferred,
                secondMusic.id to secondResultDeferred,
            ),
        )
        val player = RecordingPlayerEngine()
        val playHistory = mutableListOf<Pair<String, Quality>>()
        val requestIds = ArrayDeque(listOf("request-first", "request-second"))
        val controller = PlaybackController(
            resolver = resolver,
            player = player,
            recordPlay = { music, quality -> playHistory += music.id to quality },
            requestIdProvider = { requestIds.removeFirst() },
        )

        val first = async {
            controller.resolveAndPlay(firstMusic, Quality.K320)
        }
        runCurrent()

        val second = async {
            controller.resolveAndPlay(secondMusic, Quality.K320)
        }
        runCurrent()

        secondResultDeferred.complete(resolved(secondMusic, "https://example.test/second.mp3"))
        runCurrent()
        firstResultDeferred.complete(resolved(firstMusic, "https://example.test/first.mp3"))
        runCurrent()

        val secondResult = second.await()
        val firstResult = first.await()

        assertTrue(secondResult is PlaybackRequestResult.Played)
        assertTrue(firstResult is PlaybackRequestResult.Ignored)
        assertEquals(listOf(RecordedPlayback("https://example.test/second.mp3", PlaybackMetadata(title = "Song second", artist = "Singer"))), player.played)
        assertEquals(listOf("second" to Quality.K320), playHistory)
        assertEquals(
            PlaybackUiState.Playing(
                music = secondMusic,
                quality = Quality.K320,
                fromCache = false,
            ),
            controller.state.value,
        )
    }

    @Test
    fun publishesErrorOnlyForCurrentRequest() = runTest {
        val firstMusic = song("first")
        val secondMusic = song("second")
        val firstResultDeferred = CompletableDeferred<ResolvedMusicUrl>()
        val secondResultDeferred = CompletableDeferred<ResolvedMusicUrl>()
        val resolver = DeferredResolver(
            mapOf(
                firstMusic.id to firstResultDeferred,
                secondMusic.id to secondResultDeferred,
            ),
        )
        val player = RecordingPlayerEngine()
        val requestIds = ArrayDeque(listOf("request-first", "request-second"))
        val controller = PlaybackController(
            resolver = resolver,
            player = player,
            requestIdProvider = { requestIds.removeFirst() },
        )

        val first = async {
            controller.resolveAndPlay(firstMusic, Quality.K320)
        }
        runCurrent()

        val second = async {
            controller.resolveAndPlay(secondMusic, Quality.K320)
        }
        runCurrent()

        secondResultDeferred.completeExceptionally(IllegalArgumentException("current failure"))
        runCurrent()
        firstResultDeferred.completeExceptionally(IllegalStateException("stale failure"))
        runCurrent()

        assertTrue(second.await() is PlaybackRequestResult.Failed)
        assertTrue(first.await() is PlaybackRequestResult.Ignored)
        assertEquals(
            PlaybackUiState.Error(
                music = secondMusic,
                message = "current failure",
            ),
            controller.state.value,
        )
        assertEquals(emptyList<RecordedPlayback>(), player.played)
    }

    @Test
    fun passesResolvedMusicMetadataToPlayerEngine() = runTest {
        val music = MusicItem(
            id = "song-with-metadata",
            source = SourceId("kw"),
            name = "Metadata Song",
            singers = listOf("Singer A", "Singer B"),
            albumName = "Album",
            artworkUrl = "https://image.example.test/cover.jpg",
            qualities = setOf(Quality.K320),
            sourceExtra = mapOf("songmid" to "song-with-metadata"),
        )
        val resolver = ImmediateResolver(resolved(music, "https://example.test/metadata.mp3"))
        val player = RecordingPlayerEngine()
        val controller = PlaybackController(
            resolver = resolver,
            player = player,
            requestIdProvider = { "request-metadata" },
        )

        val result = controller.resolveAndPlay(music, Quality.K320)

        assertTrue(result is PlaybackRequestResult.Played)
        assertEquals(
            listOf(
                RecordedPlayback(
                    url = "https://example.test/metadata.mp3",
                    metadata = PlaybackMetadata(
                        title = "Metadata Song",
                        artist = "Singer A / Singer B",
                        albumTitle = "Album",
                        artworkUri = "https://image.example.test/cover.jpg",
                    ),
                ),
            ),
            player.played,
        )
    }

    @Test
    fun ignoresPlaybackHistoryCancellationAfterStartingPlayback() = runTest {
        val music = song("history-cancel")
        val resolver = ImmediateResolver(resolved(music, "https://example.test/history-cancel.mp3"))
        val player = RecordingPlayerEngine()
        val controller = PlaybackController(
            resolver = resolver,
            player = player,
            recordPlay = { _, _ ->
                throw CancellationException("The coroutine scope left the composition")
            },
            requestIdProvider = { "request-history-cancel" },
        )

        val result = controller.resolveAndPlay(music, Quality.K320)

        assertTrue(result is PlaybackRequestResult.Played)
        assertNull((result as PlaybackRequestResult.Played).recordError)
        assertEquals(
            listOf(
                RecordedPlayback(
                    url = "https://example.test/history-cancel.mp3",
                    metadata = PlaybackMetadata(title = "Song history-cancel", artist = "Singer"),
                ),
            ),
            player.played,
        )
        assertEquals(
            PlaybackUiState.Playing(
                music = music,
                quality = Quality.K320,
                fromCache = false,
            ),
            controller.state.value,
        )
    }

    @Test
    fun restoresSavedPlaybackPositionWhenSettingIsEnabled() = runTest {
        val music = song("resume").copy(durationMs = 180_000L)
        val resolver = ImmediateResolver(resolved(music, "https://example.test/resume.mp3"))
        val player = RecordingPlayerEngine()
        val controller = PlaybackController(
            resolver = resolver,
            player = player,
            getPlaybackPosition = {
                PlaybackPositionInfo(
                    musicKey = "kw:resume",
                    positionMs = 42_000L,
                    durationMs = 180_000L,
                    updatedAt = 1_000L,
                )
            },
            requestIdProvider = { "request-resume" },
        )

        controller.resolveAndPlay(music, Quality.K320)

        assertEquals(
            listOf(
                RecordedPlayback(
                    url = "https://example.test/resume.mp3",
                    metadata = PlaybackMetadata(title = "Song resume", artist = "Singer"),
                    startPositionMs = 42_000L,
                ),
            ),
            player.played,
        )
    }

    @Test
    fun skipsSavedPlaybackPositionWhenRequestDisablesRestore() = runTest {
        val music = song("next").copy(durationMs = 180_000L)
        val resolver = ImmediateResolver(resolved(music, "https://example.test/next.mp3"))
        val player = RecordingPlayerEngine()
        val controller = PlaybackController(
            resolver = resolver,
            player = player,
            getPlaybackPosition = {
                PlaybackPositionInfo(
                    musicKey = "kw:next",
                    positionMs = 42_000L,
                    durationMs = 180_000L,
                    updatedAt = 1_000L,
                )
            },
            requestIdProvider = { "request-next" },
        )

        controller.resolveAndPlay(
            music = music,
            preferredQuality = Quality.K320,
            restoreSavedPosition = false,
        )

        assertEquals(0L, player.played.single().startPositionMs)
    }

    @Test
    fun explicitReplaySkipsSavedPlaybackPositionForSameSong() = runTest {
        val music = song("same-song").copy(durationMs = 180_000L)
        val resolver = ImmediateResolver(resolved(music, "https://example.test/same-song.mp3"))
        val player = RecordingPlayerEngine()
        val controller = PlaybackController(
            resolver = resolver,
            player = player,
            getPlaybackPosition = {
                PlaybackPositionInfo(
                    musicKey = "kw:same-song",
                    positionMs = 60_000L,
                    durationMs = 180_000L,
                    updatedAt = 1_000L,
                )
            },
            requestIdProvider = { "request-same-song" },
        )

        controller.resolveAndPlay(
            music = music,
            preferredQuality = Quality.K320,
            restoreSavedPosition = false,
        )

        assertEquals(0L, player.played.single().startPositionMs)
    }

    @Test
    fun skipsSavedPlaybackPositionWhenSettingIsDisabled() = runTest {
        val music = song("disabled")
        val resolver = ImmediateResolver(resolved(music, "https://example.test/disabled.mp3"))
        val player = RecordingPlayerEngine().apply {
            applySettings(PlaybackSettings(savePlayPosition = false))
        }
        val controller = PlaybackController(
            resolver = resolver,
            player = player,
            getPlaybackPosition = {
                PlaybackPositionInfo(
                    musicKey = "kw:disabled",
                    positionMs = 42_000L,
                    durationMs = 180_000L,
                    updatedAt = 1_000L,
                )
            },
            requestIdProvider = { "request-disabled" },
        )

        controller.resolveAndPlay(music, Quality.K320)

        assertEquals(0L, player.played.single().startPositionMs)
    }

    @Test
    fun savesCurrentPlaybackPositionBeforeStartingNewMusic() = runTest {
        val firstMusic = song("first").copy(durationMs = 180_000L)
        val secondMusic = song("second")
        val resolver = DeferredResolver(
            mapOf(
                firstMusic.id to CompletableDeferred(resolved(firstMusic, "https://example.test/first.mp3")),
                secondMusic.id to CompletableDeferred(resolved(secondMusic, "https://example.test/second.mp3")),
            ),
        )
        val player = RecordingPlayerEngine()
        val savedPositions = mutableListOf<SavedPlaybackPosition>()
        val requestIds = ArrayDeque(listOf("request-first", "request-second"))
        val controller = PlaybackController(
            resolver = resolver,
            player = player,
            savePlaybackPosition = { music, positionMs, durationMs ->
                savedPositions += SavedPlaybackPosition(music.id, positionMs, durationMs)
            },
            requestIdProvider = { requestIds.removeFirst() },
        )

        controller.resolveAndPlay(firstMusic, Quality.K320)
        player.state.value = player.state.value.copy(
            currentPositionMs = 31_000L,
            durationMs = 180_000L,
        )
        controller.resolveAndPlay(secondMusic, Quality.K320)

        assertEquals(
            listOf(SavedPlaybackPosition("first", 31_000L, 180_000L)),
            savedPositions,
        )
    }

    @Test
    fun stopsCurrentPlaybackImmediatelyWhenStartingNextResolveRequest() = runTest {
        val firstMusic = song("first").copy(durationMs = 180_000L)
        val secondMusic = song("second")
        val secondResultDeferred = CompletableDeferred<ResolvedMusicUrl>()
        val resolver = DeferredResolver(
            mapOf(
                firstMusic.id to CompletableDeferred(resolved(firstMusic, "https://example.test/first.mp3")),
                secondMusic.id to secondResultDeferred,
            ),
        )
        val player = RecordingPlayerEngine()
        val savedPositions = mutableListOf<SavedPlaybackPosition>()
        val requestIds = ArrayDeque(listOf("request-first", "request-second"))
        val controller = PlaybackController(
            resolver = resolver,
            player = player,
            savePlaybackPosition = { music, positionMs, durationMs ->
                savedPositions += SavedPlaybackPosition(music.id, positionMs, durationMs)
            },
            requestIdProvider = { requestIds.removeFirst() },
        )

        controller.resolveAndPlay(firstMusic, Quality.K320)
        player.state.value = player.state.value.copy(
            currentPositionMs = 30_000L,
            durationMs = 180_000L,
        )

        val second = async {
            controller.resolveAndPlay(secondMusic, Quality.K320)
        }
        runCurrent()

        assertEquals(1, player.stopCount)
        assertNull(player.state.value.currentUrl)
        assertEquals(0L, player.state.value.currentPositionMs)
        assertEquals(
            PlaybackUiState.ResolvingUrl(
                ResolveRequest(
                    requestId = "request-second",
                    music = secondMusic,
                    preferredQuality = Quality.K320,
                    refresh = false,
                    restoreSavedPosition = true,
                ),
            ),
            controller.state.value,
        )
        assertEquals(
            listOf(SavedPlaybackPosition("first", 30_000L, 180_000L)),
            savedPositions,
        )

        secondResultDeferred.complete(resolved(secondMusic, "https://example.test/second.mp3"))
        runCurrent()

        assertTrue(second.await() is PlaybackRequestResult.Played)
    }

    @Test
    fun preservesCurrentMediaWhileAutomaticNextTrackIsResolving() = runTest {
        val firstMusic = song("first").copy(durationMs = 180_000L)
        val secondMusic = song("second")
        val secondResultDeferred = CompletableDeferred<ResolvedMusicUrl>()
        val resolver = DeferredResolver(
            mapOf(
                firstMusic.id to CompletableDeferred(resolved(firstMusic, "https://example.test/first.mp3")),
                secondMusic.id to secondResultDeferred,
            ),
        )
        val player = RecordingPlayerEngine()
        val savedPositions = mutableListOf<SavedPlaybackPosition>()
        val requestIds = ArrayDeque(listOf("request-first", "request-second"))
        val controller = PlaybackController(
            resolver = resolver,
            player = player,
            savePlaybackPosition = { music, positionMs, durationMs ->
                savedPositions += SavedPlaybackPosition(music.id, positionMs, durationMs)
            },
            requestIdProvider = { requestIds.removeFirst() },
        )

        controller.resolveAndPlay(firstMusic, Quality.K320)
        player.state.value = player.state.value.copy(
            currentPositionMs = 30_000L,
            durationMs = 180_000L,
        )

        val second = async {
            controller.resolveAndPlay(
                music = secondMusic,
                preferredQuality = Quality.K320,
                preserveCurrentMediaDuringResolve = true,
            )
        }
        runCurrent()

        assertEquals(0, player.stopCount)
        assertEquals("https://example.test/first.mp3", player.state.value.currentUrl)
        assertEquals(30_000L, player.state.value.currentPositionMs)
        assertEquals(
            PlaybackUiState.ResolvingUrl(
                ResolveRequest(
                    requestId = "request-second",
                    music = secondMusic,
                    preferredQuality = Quality.K320,
                    refresh = false,
                    restoreSavedPosition = true,
                    preserveCurrentMediaDuringResolve = true,
                ),
            ),
            controller.state.value,
        )
        assertEquals(
            listOf(SavedPlaybackPosition("first", 30_000L, 180_000L)),
            savedPositions,
        )

        secondResultDeferred.complete(resolved(secondMusic, "https://example.test/second.mp3"))
        runCurrent()

        assertTrue(second.await() is PlaybackRequestResult.Played)
    }

    @Test
    fun directUrlPlaybackRecordsHistoryAndRestoresPosition() = runTest {
        val localMusic = MusicItem(
            id = "content://media/external/audio/media/42",
            source = SourceId("local"),
            name = "Local Song",
            singers = listOf("Local file"),
            durationMs = 200_000L,
            sourceExtra = mapOf("uri" to "content://media/external/audio/media/42"),
        )
        val player = RecordingPlayerEngine()
        val playHistory = mutableListOf<Pair<String, Quality>>()
        val controller = PlaybackController(
            resolver = ImmediateResolver(resolved(song("unused"), "https://example.test/unused.mp3")),
            player = player,
            recordPlay = { music, quality -> playHistory += music.id to quality },
            getPlaybackPosition = {
                PlaybackPositionInfo(
                    musicKey = "local:${localMusic.id}",
                    positionMs = 12_000L,
                    durationMs = 200_000L,
                    updatedAt = 1_000L,
                )
            },
            requestIdProvider = { "request-local" },
        )

        val result = controller.playDirectUrl(localMusic, localMusic.sourceExtra.getValue("uri"))

        assertTrue(result is PlaybackRequestResult.Played)
        assertEquals(
            listOf(
                RecordedPlayback(
                    url = "content://media/external/audio/media/42",
                    metadata = PlaybackMetadata(title = "Local Song", artist = "Local file"),
                    startPositionMs = 12_000L,
                ),
            ),
            player.played,
        )
        assertEquals(listOf(localMusic.id to Quality.K320), playHistory)
        assertEquals(
            PlaybackUiState.Playing(
                music = localMusic,
                quality = Quality.K320,
                fromCache = false,
            ),
            controller.state.value,
        )
    }

    @Test
    fun directUrlPlaybackSavesPreviousPositionBeforeStarting() = runTest {
        val firstMusic = song("first").copy(durationMs = 180_000L)
        val localMusic = song("local").copy(source = SourceId("local"))
        val resolver = ImmediateResolver(resolved(firstMusic, "https://example.test/first.mp3"))
        val player = RecordingPlayerEngine()
        val savedPositions = mutableListOf<SavedPlaybackPosition>()
        val requestIds = ArrayDeque(listOf("request-first", "request-local"))
        val controller = PlaybackController(
            resolver = resolver,
            player = player,
            savePlaybackPosition = { music, positionMs, durationMs ->
                savedPositions += SavedPlaybackPosition(music.id, positionMs, durationMs)
            },
            requestIdProvider = { requestIds.removeFirst() },
        )

        controller.resolveAndPlay(firstMusic, Quality.K320)
        player.state.value = player.state.value.copy(
            currentPositionMs = 58_000L,
            durationMs = 180_000L,
        )
        controller.playDirectUrl(localMusic, "content://media/external/audio/media/local")

        assertEquals(
            listOf(SavedPlaybackPosition("first", 58_000L, 180_000L)),
            savedPositions,
        )
    }

    @Test
    fun directUrlPlaybackCanBeMarkedAsCachePlayback() = runTest {
        val cachedMusic = song("cached").copy(
            id = "/tmp/cached.mp3",
            source = SourceId("local"),
        )
        val player = RecordingPlayerEngine()
        val controller = PlaybackController(
            resolver = ImmediateResolver(resolved(song("unused"), "https://example.test/unused.mp3")),
            player = player,
            requestIdProvider = { "request-cached" },
        )

        val result = controller.playDirectUrl(
            music = cachedMusic,
            url = "file:///tmp/cached.mp3",
            fromCache = true,
        )

        assertTrue(result is PlaybackRequestResult.Played)
        assertEquals(
            PlaybackUiState.Playing(
                music = cachedMusic,
                quality = Quality.K320,
                fromCache = true,
                displayMusic = cachedMusic,
            ),
            controller.state.value,
        )
    }

    @Test
    fun usesLocalFallbackWhenResolveFails() = runTest {
        val music = song("offline")
        val cachedMusic = music.copy(
            id = "/tmp/offline.mp3",
            source = SourceId("local"),
            sourceExtra = mapOf("uri" to "file:///tmp/offline.mp3"),
        )
        val player = RecordingPlayerEngine()
        val playHistory = mutableListOf<Pair<String, Quality>>()
        val controller = PlaybackController(
            resolver = FailingResolver(IllegalStateException("network unavailable")),
            player = player,
            recordPlay = { playedMusic, quality -> playHistory += playedMusic.id to quality },
            requestIdProvider = { "request-offline" },
        )

        val result = controller.resolveAndPlay(
            music = music,
            preferredQuality = Quality.K320,
            fallbackProvider = {
                LocalPlaybackFallback(
                    music = cachedMusic,
                    url = "file:///tmp/offline.mp3",
                    quality = Quality.K320,
                )
            },
        )

        assertTrue(result is PlaybackRequestResult.Played)
        assertEquals(
            listOf(
                RecordedPlayback(
                    url = "file:///tmp/offline.mp3",
                    metadata = PlaybackMetadata(title = "Song offline", artist = "Singer"),
                ),
            ),
            player.played,
        )
        assertEquals(listOf("/tmp/offline.mp3" to Quality.K320), playHistory)
        assertEquals(
            PlaybackUiState.Playing(
                music = cachedMusic,
                quality = Quality.K320,
                fromCache = true,
                displayMusic = music,
            ),
            controller.state.value,
        )
    }

    private fun song(id: String) = MusicItem(
        id = id,
        source = SourceId("kw"),
        name = "Song $id",
        singers = listOf("Singer"),
        qualities = setOf(Quality.K320),
        sourceExtra = mapOf("songmid" to id),
    )

    private fun resolved(
        music: MusicItem,
        url: String,
    ) = ResolvedMusicUrl(
        music = music,
        url = url,
        quality = Quality.K320,
        fromCache = false,
        toggled = false,
    )

    private class DeferredResolver(
        private val results: Map<String, CompletableDeferred<ResolvedMusicUrl>>,
    ) : MusicResolver {
        override suspend fun resolve(
            music: MusicItem,
            preferredQuality: Quality,
            refresh: Boolean,
            allowToggleSource: Boolean,
        ): ResolvedMusicUrl {
            return results.getValue(music.id).await()
        }
    }

    private class ImmediateResolver(
        private val result: ResolvedMusicUrl,
    ) : MusicResolver {
        override suspend fun resolve(
            music: MusicItem,
            preferredQuality: Quality,
            refresh: Boolean,
            allowToggleSource: Boolean,
        ): ResolvedMusicUrl = result
    }

    private class FailingResolver(
        private val error: Throwable,
    ) : MusicResolver {
        override suspend fun resolve(
            music: MusicItem,
            preferredQuality: Quality,
            refresh: Boolean,
            allowToggleSource: Boolean,
        ): ResolvedMusicUrl {
            throw error
        }
    }

    private data class RecordedPlayback(
        val url: String,
        val metadata: PlaybackMetadata,
        val startPositionMs: Long = 0,
    )

    private data class SavedPlaybackPosition(
        val musicId: String,
        val positionMs: Long,
        val durationMs: Long?,
    )

    private class RecordingPlayerEngine : PlayerEngine {
        override val state = MutableStateFlow(PlayerState())
        val played = mutableListOf<RecordedPlayback>()
        var stopCount = 0

        override fun playUrl(
            url: String,
            metadata: PlaybackMetadata,
            startPositionMs: Long,
        ) {
            played += RecordedPlayback(url, metadata, startPositionMs)
            state.value = PlayerState(
                isPlaying = true,
                currentUrl = url,
                currentPositionMs = startPositionMs,
                message = "Playing",
            )
        }

        override fun applySettings(settings: PlaybackSettings) {
            val sanitized = settings.sanitized()
            state.value = state.value.copy(
                volume = sanitized.volume,
                playbackRate = sanitized.playbackRate,
                savePlayPosition = sanitized.savePlayPosition,
                handleAudioFocus = sanitized.handleAudioFocus,
                showNotificationArtwork = sanitized.showNotificationArtwork,
            )
        }

        override fun play() = Unit

        override fun pause() = Unit

        override fun stop() {
            stopCount += 1
            state.value = state.value.copy(
                isPlaying = false,
                isBuffering = false,
                currentUrl = null,
                currentPositionMs = 0,
                durationMs = null,
                message = "Stopped",
                playbackErrorMessage = null,
            )
        }

        override fun seekTo(positionMs: Long) = Unit

        override fun release() = Unit
    }
}
