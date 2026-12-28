package com.fengshen.assistant.feature.adb

import android.content.Intent
import androidx.annotation.StringRes
import com.fengshen.assistant.core.LocalAdb

data class AdbManagerUiState(
    val loading: Boolean = true,
    val adbState: LocalAdb.State = LocalAdb.State.UNREACHABLE,
    val adbEnabled: Boolean = false,
    val hasRoot: Boolean = false,
    val wirelessEnabled: Boolean = false,
    val toggleInProgress: Boolean = false,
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
