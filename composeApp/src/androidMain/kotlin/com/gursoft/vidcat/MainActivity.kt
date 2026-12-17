package com.gursoft.vidcat

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

class MainActivity : ComponentActivity() {
    private lateinit var platform: AndroidPlatform

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // Registers the photo picker launchers, so it must exist before the activity starts.
        platform = AndroidPlatform(this)
        setContent {
            App(platform, backHandler = { enabled, onBack -> BackHandler(enabled, onBack) })
        }
    }

    override fun onDestroy() {
        platform.audioPlayer.release()
        super.onDestroy()
    }
}
