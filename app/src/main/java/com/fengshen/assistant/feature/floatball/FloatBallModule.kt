package com.fengshen.assistant.feature.floatball

import android.content.Context
import com.fengshen.assistant.core.AppTheme
import com.fengshen.assistant.core.FloatBallAlphaPreview
import com.fengshen.assistant.core.FloatBallPosition
import com.fengshen.assistant.core.FloatBallSizePreview
import com.fengshen.assistant.core.Module
import com.fengshen.assistant.core.PermissionFlow
import com.fengshen.assistant.core.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 悬浮球功能模块，负责悬浮球窗口的生命周期、样式、位置和菜单快捷项同步。
 * 自身页面在前台也保持显示；只有模块关闭、服务停止或缺少悬浮窗权限时才隐藏。
 */
class FloatBallModule(
    private val context: Context,
    private val settingsStore: SettingsStore,
) : Module {
    override val id: String = "floatball"
    override val enabled: Flow<Boolean> = settingsStore.floatBallEnabled

    // 模块自有协程：onStart 不能阻塞服务主线程，读取位置和监听样式都是挂起操作
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var startJob: Job? = null
    private var styleJob: Job? = null
    private var sizeJob: Job? = null
    private var previewJob: Job? = null
    private var alphaJob: Job? = null
    private var alphaPreviewJob: Job? = null
    private var themeJob: Job? = null
    private var fontScaleJob: Job? = null
    private var shortcutsJob: Job? = null
    private var savedPosition: FloatBallPosition? = null
    private var persistedSizeDp: Int? = null
    private var persistedAlphaPercent: Int? = null

    private val window = FloatBallWindow(
        context = context,
        onPositionChanged = { position ->
            savedPosition = position
            scope.launch { settingsStore.saveFloatBallPosition(position) }
        },
        onInvalidShortcuts = { items ->
            scope.launch { settingsStore.removeShortcuts(items) }
        },
    )

    override fun onStart() {
        cancelJobs()
        styleJob = scope.launch {
            settingsStore.floatBallStyle.collect { style -> window.setStyle(style) }
        }
        sizeJob = scope.launch {
            settingsStore.floatBallSize.collect { sizeDp ->
                persistedSizeDp = sizeDp
                if (FloatBallSizePreview.sizeDp.value == null) {
                    window.setBallSizeDp(sizeDp)
                }
            }
        }
        previewJob = scope.launch {
            FloatBallSizePreview.sizeDp.collect { previewDp ->
                if (previewDp != null) {
                    window.setBallSizeDp(previewDp)
                } else {
                    persistedSizeDp?.let { window.setBallSizeDp(it) }
                }
            }
        }
        alphaJob = scope.launch {
            settingsStore.floatBallAlpha.collect { percent ->
                persistedAlphaPercent = percent
                if (FloatBallAlphaPreview.alphaPercent.value == null) {
                    window.setBallAlphaPercent(percent)
                }
            }
        }
        alphaPreviewJob = scope.launch {
            FloatBallAlphaPreview.alphaPercent.collect { previewPercent ->
                if (previewPercent != null) {
                    window.setBallAlphaPercent(previewPercent)
                } else {
                    persistedAlphaPercent?.let { window.setBallAlphaPercent(it) }
                }
            }
        }
        themeJob = scope.launch {
            settingsStore.appTheme.collect { theme -> window.setDarkTheme(theme == AppTheme.DARK) }
        }
        fontScaleJob = scope.launch {
            settingsStore.appFontScale.collect { fontScale -> window.setFontScale(fontScale) }
        }
        shortcutsJob = scope.launch {
            settingsStore.shortcutItems.collect { items -> window.setShortcuts(items) }
        }
        startJob = scope.launch {
            // 位置按屏幕像素保存；换分辨率后由窗口按当前屏幕重新裁剪
            savedPosition = settingsStore.floatBallPosition.first()
            // 首次显示前先取一次主题、字体和大小，避免菜单以默认样式闪一下
            window.setDarkTheme(settingsStore.appTheme.first() == AppTheme.DARK)
            window.setFontScale(settingsStore.appFontScale.first())
            val savedSizeDp = settingsStore.floatBallSize.first()
            persistedSizeDp = savedSizeDp
            window.setBallSizeDp(FloatBallSizePreview.sizeDp.value ?: savedSizeDp)
            val savedAlphaPercent = settingsStore.floatBallAlpha.first()
            persistedAlphaPercent = savedAlphaPercent
            window.setBallAlphaPercent(FloatBallAlphaPreview.alphaPercent.value ?: savedAlphaPercent)
            if (PermissionFlow.canDrawOverlays(context)) {
                window.show(savedPosition)
            } else {
                window.hide()
            }
        }
    }

    /** 取消协程并移除悬浮球和菜单，保证重复调用安全 */
    override fun onStop() {
        cancelJobs()
        window.hide()
    }

    private fun cancelJobs() {
        startJob?.cancel()
        styleJob?.cancel()
        sizeJob?.cancel()
        previewJob?.cancel()
        alphaJob?.cancel()
        alphaPreviewJob?.cancel()
        themeJob?.cancel()
        fontScaleJob?.cancel()
        shortcutsJob?.cancel()
        startJob = null
        styleJob = null
        sizeJob = null
        previewJob = null
        alphaJob = null
        alphaPreviewJob = null
        themeJob = null
        fontScaleJob = null
        shortcutsJob = null
    }
}
