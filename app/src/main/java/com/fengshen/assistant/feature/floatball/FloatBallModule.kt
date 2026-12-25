package com.fengshen.assistant.feature.floatball

import android.content.Context
import com.fengshen.assistant.core.Module
import com.fengshen.assistant.core.PermissionFlow
import com.fengshen.assistant.core.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 悬浮球功能模块，负责管理悬浮球窗口的生命周期和样式同步。
 * 位置读写走 DataStore；显示前再次校验悬浮窗权限，避免权限被回收后创建窗口崩溃。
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

    // 位置变化回写设置；模块不直接控制服务，由服务观察 enabled 后统一启停
    private val window = FloatBallWindow(
        context = context,
        onPositionChanged = { position ->
            scope.launch { settingsStore.saveFloatBallPosition(position) }
        },
    )

    /** 先读取保存位置再显示；同时监听样式流，切换样式时实时刷新悬浮球 */
    override fun onStart() {
        startJob?.cancel()
        styleJob?.cancel()
        styleJob = scope.launch {
            settingsStore.floatBallStyle.collect { style -> window.setStyle(style) }
        }
        startJob = scope.launch {
            // 位置按屏幕像素保存；换分辨率后由窗口按当前屏幕重新裁剪
            val position = settingsStore.floatBallPosition.first()
            if (PermissionFlow.canDrawOverlays(context)) {
                window.show(position)
            }
        }
    }

    /** 取消启动协程和样式监听并移除悬浮球和菜单，保证重复调用安全 */
    override fun onStop() {
        startJob?.cancel()
        styleJob?.cancel()
        startJob = null
        styleJob = null
        window.hide()
    }
}
