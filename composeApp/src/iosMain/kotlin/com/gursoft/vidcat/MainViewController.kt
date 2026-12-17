package com.gursoft.vidcat

import androidx.compose.ui.window.ComposeUIViewController
import platform.UIKit.UIViewController

/** Called from Swift with the AVFoundation bridge (iosApp/iosApp/PlatformBridge.swift). */
fun MainViewController(bridge: IosBridge): UIViewController {
    val platform = IosPlatform(bridge)
    return ComposeUIViewController { App(platform) }
}
