package com.lonng.carmusic

import android.app.Application
import com.lonng.carmusic.account.AccountStore
import com.lonng.carmusic.platform.MusicPlatforms
import com.lonng.carmusic.playback.PlaybackSession

class MusicApplication:Application() {
    val accounts by lazy { AccountStore(this) }
    val platforms by lazy { MusicPlatforms(accounts) }
    val playbackSession by lazy { PlaybackSession(this,platforms) }
}
