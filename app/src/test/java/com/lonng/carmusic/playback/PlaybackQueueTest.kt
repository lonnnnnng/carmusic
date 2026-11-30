package com.lonng.carmusic.playback

import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.Quality
import com.lonng.carmusic.model.SourceId
import com.lonng.carmusic.model.playbackIdentityKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaybackQueueTest {
    @Test
    fun replaceAllSanitizesDuplicatesAndSelectsStartIndex() {
        val queue = PlaybackQueue()

        val selected = queue.replaceAll(
            items = listOf(song("1"), song("2"), song("1")),
            startIndex = 9,
        )

        assertEquals("2", selected?.id)
        assertEquals(listOf("1", "2"), queue.state.value.items.map { it.id })
        assertEquals(1, queue.state.value.currentIndex)
    }

    @Test
    fun sequenceModeStopsAtQueueEdges() {
        val queue = PlaybackQueue()
        queue.replaceAll(listOf(song("1"), song("2")), startIndex = 0)

        assertEquals("2", queue.next()?.id)
        assertNull(queue.next())
        assertEquals("1", queue.previous()?.id)
        assertNull(queue.previous())
    }

    @Test
    fun repeatAllWrapsAtQueueEdges() {
        val queue = PlaybackQueue()
        queue.replaceAll(listOf(song("1"), song("2")), startIndex = 0)
        queue.setPlayMode(PlayMode.REPEAT_ALL)

        assertEquals(PlayMode.REPEAT_ALL, queue.state.value.playMode)
        assertEquals("2", queue.previous()?.id)
        assertEquals("1", queue.next()?.id)
    }

    @Test
    fun repeatOneKeepsCurrentItemForAutomaticAdvance() {
        val queue = PlaybackQueue()
        queue.replaceAll(listOf(song("1"), song("2")), startIndex = 0)
        queue.cyclePlayMode()
        queue.cyclePlayMode()

        assertEquals(PlayMode.REPEAT_ONE, queue.state.value.playMode)
        assertEquals("1", queue.next(userInitiated = false)?.id)
        assertEquals("2", queue.next(userInitiated = true)?.id)
    }

    @Test
    fun failedTrackSkipWalksForwardOnceAndStopsAtSequenceEnd() {
        val queue = PlaybackQueue()
        queue.replaceAll(listOf(song("1"), song("2"), song("3")), startIndex = 0)
        val visited = linkedSetOf(song("1").playbackIdentityKey())

        val second = queue.nextAfterFailure(visited)
        assertEquals("2", second?.id)
        visited += second!!.playbackIdentityKey()
        val third = queue.nextAfterFailure(visited)
        assertEquals("3", third?.id)
        visited += third!!.playbackIdentityKey()

        assertNull(queue.nextAfterFailure(visited))
    }

    @Test
    fun failedTrackSkipLeavesRepeatOneAndDoesNotRetryFailedSong() {
        val queue = PlaybackQueue()
        queue.replaceAll(listOf(song("1"), song("2")), startIndex = 0)
        queue.setPlayMode(PlayMode.REPEAT_ONE)

        assertEquals("2", queue.nextAfterFailure(setOf(song("1").playbackIdentityKey()))?.id)
        assertNull(queue.nextAfterFailure(setOf(song("1").playbackIdentityKey(), song("2").playbackIdentityKey())))
    }

    @Test
    fun failedTrackSkipWrapsRepeatAllButVisitsEachItemOnlyOnce() {
        val queue = PlaybackQueue()
        queue.replaceAll(listOf(song("1"), song("2"), song("3")), startIndex = 2)
        queue.setPlayMode(PlayMode.REPEAT_ALL)
        val visited = linkedSetOf(song("3").playbackIdentityKey())

        assertEquals("1", queue.nextAfterFailure(visited)?.id)
        visited += song("1").playbackIdentityKey()
        assertEquals("2", queue.nextAfterFailure(visited)?.id)
        visited += song("2").playbackIdentityKey()
        assertNull(queue.nextAfterFailure(visited))
    }

    @Test
    fun failedTrackSkipShuffleSelectsOnlyUnvisitedItems() {
        val queue = PlaybackQueue(randomIndex = { 0 })
        queue.replaceAll(listOf(song("1"), song("2"), song("3")), startIndex = 0)
        queue.setPlayMode(PlayMode.SHUFFLE)
        val visited = linkedSetOf(song("1").playbackIdentityKey())

        val next = queue.nextAfterFailure(visited)
        assertEquals("2", next?.id)
        visited += requireNotNull(next).playbackIdentityKey()
        assertEquals("3", queue.nextAfterFailure(visited)?.id)
    }

    @Test
    fun shuffleAvoidsRepeatingCurrentWhenPossible() {
        val queue = PlaybackQueue(randomIndex = { 0 })
        queue.replaceAll(listOf(song("1"), song("2"), song("3")), startIndex = 0)
        queue.cyclePlayMode()

        assertEquals(PlayMode.SHUFFLE, queue.state.value.playMode)
        assertEquals("2", queue.next()?.id)
    }

    @Test
    fun cyclePlayModeSkipsLegacyRepeatAllMode() {
        val queue = PlaybackQueue()

        assertEquals(PlayMode.SHUFFLE, queue.cyclePlayMode())
        assertEquals(PlayMode.REPEAT_ONE, queue.cyclePlayMode())
        assertEquals(PlayMode.SEQUENCE, queue.cyclePlayMode())

        queue.setPlayMode(PlayMode.REPEAT_ALL)
        assertEquals(PlayMode.SEQUENCE, queue.cyclePlayMode())
    }

    @Test
    fun restoresSnapshotWithSanitizedIndexAndPlayMode() {
        val queue = PlaybackQueue()

        val current = queue.restore(
            PlaybackQueueSnapshot(
                items = listOf(song("1"), song("2"), song("2")),
                currentIndex = 9,
                playMode = PlayMode.SHUFFLE,
            ),
        )

        assertEquals("2", current?.id)
        assertEquals(PlayMode.SHUFFLE, queue.state.value.playMode)
        assertEquals(listOf("1", "2"), queue.state.value.items.map { it.id })
    }

    @Test
    fun snapshotJsonRoundTripsMusicMetadata() {
        val snapshot = PlaybackQueueSnapshot(
            items = listOf(
                song("1").copy(
                    albumName = "Album",
                    durationMs = 180_000,
                    artworkUrl = "https://example.test/cover.jpg",
                    qualities = setOf(Quality.K128, Quality.K320),
                    sourceExtra = mapOf("songmid" to "MID1", "hash" to "HASH1"),
                ),
            ),
            currentIndex = 0,
            playMode = PlayMode.REPEAT_ALL,
        )

        val restored = PlaybackQueueSnapshotJson.decode(PlaybackQueueSnapshotJson.encode(snapshot))

        assertEquals(snapshot, restored)
    }

    @Test
    fun removeItemBeforeCurrentKeepsSameCurrentMusic() {
        val queue = PlaybackQueue()
        queue.replaceAll(listOf(song("1"), song("2"), song("3")), startIndex = 2)

        val removed = queue.removeAt(0)

        assertEquals("1", removed?.id)
        assertEquals(listOf("2", "3"), queue.state.value.items.map { it.id })
        assertEquals(1, queue.state.value.currentIndex)
        assertEquals("3", queue.state.value.current?.id)
    }

    @Test
    fun removeCurrentSelectsNextAvailableMusic() {
        val queue = PlaybackQueue()
        queue.replaceAll(listOf(song("1"), song("2"), song("3")), startIndex = 1)

        val removed = queue.removeAt(1)

        assertEquals("2", removed?.id)
        assertEquals(listOf("1", "3"), queue.state.value.items.map { it.id })
        assertEquals(1, queue.state.value.currentIndex)
        assertEquals("3", queue.state.value.current?.id)
    }

    @Test
    fun removeCurrentLastItemSelectsPreviousMusic() {
        val queue = PlaybackQueue()
        queue.replaceAll(listOf(song("1"), song("2")), startIndex = 1)

        val removed = queue.removeAt(1)

        assertEquals("2", removed?.id)
        assertEquals(listOf("1"), queue.state.value.items.map { it.id })
        assertEquals(0, queue.state.value.currentIndex)
        assertEquals("1", queue.state.value.current?.id)
    }

    @Test
    fun removeOnlyItemClearsCurrentIndex() {
        val queue = PlaybackQueue()
        queue.replaceAll(listOf(song("1")), startIndex = 0)

        val removed = queue.removeAt(0)

        assertEquals("1", removed?.id)
        assertEquals(emptyList<String>(), queue.state.value.items.map { it.id })
        assertEquals(-1, queue.state.value.currentIndex)
        assertNull(queue.state.value.current)
    }

    private fun song(id: String) = MusicItem(
        id = id,
        source = SourceId("kw"),
        name = "Song $id",
        singers = listOf("Singer"),
    )
}
