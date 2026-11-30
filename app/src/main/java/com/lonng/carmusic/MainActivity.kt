package com.lonng.carmusic

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import com.lonng.carmusic.ui.CarMusicApp

class MainActivity:ComponentActivity() {
    private val session get()=(application as MusicApplication).playbackSession
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window,true)
        setContent { CarMusicApp(application as MusicApplication) }
    }
    override fun onStart(){super.onStart();session.attach()}
    override fun onStop(){session.detach();super.onStop()}
}
