package com.lonng.carmusic.playback

import com.lonng.carmusic.model.MusicItem
import com.lonng.carmusic.model.playbackIdentityKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlin.random.Random

@Serializable
enum class PlayMode(val label: String) {
    SEQUENCE("顺序播放"),
    REPEAT_ALL("列表循环"),
    REPEAT_ONE("单曲循环"),
    SHUFFLE("随机播放"),
}

@Serializable
data class PlaybackQueueSnapshot(
    val items: List<MusicItem> = emptyList(),
    val currentIndex: Int = -1,
    val playMode: PlayMode = PlayMode.SEQUENCE,
)

data class PlaybackQueueState(
    val items: List<MusicItem> = emptyList(),
    val currentIndex: Int = -1,
    val playMode: PlayMode = PlayMode.SEQUENCE,
) {
    val current: MusicItem?
        get() = items.getOrNull(currentIndex)

    val hasPrevious: Boolean
        get() = currentIndex > 0 || (items.isNotEmpty() && playMode == PlayMode.REPEAT_ALL)

    val hasNext: Boolean
        get() = when {
            items.isEmpty() -> false
            playMode == PlayMode.REPEAT_ONE -> true
            playMode == PlayMode.REPEAT_ALL || playMode == PlayMode.SHUFFLE -> items.size > 1
            else -> currentIndex in 0 until items.lastIndex
        }
}

class PlaybackQueue(
    private val randomIndex: (Int) -> Int = { Random.nextInt(it) },
) {
    private val mutableState = MutableStateFlow(PlaybackQueueState())
    val state: StateFlow<PlaybackQueueState> = mutableState

    fun restore(snapshot: PlaybackQueueSnapshot): MusicItem? {
        val sanitizedItems = snapshot.items.distinctBy { it.playbackIdentityKey() }
        val safeIndex = when {
            sanitizedItems.isEmpty() -> -1
            snapshot.currentIndex < 0 -> 0
            snapshot.currentIndex > sanitizedItems.lastIndex -> sanitizedItems.lastIndex
            else -> snapshot.currentIndex
        }
        mutableState.value = PlaybackQueueState(
            items = sanitizedItems,
            currentIndex = safeIndex,
            playMode = snapshot.playMode,
        )
        return mutableState.value.current
    }

    fun snapshot(): PlaybackQueueSnapshot {
        val currentState = mutableState.value
        return PlaybackQueueSnapshot(
            items = currentState.items,
            currentIndex = currentState.currentIndex,
            playMode = currentState.playMode,
        )
    }

    fun replaceAll(items: List<MusicItem>, startIndex: Int = 0): MusicItem? {
        val sanitizedItems = items.distinctBy { it.playbackIdentityKey() }
        val safeIndex = when {
            sanitizedItems.isEmpty() -> -1
            startIndex < 0 -> 0
            startIndex > sanitizedItems.lastIndex -> sanitizedItems.lastIndex
            else -> startIndex
        }
        mutableState.value = mutableState.value.copy(
            items = sanitizedItems,
            currentIndex = safeIndex,
        )
        return mutableState.value.current
    }

    fun add(item: MusicItem) {
        if (mutableState.value.items.any { it.playbackIdentityKey() == item.playbackIdentityKey() }) return
        val nextItems = mutableState.value.items + item
        val nextIndex = if (mutableState.value.currentIndex == -1) 0 else mutableState.value.currentIndex
        mutableState.value = mutableState.value.copy(items = nextItems, currentIndex = nextIndex)
    }

    fun removeAt(index: Int): MusicItem? {
        val currentState = mutableState.value
        val removed = currentState.items.getOrNull(index) ?: return null
        val nextItems = currentState.items.toMutableList().also { it.removeAt(index) }
        val nextIndex = when {
            nextItems.isEmpty() -> -1
            currentState.currentIndex == -1 -> 0
            index < currentState.currentIndex -> currentState.currentIndex - 1
            index == currentState.currentIndex -> index.coerceAtMost(nextItems.lastIndex)
            else -> currentState.currentIndex.coerceAtMost(nextItems.lastIndex)
        }
        mutableState.value = currentState.copy(
            items = nextItems,
            currentIndex = nextIndex,
        )
        return removed
    }

    fun select(index: Int): MusicItem? {
        val currentState = mutableState.value
        val item = currentState.items.getOrNull(index) ?: return null
        mutableState.value = currentState.copy(currentIndex = index)
        return item
    }

    fun next(userInitiated: Boolean = true): MusicItem? {
        val currentState = mutableState.value
        if (currentState.items.isEmpty() || currentState.currentIndex == -1) return null

        val nextIndex = when (currentState.playMode) {
            PlayMode.REPEAT_ONE -> if (userInitiated) {
                currentState.linearNextIndex(wrap = false)
            } else {
                currentState.currentIndex
            }
            PlayMode.REPEAT_ALL -> currentState.linearNextIndex(wrap = true)
            PlayMode.SHUFFLE -> currentState.randomNextIndex()
            PlayMode.SEQUENCE -> currentState.linearNextIndex(wrap = false)
        } ?: return null

        mutableState.value = currentState.copy(currentIndex = nextIndex)
        return mutableState.value.current
    }

    fun nextAfterFailure(visitedMusicKeys: Set<String>): MusicItem? {
        val currentState = mutableState.value
        if (currentState.items.isEmpty() || currentState.currentIndex == -1) return null

        val remainingIndices = when (currentState.playMode) {
            PlayMode.SHUFFLE -> currentState.items.indices.filter { index ->
                currentState.items[index].playbackIdentityKey() !in visitedMusicKeys
            }
            PlayMode.REPEAT_ALL -> (currentState.currentIndex + 1..currentState.items.lastIndex)
                .toList() + (0..currentState.currentIndex).toList()
            // long: 单曲循环只在歌曲成功播放后重播；解析失败时应跳到队列后续歌曲避免卡死。
            PlayMode.SEQUENCE, PlayMode.REPEAT_ONE -> (currentState.currentIndex + 1..currentState.items.lastIndex).toList()
        }.filter { index -> currentState.items[index].playbackIdentityKey() !in visitedMusicKeys }
        if (remainingIndices.isEmpty()) return null

        val index = if (currentState.playMode == PlayMode.SHUFFLE) {
            remainingIndices[randomIndex(remainingIndices.size).coerceIn(0, remainingIndices.lastIndex)]
        } else {
            remainingIndices.first()
        }
        mutableState.value = currentState.copy(currentIndex = index)
        return mutableState.value.current
    }

    fun previous(): MusicItem? {
        val currentState = mutableState.value
        if (currentState.items.isEmpty() || currentState.currentIndex == -1) return null

        val previousIndex = when {
            currentState.currentIndex > 0 -> currentState.currentIndex - 1
            currentState.playMode == PlayMode.REPEAT_ALL -> currentState.items.lastIndex
            else -> return null
        }
        mutableState.value = currentState.copy(currentIndex = previousIndex)
        return mutableState.value.current
    }

    fun cyclePlayMode(): PlayMode {
        val modes = userSelectablePlayModes
        val currentIndex = modes.indexOf(mutableState.value.playMode)
        val nextMode = modes[(currentIndex + 1).coerceAtLeast(0) % modes.size]
        setPlayMode(nextMode)
        return nextMode
    }

    fun setPlayMode(playMode: PlayMode): PlayMode {
        mutableState.value = mutableState.value.copy(playMode = playMode)
        return playMode
    }

    fun clear() {
        mutableState.value = PlaybackQueueState(playMode = mutableState.value.playMode)
    }

    private fun PlaybackQueueState.linearNextIndex(wrap: Boolean): Int? {
        if (currentIndex < items.lastIndex) return currentIndex + 1
        return if (wrap) 0 else null
    }

    private fun PlaybackQueueState.randomNextIndex(): Int? {
        if (items.size == 1) return currentIndex
        var nextIndex = randomIndex(items.size).coerceIn(0, items.lastIndex)
        if (nextIndex == currentIndex) {
            nextIndex = (nextIndex + 1) % items.size
        }
        return nextIndex
    }

    private companion object {
        val userSelectablePlayModes = listOf(
            PlayMode.SEQUENCE,
            PlayMode.SHUFFLE,
            PlayMode.REPEAT_ONE,
        )
    }
}
