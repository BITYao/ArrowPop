package com.example.arrowpop

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

class LevelSelectView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    interface Listener {
        fun onBackFromLevels()
        fun onLevelSelected(level: Int)
    }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans", android.graphics.Typeface.BOLD)
    }
    private val backRect = RectF()
    private val levelRects = mutableListOf<Pair<Int, RectF>>()

    private var palette = ArrowGameView.Palettes.ALL.first()
    private var maxUnlockedLevel = 1
    private var selectedLevel = 1
    private var starsByLevel = IntArray(51)
    private var totalStars = 0
    private var totalLevels = 50
    private var topInset = 0f
    private var bottomInset = 0f
    private var scrollOffset = 0f
    private var maxScroll = 0f
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var moved = false

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "关卡选择"
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topInset = bars.top.toFloat()
            bottomInset = bars.bottom.toFloat()
            invalidate()
            insets
        }
    }

    fun setPalette(index: Int) {
        palette = ArrowGameView.Palettes.ALL[index.coerceIn(ArrowGameView.Palettes.ALL.indices)]
        invalidate()
    }

    fun setState(maxUnlockedLevel: Int, selectedLevel: Int, starsByLevel: IntArray) {
        this.maxUnlockedLevel = maxUnlockedLevel.coerceAtLeast(1)
        this.selectedLevel = selectedLevel.coerceIn(1, this.maxUnlockedLevel)
        totalLevels = max(50, ceil((this.maxUnlockedLevel + 10) / 10f).toInt() * 10)
        this.starsByLevel = IntArray(totalLevels + 1) { level ->
            starsByLevel.getOrElse(level) { 0 }.coerceIn(0, 3)
        }
        totalStars = this.starsByLevel.sum()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawBackground(canvas)
        drawHeader(canvas)
        drawGrid(canvas)
    }

    private fun drawBackground(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f,
            0f,
            width.toFloat(),
            height.toFloat(),
            ColorUtils.blendARGB(palette.chrome, Color.WHITE, 0.42f),
            palette.boardBackground,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
    }

    private fun drawHeader(canvas: Canvas) {
        val headerBottom = topInset + dp(88f)
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 205)
        canvas.drawRoundRect(
            dp(12f),
            topInset + dp(9f),
            width - dp(12f),
            headerBottom,
            dp(23f),
            dp(23f),
            paint,
        )
        backRect.set(dp(20f), topInset + dp(22f), dp(62f), topInset + dp(64f))
        paint.color = ColorUtils.setAlphaComponent(palette.accent, 24)
        canvas.drawRoundRect(backRect, dp(14f), dp(14f), paint)
        textPaint.color = palette.accent
        textPaint.textSize = dp(24f)
        canvas.drawText("‹", backRect.centerX(), backRect.centerY() + dp(8f), textPaint)

        textPaint.color = palette.text
        textPaint.textSize = dp(22f)
        canvas.drawText("选择关卡", width / 2f, topInset + dp(43f), textPaint)
        textPaint.color = palette.textSoft
        textPaint.textSize = dp(11.5f)
        canvas.drawText("每行 5 关 · 灰色关卡尚未解锁", width / 2f, topInset + dp(66f), textPaint)

        val starRect = RectF(width - dp(91f), topInset + dp(23f), width - dp(23f), topInset + dp(61f))
        paint.color = ColorUtils.setAlphaComponent(palette.yellow, 28)
        canvas.drawRoundRect(starRect, dp(14f), dp(14f), paint)
        textPaint.color = palette.yellow
        textPaint.textSize = dp(13f)
        canvas.drawText("★ $totalStars", starRect.centerX(), starRect.centerY() + dp(5f), textPaint)
    }

    private fun drawGrid(canvas: Canvas) {
        val contentTop = topInset + dp(104f)
        val contentBottom = height - bottomInset - dp(16f)
        val side = dp(14f)
        val gap = dp(8f)
        val cellWidth = (width - side * 2f - gap * 4f) / 5f
        val cellHeight = min(dp(68f), cellWidth * 1.08f)
        val rowGap = dp(11f)
        val rows = ceil(totalLevels / 5f).toInt()
        val totalHeight = rows * cellHeight + max(0, rows - 1) * rowGap
        maxScroll = max(0f, totalHeight - (contentBottom - contentTop))
        scrollOffset = scrollOffset.coerceIn(0f, maxScroll)
        levelRects.clear()

        canvas.save()
        canvas.clipRect(0f, contentTop, width.toFloat(), contentBottom)
        for (level in 1..totalLevels) {
            val index = level - 1
            val row = index / 5
            val column = index % 5
            val left = side + column * (cellWidth + gap)
            val top = contentTop + row * (cellHeight + rowGap) - scrollOffset
            val rect = RectF(left, top, left + cellWidth, top + cellHeight)
            levelRects += level to RectF(rect)
            if (rect.bottom < contentTop || rect.top > contentBottom) continue
            drawLevelButton(canvas, rect, level)
        }
        canvas.restore()
    }

    private fun drawLevelButton(canvas: Canvas, rect: RectF, level: Int) {
        val unlocked = level <= maxUnlockedLevel
        val selected = level == selectedLevel
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(Color.BLACK, if (unlocked) 18 else 10)
        canvas.drawRoundRect(rect.left, rect.top + dp(3f), rect.right, rect.bottom + dp(3f), dp(16f), dp(16f), paint)
        paint.color = when {
            !unlocked -> Color.rgb(222, 224, 230)
            selected -> ColorUtils.blendARGB(palette.accent, Color.WHITE, 0.10f)
            else -> ColorUtils.setAlphaComponent(Color.WHITE, 225)
        }
        canvas.drawRoundRect(rect, dp(16f), dp(16f), paint)
        if (selected) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(2.3f)
            paint.color = palette.accentDark
            canvas.drawRoundRect(rect, dp(16f), dp(16f), paint)
        }

        textPaint.color = if (unlocked) {
            if (selected) Color.WHITE else palette.text
        } else {
            Color.rgb(151, 155, 166)
        }
        textPaint.textSize = dp(17f)
        canvas.drawText(level.toString(), rect.centerX(), rect.top + rect.height() * 0.46f, textPaint)
        textPaint.textSize = dp(9.5f)
        textPaint.color = when {
            !unlocked -> Color.rgb(158, 161, 170)
            starsByLevel.getOrElse(level) { 0 } > 0 -> palette.yellow
            selected -> ColorUtils.setAlphaComponent(Color.WHITE, 210)
            else -> palette.textSoft
        }
        val stars = starsByLevel.getOrElse(level) { 0 }
        val label = when {
            !unlocked -> "未解锁"
            stars > 0 -> "★".repeat(stars) + "☆".repeat(3 - stars)
            level == maxUnlockedLevel -> "新关卡"
            else -> "☆☆☆"
        }
        canvas.drawText(label, rect.centerX(), rect.bottom - dp(10f), textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastY = event.y
                moved = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (hypot(event.x - downX, event.y - downY) > dp(7f)) moved = true
                if (moved && event.y > topInset + dp(92f)) {
                    scrollOffset = (scrollOffset - (event.y - lastY)).coerceIn(0f, maxScroll)
                    invalidate()
                }
                lastY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!moved) {
                    when {
                        backRect.contains(event.x, event.y) -> listener?.onBackFromLevels()
                        else -> levelRects.firstOrNull { (_, rect) -> rect.contains(event.x, event.y) }
                            ?.first
                            ?.takeIf { it <= maxUnlockedLevel }
                            ?.let { listener?.onLevelSelected(it) }
                    }
                }
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun dp(value: Float): Float = value * density
}
