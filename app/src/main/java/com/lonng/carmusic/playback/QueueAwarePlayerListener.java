package com.lonng.carmusic.playback;

import androidx.media3.common.*;
import androidx.media3.common.text.Cue;
import androidx.media3.common.text.CueGroup;
import java.util.List;

/** long: Java 默认监听方法必须逐项转发，才能在修正队列能力时保留状态、错误和元数据事件。 */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class QueueAwarePlayerListener implements Player.Listener {
    private final Player.Listener delegate;
    private final Player owner;

    QueueAwarePlayerListener(Player.Listener delegate, Player owner) {
        this.delegate = delegate;
        this.owner = owner;
    }

    @Override public void onEvents(Player value0, Player.Events value1) { delegate.onEvents(value0, value1); }
    @Override public void onTimelineChanged(Timeline value0, int value1) { delegate.onTimelineChanged(value0, value1); }
    @Override public void onMediaItemTransition(MediaItem value0, int value1) { delegate.onMediaItemTransition(value0, value1); }
    @Override public void onTracksChanged(Tracks value0) { delegate.onTracksChanged(value0); }
    @Override public void onMediaMetadataChanged(MediaMetadata value0) { delegate.onMediaMetadataChanged(value0); }
    @Override public void onPlaylistMetadataChanged(MediaMetadata value0) { delegate.onPlaylistMetadataChanged(value0); }
    @Override public void onIsLoadingChanged(boolean value0) { delegate.onIsLoadingChanged(value0); }
    @Override public void onLoadingChanged(boolean value0) { delegate.onLoadingChanged(value0); }
    @Override public void onAvailableCommandsChanged(Player.Commands value0) { delegate.onAvailableCommandsChanged(owner.getAvailableCommands()); }
    @Override public void onTrackSelectionParametersChanged(TrackSelectionParameters value0) { delegate.onTrackSelectionParametersChanged(value0); }
    @Override public void onPlayerStateChanged(boolean value0, int value1) { delegate.onPlayerStateChanged(value0, value1); }
    @Override public void onPlaybackStateChanged(int value0) { delegate.onPlaybackStateChanged(value0); }
    @Override public void onPlayWhenReadyChanged(boolean value0, int value1) { delegate.onPlayWhenReadyChanged(value0, value1); }
    @Override public void onPlaybackSuppressionReasonChanged(int value0) { delegate.onPlaybackSuppressionReasonChanged(value0); }
    @Override public void onIsPlayingChanged(boolean value0) { delegate.onIsPlayingChanged(value0); }
    @Override public void onRepeatModeChanged(int value0) { delegate.onRepeatModeChanged(value0); }
    @Override public void onShuffleModeEnabledChanged(boolean value0) { delegate.onShuffleModeEnabledChanged(value0); }
    @Override public void onPlayerError(PlaybackException value0) { delegate.onPlayerError(value0); }
    @Override public void onPlayerErrorChanged(PlaybackException value0) { delegate.onPlayerErrorChanged(value0); }
    @Override public void onPositionDiscontinuity(int value0) { delegate.onPositionDiscontinuity(value0); }
    @Override public void onPositionDiscontinuity(Player.PositionInfo value0, Player.PositionInfo value1, int value2) { delegate.onPositionDiscontinuity(value0, value1, value2); }
    @Override public void onPlaybackParametersChanged(PlaybackParameters value0) { delegate.onPlaybackParametersChanged(value0); }
    @Override public void onSeekBackIncrementChanged(long value0) { delegate.onSeekBackIncrementChanged(value0); }
    @Override public void onSeekForwardIncrementChanged(long value0) { delegate.onSeekForwardIncrementChanged(value0); }
    @Override public void onMaxSeekToPreviousPositionChanged(long value0) { delegate.onMaxSeekToPreviousPositionChanged(value0); }
    @Override public void onAudioSessionIdChanged(int value0) { delegate.onAudioSessionIdChanged(value0); }
    @Override public void onAudioAttributesChanged(AudioAttributes value0) { delegate.onAudioAttributesChanged(value0); }
    @Override public void onVolumeChanged(float value0) { delegate.onVolumeChanged(value0); }
    @Override public void onSkipSilenceEnabledChanged(boolean value0) { delegate.onSkipSilenceEnabledChanged(value0); }
    @Override public void onDeviceInfoChanged(DeviceInfo value0) { delegate.onDeviceInfoChanged(value0); }
    @Override public void onDeviceVolumeChanged(int value0, boolean value1) { delegate.onDeviceVolumeChanged(value0, value1); }
    @Override public void onVideoSizeChanged(VideoSize value0) { delegate.onVideoSizeChanged(value0); }
    @Override public void onSurfaceSizeChanged(int value0, int value1) { delegate.onSurfaceSizeChanged(value0, value1); }
    @Override public void onRenderedFirstFrame() { delegate.onRenderedFirstFrame(); }
    @Override public void onCues(List<Cue> value0) { delegate.onCues(value0); }
    @Override public void onCues(CueGroup value0) { delegate.onCues(value0); }
    @Override public void onMetadata(Metadata value0) { delegate.onMetadata(value0); }
}
