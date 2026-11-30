package com.lonng.carmusic.playback

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import java.util.concurrent.CopyOnWriteArraySet

enum class MediaSessionQueueCommand {
    PREVIOUS,
    NEXT,
    AUTO_NEXT,
}

data class MediaSessionQueueAvailability(
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
)

interface MediaSessionQueueCommandSink {
    val availability: StateFlow<MediaSessionQueueAvailability>

    fun dispatch(command: MediaSessionQueueCommand): Boolean

    fun addAvailabilityListener(listener: (MediaSessionQueueAvailability) -> Unit)

    fun removeAvailabilityListener(listener: (MediaSessionQueueAvailability) -> Unit)
}

object MediaSessionQueueCommandBus : MediaSessionQueueCommandSink {
    private val commandChannel = Channel<MediaSessionQueueCommand>(
        capacity = 8,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val mutableAvailability = MutableStateFlow(MediaSessionQueueAvailability())
    private val availabilityListeners = CopyOnWriteArraySet<(MediaSessionQueueAvailability) -> Unit>()

    val commands: Flow<MediaSessionQueueCommand> = commandChannel.receiveAsFlow()

    override val availability: StateFlow<MediaSessionQueueAvailability> =
        mutableAvailability.asStateFlow()

    fun updateAvailability(hasPrevious: Boolean, hasNext: Boolean) {
        val nextAvailability = MediaSessionQueueAvailability(
            hasPrevious = hasPrevious,
            hasNext = hasNext,
        )
        prunePendingCommands(nextAvailability)
        if (mutableAvailability.value == nextAvailability) return
        mutableAvailability.value = nextAvailability
        availabilityListeners.forEach { listener ->
            listener(nextAvailability)
        }
    }

    override fun dispatch(command: MediaSessionQueueCommand): Boolean {
        // long 2026-07-25 01:46:00: 自动下一曲由播放器结束事件驱动，结束瞬间 UI 可能还没把队列索引同步到服务进程；不能用瞬时可用性把这条信号丢掉，否则锁屏连续播放会在某一首后停住。
        val shouldDispatch = command == MediaSessionQueueCommand.AUTO_NEXT ||
            command.isAvailable(mutableAvailability.value)
        return shouldDispatch && commandChannel.trySend(command).isSuccess
    }

    override fun addAvailabilityListener(listener: (MediaSessionQueueAvailability) -> Unit) {
        availabilityListeners += listener
    }

    override fun removeAvailabilityListener(listener: (MediaSessionQueueAvailability) -> Unit) {
        availabilityListeners -= listener
    }

    private fun prunePendingCommands(availability: MediaSessionQueueAvailability) {
        val keptCommands = mutableListOf<MediaSessionQueueCommand>()
        while (true) {
            val command = commandChannel.tryReceive().getOrNull() ?: break
            // long 2026-07-25 01:46:00: 手动上一首/下一首需要随队列状态裁剪，自动下一曲必须保留到 UI 消费后再判断是否真的还有歌曲。
            if (command == MediaSessionQueueCommand.AUTO_NEXT || command.isAvailable(availability)) {
                keptCommands += command
            }
        }
        keptCommands.forEach(commandChannel::trySend)
    }

    private fun MediaSessionQueueCommand.isAvailable(availability: MediaSessionQueueAvailability): Boolean {
        return when (this) {
            MediaSessionQueueCommand.PREVIOUS -> availability.hasPrevious
            MediaSessionQueueCommand.NEXT,
            MediaSessionQueueCommand.AUTO_NEXT,
            -> availability.hasNext
        }
    }
}
