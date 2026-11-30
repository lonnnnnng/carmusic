package com.lonng.carmusic.playback

import androidx.media3.common.FlagSet
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import java.util.concurrent.CopyOnWriteArraySet
import java.util.IdentityHashMap

@UnstableApi
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class QueueAwareMediaSessionPlayer(
    player: Player,
    private val commandSink: MediaSessionQueueCommandSink,
    private val onCancelPending: () -> Unit = {},
) : ForwardingPlayer(player) {
    private val listeners = CopyOnWriteArraySet<Player.Listener>()
    private val forwardingListeners = IdentityHashMap<Player.Listener, QueueAwarePlayerListener>()
    private val availabilityListener: (MediaSessionQueueAvailability) -> Unit = {
        notifyAvailableCommandsChanged()
    }

    init {
        commandSink.addAvailabilityListener(availabilityListener)
    }

    override fun addListener(listener: Player.Listener) {
        if (forwardingListeners.containsKey(listener)) return
        listeners += listener
        val forwarding = QueueAwarePlayerListener(listener, this)
        forwardingListeners[listener] = forwarding
        super.addListener(forwarding)
    }

    override fun removeListener(listener: Player.Listener) {
        listeners -= listener
        forwardingListeners.remove(listener)?.let { super.removeListener(it) }
    }

    override fun getAvailableCommands(): Player.Commands {
        return super.getAvailableCommands()
            .withExternalMediaControlCommands()
    }

    // long: MediaSession 执行命令还会单独查询此方法，不能继续委托单曲 ExoPlayer 判断应用队列能力。
    override fun isCommandAvailable(command: Int): Boolean = availableCommands.contains(command)

    // long: 即使已经是暂停状态，也要撤销待解析歌曲，不能只依赖 playWhenReady 状态变化。
    override fun pause() { onCancelPending(); super.pause() }
    override fun stop() { onCancelPending(); super.stop() }
    override fun setPlayWhenReady(playWhenReady: Boolean) {
        if (!playWhenReady) onCancelPending()
        super.setPlayWhenReady(playWhenReady)
    }

    override fun hasPreviousMediaItem(): Boolean {
        return commandSink.availability.value.hasPrevious
    }

    override fun hasNextMediaItem(): Boolean {
        return commandSink.availability.value.hasNext
    }

    override fun seekToPrevious() {
        commandSink.dispatch(MediaSessionQueueCommand.PREVIOUS)
    }

    override fun seekToPreviousMediaItem() {
        commandSink.dispatch(MediaSessionQueueCommand.PREVIOUS)
    }

    override fun seekToDefaultPosition(mediaItemIndex: Int) {
        dispatchMediaItemSeek(mediaItemIndex) {
            super.seekToDefaultPosition(mediaItemIndex)
        }
    }

    override fun seekTo(mediaItemIndex: Int, positionMs: Long) {
        dispatchMediaItemSeek(mediaItemIndex) {
            super.seekTo(mediaItemIndex, positionMs)
        }
    }

    override fun seekToNext() {
        commandSink.dispatch(MediaSessionQueueCommand.NEXT)
    }

    override fun seekToNextMediaItem() {
        commandSink.dispatch(MediaSessionQueueCommand.NEXT)
    }

    override fun release() {
        commandSink.removeAvailabilityListener(availabilityListener)
        listeners.clear()
        forwardingListeners.values.forEach { super.removeListener(it) }
        forwardingListeners.clear()
        super.release()
    }

    private fun notifyAvailableCommandsChanged() {
        val commands = availableCommands
        val events = Player.Events(
            FlagSet.Builder()
                .add(Player.EVENT_AVAILABLE_COMMANDS_CHANGED)
                .build(),
        )
        listeners.forEach { listener ->
            listener.onAvailableCommandsChanged(commands)
            listener.onEvents(this, events)
        }
    }

    private fun dispatchMediaItemSeek(
        mediaItemIndex: Int,
        fallback: () -> Unit,
    ) {
        val command = mediaItemSeekCommand(
            currentIndex = currentMediaItemIndex,
            targetIndex = mediaItemIndex,
        )
        if (command == null || !commandSink.dispatch(command)) {
            fallback()
        }
    }
}

internal fun mediaItemSeekCommand(
    currentIndex: Int,
    targetIndex: Int,
): MediaSessionQueueCommand? {
    return when (targetIndex) {
        currentIndex - 1 -> MediaSessionQueueCommand.PREVIOUS
        currentIndex + 1 -> MediaSessionQueueCommand.NEXT
        else -> null
    }
}

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal fun Player.Commands.withExternalMediaControlCommands(): Player.Commands {
    return buildUpon()
        .addAll(*EXTERNAL_MEDIA_CONTROL_COMMANDS)
        .build()
}

internal val EXTERNAL_MEDIA_CONTROL_COMMANDS = intArrayOf(
    Player.COMMAND_PLAY_PAUSE,
    Player.COMMAND_STOP,
    Player.COMMAND_SEEK_TO_DEFAULT_POSITION,
    Player.COMMAND_SEEK_TO_MEDIA_ITEM,
    Player.COMMAND_SEEK_BACK,
    Player.COMMAND_SEEK_FORWARD,
    Player.COMMAND_SEEK_TO_PREVIOUS,
    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
    Player.COMMAND_SEEK_TO_NEXT,
    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
)
