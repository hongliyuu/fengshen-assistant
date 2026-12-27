package com.fengshen.assistant.feature.adb

import android.content.Intent
import androidx.annotation.StringRes
import com.fengshen.assistant.core.LocalAdb

object AdbManager {
    const val SELF_PACKAGE = "com.fengshen.assistant"
    const val EASY_TOUCH_PACKAGE = "com.shere.assistivetouch"
    const val IPO_WHITELIST_PROP = "persist.ipo.shutdown.process.wl"
}

data class AdbManagerUiState(
    val loading: Boolean = true,
    val adbState: LocalAdb.State = LocalAdb.State.UNREACHABLE,
    val wirelessEnabled: Boolean = false,
    val lanEndpoint: String = "",
    val overlayGranted: Boolean = false,
    val accessibilityGranted: Boolean = false,
    val commandOutput: String = "",
    val commandRunning: Boolean = false,
)

sealed interface AdbManagerEvent {
    data class OpenSystemSettings(val intent: Intent) : AdbManagerEvent
    data class ShowMessage(@param:StringRes val messageRes: Int) : AdbManagerEvent
}
