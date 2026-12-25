package com.fengshen.assistant.feature.home

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.fengshen.assistant.R
import com.fengshen.assistant.app.AssistantApp
import com.fengshen.assistant.core.applyAppThemeSystemBars
import com.fengshen.assistant.databinding.ActivityHomeBinding
import com.fengshen.assistant.databinding.ItemHomeTileBinding
import com.fengshen.assistant.feature.floatball.FloatBallSettingsActivity
import com.fengshen.assistant.feature.settings.SettingsActivity

/**
 * 首页功能宫格：每个格子是一个独立功能模块，点击进入对应内容页。
 * 后续新增模块只需要在 tiles 里追加一项，不改动已有功能页面。
 */
class HomeActivity : AppCompatActivity() {
    private lateinit var binding: ActivityHomeBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHomeBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyAppThemeSystemBars()

        val tiles = listOf(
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

    override fun onStart() {
        super.onStart()
        // 首页也属于应用自身页面，前台期间隐藏悬浮球
        (application as AssistantApp).graph.onAppPageStarted()
    }

    override fun onStop() {
        (application as AssistantApp).graph.onAppPageStopped()
        super.onStop()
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

    private companion object {
        const val COLUMN_COUNT = 2
    }
}
