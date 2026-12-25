package com.fengshen.assistant.feature.floatball

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import com.fengshen.assistant.R
import com.fengshen.assistant.core.FloatBallStyle
import kotlin.math.min

/**
 * 悬浮球自绘视图：支持小白点、风神、蓝星、墨点四种样式。
 * 不依赖主题背景，直接用语义色资源和矢量徽标绘制；设置页预览也复用这个视图。
 */
class FloatBallView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {
    // 留出阴影和选中外圈空间，避免圆被 View 边界裁剪
    private val density = resources.displayMetrics.density
    private val shadowRadius = 6f * density
    private val ringWidth = 1.5f * density
    private val selectionWidth = 3f * density

    private var style = FloatBallStyle.IOS
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ringWidth
    }
    private val accentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = selectionWidth
        color = context.getColor(R.color.accent)
    }
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.float_ball_foreground)
    }
    private val markPath = Path()
    private val fengshenLogo = context.getDrawable(R.drawable.ic_fengshen_logo)?.mutate()
    private var blueGradient: Shader? = null
    private var inkGradient: Shader? = null

    init {
        // 悬浮窗没有背景轮廓，elevation 不生效；用软件层绘制阴影
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setStyle(style: FloatBallStyle) {
        if (this.style != style) {
            this.style = style
            invalidate()
        }
    }

    /** 设置页选中态由父布局写入，绘制外圈比单独加选择器更直观 */
    override fun setSelected(selected: Boolean) {
        super.setSelected(selected)
        invalidate()
    }

    /** 尺寸确定后再生成渐变 shader，避免 onDraw 每次分配对象 */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        blueGradient = LinearGradient(
            0f,
            0f,
            w.toFloat(),
            h.toFloat(),
            context.getColor(R.color.float_ball_start),
            context.getColor(R.color.float_ball_end),
            Shader.TileMode.CLAMP,
        )
        inkGradient = LinearGradient(
            0f,
            0f,
            w.toFloat(),
            h.toFloat(),
            context.getColor(R.color.float_ball_ink_start),
            context.getColor(R.color.float_ball_ink_end),
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val centerX = width / 2f
        val centerY = height / 2f
        val outerRadius = min(width, height) / 2f - shadowRadius

        when (style) {
            FloatBallStyle.IOS -> drawIos(canvas, centerX, centerY, outerRadius)
            FloatBallStyle.FENGSHEN -> drawFengshen(canvas, centerX, centerY, outerRadius)
            FloatBallStyle.BLUE_STAR -> drawBlueStar(canvas, centerX, centerY, outerRadius)
            FloatBallStyle.INK -> drawInk(canvas, centerX, centerY, outerRadius)
        }

        if (isSelected) {
            canvas.drawCircle(centerX, centerY, outerRadius + 3f * density, accentPaint)
        }
    }

    /** 小白点：两个圆即可，半透明深灰大圆加中心柔白小圆，仅保留柔和阴影 */
    private fun drawIos(canvas: Canvas, centerX: Float, centerY: Float, outerRadius: Float) {
        fillPaint.shader = null
        fillPaint.color = context.getColor(R.color.float_ball_ios_base)
        fillPaint.setShadowLayer(shadowRadius, 0f, shadowRadius * 0.35f, 0x33000000)
        canvas.drawCircle(centerX, centerY, outerRadius, fillPaint)

        // 内层不再叠加阴影，避免中心圆被压暗，保留通透感
        fillPaint.clearShadowLayer()
        fillPaint.color = context.getColor(R.color.float_ball_ios_center)
        canvas.drawCircle(centerX, centerY, outerRadius * 0.52f, fillPaint)
    }

    /** 风神：白色圆底加品牌蓝双飞燕徽标，徽标尺寸控制在圆内安全范围 */
    private fun drawFengshen(canvas: Canvas, centerX: Float, centerY: Float, outerRadius: Float) {
        fillPaint.shader = null
        fillPaint.color = context.getColor(R.color.float_ball_white)
        fillPaint.setShadowLayer(shadowRadius, 0f, shadowRadius * 0.35f, 0x40000000)
        canvas.drawCircle(centerX, centerY, outerRadius, fillPaint)

        ringPaint.color = context.getColor(R.color.float_ball_white_stroke)
        canvas.drawCircle(centerX, centerY, outerRadius - ringWidth / 2, ringPaint)

        fengshenLogo?.let { logo ->
            val half = (outerRadius * 0.66f).toInt()
            logo.setBounds(
                (centerX - half).toInt(),
                (centerY - half).toInt(),
                (centerX + half).toInt(),
                (centerY + half).toInt(),
            )
            logo.draw(canvas)
        }
    }

    /** 蓝星：保留原有蓝渐变圆底和四角星标记 */
    private fun drawBlueStar(canvas: Canvas, centerX: Float, centerY: Float, outerRadius: Float) {
        fillPaint.shader = blueGradient
        fillPaint.setShadowLayer(shadowRadius, 0f, shadowRadius * 0.35f, 0x66000000)
        canvas.drawCircle(centerX, centerY, outerRadius, fillPaint)

        ringPaint.color = context.getColor(R.color.float_ball_ring)
        canvas.drawCircle(centerX, centerY, outerRadius - ringWidth / 2, ringPaint)

        // 四段二次贝塞尔拼成四角星，随悬浮球半径缩放
        val markRadius = outerRadius * 0.44f
        markPath.reset()
        markPath.moveTo(centerX, centerY - markRadius)
        markPath.quadTo(centerX + markRadius * 0.18f, centerY - markRadius * 0.18f, centerX + markRadius, centerY)
        markPath.quadTo(centerX + markRadius * 0.18f, centerY + markRadius * 0.18f, centerX, centerY + markRadius)
        markPath.quadTo(centerX - markRadius * 0.18f, centerY + markRadius * 0.18f, centerX - markRadius, centerY)
        markPath.quadTo(centerX - markRadius * 0.18f, centerY - markRadius * 0.18f, centerX, centerY - markRadius)
        markPath.close()
        canvas.drawPath(markPath, markPaint)
    }

    /** 墨点：半透明深色玻璃圆底加细描边，夜间不刺眼；内部不加中心点 */
    private fun drawInk(canvas: Canvas, centerX: Float, centerY: Float, outerRadius: Float) {
        fillPaint.shader = inkGradient
        fillPaint.setShadowLayer(shadowRadius, 0f, shadowRadius * 0.35f, 0x66000000)
        canvas.drawCircle(centerX, centerY, outerRadius, fillPaint)

        ringPaint.color = context.getColor(R.color.float_ball_ink_ring)
        canvas.drawCircle(centerX, centerY, outerRadius - ringWidth / 2, ringPaint)
    }
}
