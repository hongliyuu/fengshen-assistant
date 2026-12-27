package com.fengshen.assistant.feature.home

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fengshen.assistant.R
import com.fengshen.assistant.app.AssistantApp
import com.fengshen.assistant.app.AssistantService
import com.fengshen.assistant.core.PermissionFlow
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.databinding.ActivityHomeBinding
import com.fengshen.assistant.databinding.ItemHomeTileBinding
import com.fengshen.assistant.feature.adb.AdbManagerActivity
import com.fengshen.assistant.feature.floatball.FloatBallSettingsActivity
import com.fengshen.assistant.feature.settings.SettingsActivity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 首页功能宫格：每个格子是一个独立功能模块，点击进入对应内容页。
 * 后续新增模块只需要在 tiles 里追加一项，不改动已有功能页面。
 */
class HomeActivity : AppCompatActivity() {
    private lateinit var binding: ActivityHomeBinding
    private var needsRebindOnStart = false
    private var overlaySettingsRequested = false
    private var accessibilitySettingsRequested = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bindContent()
        handleOpenRequest(intent)
    }

    /** 主题切换时首页通常位于设置页下方，只标记待刷新，回到首页前再重建宫格，避免切换瞬间做后台布局 */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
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
        ensureFloatBallOnLaunch()
    }

    /** 首次安装默认开启悬浮球：有系统设置页先引导授权，25107 无系统页时走本机 ADB 自动授予 */
    private fun ensureFloatBallOnLaunch() {
        val app = application as AssistantApp
        lifecycleScope.launch {
            if (!app.graph.settingsStore.floatBallEnabled.first()) return@launch
            val result = PermissionFlow.ensureFloatBallPermissions(this@HomeActivity)
            if (!result.overlayGranted) {
                val settingsIntent = result.overlaySettingsIntent
                if (settingsIntent != null && !overlaySettingsRequested) {
                    overlaySettingsRequested = true
                    startActivity(settingsIntent)
                    return@launch
                }
                app.graph.settingsStore.setFloatBallEnabled(false)
                Toast.makeText(
                    this@HomeActivity,
                    if (settingsIntent != null) R.string.overlay_permission_denied else R.string.overlay_permission_grant_failed,
                    Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            if (!result.accessibilityGranted) {
                val settingsIntent = result.accessibilitySettingsIntent
                if (settingsIntent != null && !accessibilitySettingsRequested) {
                    accessibilitySettingsRequested = true
                    startActivity(settingsIntent)
                    return@launch
                }
                Toast.makeText(
                    this@HomeActivity,
                    if (settingsIntent != null) R.string.accessibility_required else R.string.accessibility_permission_grant_failed,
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
