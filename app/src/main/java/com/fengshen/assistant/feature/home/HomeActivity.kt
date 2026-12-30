package com.fengshen.assistant.feature.home

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.fengshen.assistant.core.BaseActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fengshen.assistant.R
import com.fengshen.assistant.app.AssistantApp
import com.fengshen.assistant.app.AssistantService
import com.fengshen.assistant.core.PermissionFlow
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.core.update.UpdateConfig
import com.fengshen.assistant.core.update.UpdateInfo
import com.fengshen.assistant.core.update.UpdateRepository
import com.fengshen.assistant.core.update.UpdateService
import com.fengshen.assistant.databinding.ActivityHomeBinding
import com.fengshen.assistant.databinding.ItemHomeTileBinding
import com.fengshen.assistant.feature.adb.AdbManagerActivity
import com.fengshen.assistant.feature.apps.AppManagerActivity
import com.fengshen.assistant.feature.files.FileManagerActivity
import com.fengshen.assistant.feature.floatball.FloatBallSettingsActivity
import com.fengshen.assistant.feature.settings.SettingsActivity
import com.fengshen.assistant.feature.update.UpdateDialogController
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 首页功能宫格：每个格子是一个独立功能模块，点击进入对应内容页。
 * 后续新增模块只需要在 tiles 里追加一项，不改动已有功能页面。
 */
class HomeActivity : BaseActivity() {
    private lateinit var binding: ActivityHomeBinding
    private var needsRebindOnStart = false
    private var launchPermissionHandled = false
    private var autoUpdateCheckRunning = false
    private var updateDialog: UpdateDialogController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bindContent()
        handleOpenRequest(intent)
    }

    /** 主题切换时首页通常位于设置页下方，只标记待刷新，回到首页前再重建宫格，避免切换瞬间做后台布局 */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        requestContentRefresh()
    }

    /** 字体档位切换时同样不重建 Activity，首页在后台时延后到 onStart 再刷新宫格 */
    override fun onAppFontScaleChanged() {
        requestContentRefresh()
    }

    private fun requestContentRefresh() {
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            bindContent()
        } else {
            needsRebindOnStart = true
        }
    }

    private fun bindContent() {
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyAppThemeSystemBars()

        val tiles = listOf(
            HomeTile(
                iconRes = R.drawable.ic_setting_apps,
                titleRes = R.string.app_manager_title,
            ) {
                startActivity(Intent(this, AppManagerActivity::class.java))
            },
            HomeTile(
                iconRes = R.drawable.ic_file_manager,
                titleRes = R.string.file_manager_title,
            ) {
                startActivity(Intent(this, FileManagerActivity::class.java))
            },
            HomeTile(
                iconRes = R.drawable.ic_setting_adb,
                titleRes = R.string.adb_manager_title,
            ) {
                startActivity(Intent(this, AdbManagerActivity::class.java))
            },
            HomeTile(
                iconRes = R.drawable.ic_setting_float_ball,
                titleRes = R.string.float_ball_title,
            ) {
                startActivity(Intent(this, FloatBallSettingsActivity::class.java))
            },
            HomeTile(
                iconRes = R.drawable.ic_menu_settings,
                titleRes = R.string.settings_title,
            ) {
                startActivity(Intent(this, SettingsActivity::class.java))
            },
        )
        binding.homeGrid.layoutManager = GridLayoutManager(this, COLUMN_COUNT)
        binding.homeGrid.adapter = HomeAdapter(tiles)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenRequest(intent)
    }

    /** 从悬浮球菜单进入设置时先经过首页，保证返回键回到功能宫格而不是直接退出应用 */
    private fun handleOpenRequest(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_FLOAT_BALL_SETTINGS, false)) return
        intent.removeExtra(EXTRA_OPEN_FLOAT_BALL_SETTINGS)
        startActivity(Intent(this, FloatBallSettingsActivity::class.java))
    }

    override fun onStart() {
        super.onStart()
        if (needsRebindOnStart) {
            needsRebindOnStart = false
            bindContent()
        }
        if (!launchPermissionHandled) {
            launchPermissionHandled = true
            ensureFloatBallOnLaunch()
        }
        autoCheckUpdate()
    }

    /** 每次回到首页检查更新，24 小时内最多请求一次，失败不打扰，仅发现新版本时弹窗 */
    private fun autoCheckUpdate() {
        if (autoUpdateCheckRunning) return
        autoUpdateCheckRunning = true
        val app = application as AssistantApp
        lifecycleScope.launch {
            try {
                val store = app.graph.settingsStore
                val lastCheckAt = store.lastUpdateCheckAt.first()
                val now = System.currentTimeMillis()
                if (lastCheckAt > 0 && now >= lastCheckAt && now - lastCheckAt < UpdateConfig.AUTO_CHECK_INTERVAL_MS) {
                    return@launch
                }
                val info = UpdateRepository.check(this@HomeActivity).getOrNull() ?: return@launch
                store.setLastUpdateCheckAt(now)
                if (!info.available || isFinishing || isDestroyed) return@launch
                showUpdateDialog(info)
            } finally {
                autoUpdateCheckRunning = false
            }
        }
    }

    private fun showUpdateDialog(info: UpdateInfo) {
        updateDialog?.dismiss()
        UpdateService.clearFailure()
        updateDialog = UpdateDialogController(this, info.manifest, info.forceUpdate) { updateDialog = null }
            .also { it.show() }
    }

    override fun onDestroy() {
        updateDialog?.dismiss()
        updateDialog = null
        super.onDestroy()
    }

    /** 首次安装默认开启悬浮球：启动只静默补齐权限，不把用户带离首页，失败时仅提示 */
    private fun ensureFloatBallOnLaunch() {
        val app = application as AssistantApp
        lifecycleScope.launch {
            if (!app.graph.settingsStore.floatBallEnabled.first()) return@launch
            val result = PermissionFlow.grantFloatBallPermissionsSilently(this@HomeActivity)
            if (!result.overlayGranted) {
                app.graph.settingsStore.setFloatBallEnabled(false)
                Toast.makeText(
                    this@HomeActivity,
                    R.string.overlay_permission_grant_failed,
                    Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            if (!result.accessibilityGranted) {
                Toast.makeText(
                    this@HomeActivity,
                    R.string.accessibility_permission_grant_failed,
                    Toast.LENGTH_SHORT,
                ).show()
            }
            AssistantService.start(applicationContext)
        }
    }

    private data class HomeTile(
        @param:DrawableRes val iconRes: Int,
        @param:StringRes val titleRes: Int,
        val onClick: () -> Unit,
    )

    private class HomeAdapter(
        private val tiles: List<HomeTile>,
    ) : RecyclerView.Adapter<HomeAdapter.Holder>() {
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val binding = ItemHomeTileBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return Holder(binding)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(tiles[position])
        }

        override fun getItemCount(): Int = tiles.size

        class Holder(
            private val binding: ItemHomeTileBinding,
        ) : RecyclerView.ViewHolder(binding.root) {
            fun bind(tile: HomeTile) {
                binding.tileIcon.setImageResource(tile.iconRes)
                binding.tileLabel.setText(tile.titleRes)
                binding.root.setOnClickListener { tile.onClick() }
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_FLOAT_BALL_SETTINGS = "open_float_ball_settings"
        private const val COLUMN_COUNT = 2
    }
}
