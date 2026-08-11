package com.example.arrowpop

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class LobbyView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    interface Listener {
        fun onStartGame()
        fun onSelectLevel()
        fun onShop()
        fun onLobbySettings()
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
    private val ambientBlurFilters = Array(3) { index ->
        BlurMaskFilter(dp(8f + index * 3f), BlurMaskFilter.Blur.NORMAL)
    }
    private val startRect = RectF()
    private val levelsRect = RectF()
    private val shopRect = RectF()
    private val settingsRect = RectF()

    private var palette = ArrowGameView.Palettes.ALL.first()
    private var selectedLevel = 1
    private var selectedStars = 0
    private var maxUnlockedLevel = 1
    private var coins = 0
    private var assists = 4
    private var totalStars = 0
    private var systemTopInset = 0f
    private var systemBottomInset = 0f
    private var downX = 0f
    private var downY = 0f
    private var backgroundShader: Shader? = null
    private var ambientTracks = emptyList<AmbientTrack>()

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "箭头突围大厅"
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            systemTopInset = bars.top.toFloat()
            systemBottomInset = bars.bottom.toFloat()
            invalidate()
            insets
        }
    }

    fun setPalette(index: Int) {
        palette = ArrowGameView.Palettes.ALL[index.coerceIn(ArrowGameView.Palettes.ALL.indices)]
        rebuildBackgroundShader()
        rebuildAmbientTracks()
        invalidate()
    }

    fun setState(
        selectedLevel: Int,
        selectedStars: Int,
        maxUnlockedLevel: Int,
        coins: Int,
        assists: Int,
        totalStars: Int,
    ) {
        this.selectedLevel = selectedLevel.coerceAtLeast(1)
        this.selectedStars = selectedStars.coerceIn(0, 3)
        this.maxUnlockedLevel = maxUnlockedLevel.coerceAtLeast(1)
        this.coins = coins.coerceAtLeast(0)
        this.assists = assists.coerceAtLeast(0)
        this.totalStars = totalStars.coerceAtLeast(0)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        drawBackground(canvas, now)
        drawTopBar(canvas)
        drawHero(canvas, now)
        drawActions(canvas)
        postInvalidateOnAnimation()
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        super.onSizeChanged(width, height, oldWidth, oldHeight)
        rebuildBackgroundShader()
        rebuildAmbientTracks()
    }

    private fun rebuildBackgroundShader() {
        if (width <= 0 || height <= 0) return
        backgroundShader = LinearGradient(
            0f,
            0f,
            width.toFloat(),
            height.toFloat(),
            ColorUtils.blendARGB(palette.chrome, Color.WHITE, 0.35f),
            palette.boardBackground,
            Shader.TileMode.CLAMP,
        )
    }

    private fun drawBackground(canvas: Canvas, now: Long) {
        paint.style = Paint.Style.FILL
        paint.shader = backgroundShader
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null

        for (track in ambientTracks) {
            val phase = ((now + track.phaseOffset) % track.duration) / track.duration.toFloat()
            val headDistance = track.measure.length * phase
            val movingPath = Path()
            track.measure.getSegment(
                max(0f, headDistance - track.trailLength),
                headDistance,
                movingPath,
                true,
            )
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = track.strokeWidth
            paint.color = ColorUtils.setAlphaComponent(track.color, track.alpha)
            paint.maskFilter = ambientBlurFilters[track.blurIndex]
            canvas.drawPath(movingPath, paint)

            val position = FloatArray(2)
            val tangent = FloatArray(2)
            if (track.measure.getPosTan(headDistance.coerceAtMost(track.measure.length - 0.01f), position, tangent)) {
                val tangentLength = max(0.001f, kotlin.math.hypot(tangent[0], tangent[1]))
                val dx = tangent[0] / tangentLength
                val dy = tangent[1] / tangentLength
                val tipX = position[0] + dx * dp(13f)
                val tipY = position[1] + dy * dp(13f)
                val baseX = position[0] - dx * dp(3f)
                val baseY = position[1] - dy * dp(3f)
                val arrowHead = Path().apply {
                    moveTo(tipX, tipY)
                    lineTo(baseX - dy * dp(9f), baseY + dx * dp(9f))
                    lineTo(baseX + dy * dp(9f), baseY - dx * dp(9f))
                    close()
                }
                paint.style = Paint.Style.FILL
                canvas.drawPath(arrowHead, paint)
            }
            paint.maskFilter = null
        }

        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 82)
        canvas.drawCircle(width * 0.18f, height * 0.32f, dp(95f), paint)
        paint.color = ColorUtils.setAlphaComponent(palette.mint, 16)
        canvas.drawCircle(width * 0.86f, height * 0.70f, dp(120f), paint)
    }

    private fun rebuildAmbientTracks() {
        if (width <= 0 || height <= 0) return
        val margin = dp(130f)
        ambientTracks = List(14) { index ->
            val laneA = height * ((index * 0.173f + 0.08f) % 0.84f + 0.06f)
            val laneB = height * ((index * 0.291f + 0.19f) % 0.78f + 0.10f)
            val columnA = width * ((index * 0.217f + 0.16f) % 0.76f + 0.12f)
            val columnB = width * ((index * 0.337f + 0.09f) % 0.72f + 0.14f)
            val path = Path().apply {
                when (index % 4) {
                    0 -> {
                        moveTo(-margin, laneA)
                        lineTo(width + margin, laneA)
                    }
                    1 -> {
                        moveTo(columnA, -margin)
                        lineTo(columnA, height + margin)
                    }
                    2 -> {
                        moveTo(-margin, laneA)
                        lineTo(columnA, laneA)
                        lineTo(columnA, laneB)
                        lineTo(width + margin, laneB)
                    }
                    else -> {
                        moveTo(columnA, -margin)
                        lineTo(columnA, laneA)
                        lineTo(columnB, laneA)
                        lineTo(columnB, height + margin)
                    }
                }
            }
            val measure = PathMeasure(path, false)
            val speed = dp(175f + index % 4 * 24f)
            AmbientTrack(
                measure = measure,
                duration = (measure.length / speed * 1_000f).toLong().coerceAtLeast(1_800L),
                phaseOffset = index * 577L,
                trailLength = dp(58f + index % 4 * 16f),
                strokeWidth = dp(4.8f + index % 2),
                color = if (index % 4 == 0) palette.blue else palette.accent,
                alpha = 30 + index % 4 * 7,
                blurIndex = index % ambientBlurFilters.size,
            )
        }
    }

    private fun drawTopBar(canvas: Canvas) {
        val top = systemTopInset + dp(14f)
        settingsRect.set(width - dp(57f), top, width - dp(15f), top + dp(42f))
        val firstLeft = dp(14f)
        val gap = dp(6f)
        val statusRight = settingsRect.left - dp(8f)
        val pillWidth = min(dp(84f), (statusRight - firstLeft - gap * 2f) / 3f)
        drawStatusPill(canvas, firstLeft, top, pillWidth, "● $coins", palette.yellow)
        drawStatusPill(canvas, firstLeft + pillWidth + gap, top, pillWidth, "✦ $assists", palette.blue)
        drawStatusPill(canvas, firstLeft + (pillWidth + gap) * 2f, top, pillWidth, "★ $totalStars", palette.yellow)

        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 190)
        canvas.drawRoundRect(settingsRect, dp(15f), dp(15f), paint)
        textPaint.color = palette.text
        textPaint.textSize = dp(20f)
        canvas.drawText("⚙", settingsRect.centerX(), settingsRect.centerY() + dp(7f), textPaint)
    }

    private fun drawStatusPill(canvas: Canvas, left: Float, top: Float, width: Float, label: String, color: Int) {
        val rect = RectF(left, top, left + width, top + dp(42f))
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 205)
        canvas.drawRoundRect(rect, dp(16f), dp(16f), paint)
        textPaint.textSize = dp(13f)
        textPaint.color = color
        canvas.drawText(label, rect.centerX(), rect.centerY() + dp(5f), textPaint)
    }

    private fun drawHero(canvas: Canvas, now: Long) {
        val contentTop = systemTopInset + dp(72f)
        val contentBottom = height - systemBottomInset - dp(30f)
        val centerY = (contentTop + contentBottom) / 2f
        val logoY = max(contentTop + dp(62f), centerY - dp(185f))
        val pulse = 1f + sin(now * 0.0032).toFloat() * 0.035f

        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(palette.accent, 28)
        canvas.drawCircle(width / 2f, logoY, dp(51f) * pulse, paint)
        paint.color = palette.accent
        canvas.drawCircle(width / 2f, logoY, dp(39f) * pulse, paint)
        drawLogoArrow(canvas, width / 2f, logoY, pulse)

        textPaint.color = palette.text
        textPaint.textSize = dp(31f)
        canvas.drawText("箭头突围", width / 2f, logoY + dp(86f), textPaint)
        textPaint.color = palette.textSoft
        textPaint.textSize = dp(13.5f)
        canvas.drawText("看清方向，拆开每一层嵌套", width / 2f, logoY + dp(113f), textPaint)
    }

    private fun drawLogoArrow(canvas: Canvas, x: Float, y: Float, scale: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(5f) * scale
        paint.color = Color.WHITE
        val path = Path().apply {
            moveTo(x - dp(19f) * scale, y + dp(14f) * scale)
            lineTo(x - dp(19f) * scale, y - dp(10f) * scale)
            lineTo(x + dp(12f) * scale, y - dp(10f) * scale)
        }
        canvas.drawPath(path, paint)
        paint.style = Paint.Style.FILL
        val head = Path().apply {
            moveTo(x + dp(23f) * scale, y - dp(10f) * scale)
            lineTo(x + dp(8f) * scale, y - dp(20f) * scale)
            lineTo(x + dp(8f) * scale, y)
            close()
        }
        canvas.drawPath(head, paint)
    }

    private fun drawActions(canvas: Canvas) {
        val contentTop = systemTopInset + dp(72f)
        val contentBottom = height - systemBottomInset - dp(22f)
        val centerY = (contentTop + contentBottom) / 2f
        val cardWidth = min(width - dp(38f), dp(350f))
        val left = width / 2f - cardWidth / 2f
        val right = width / 2f + cardWidth / 2f
        val startTop = min(contentBottom - dp(205f), centerY + dp(35f))

        startRect.set(left, startTop, right, startTop + dp(66f))
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(palette.accentDark, 230)
        canvas.drawRoundRect(startRect.left, startRect.top + dp(5f), startRect.right, startRect.bottom + dp(5f), dp(21f), dp(21f), paint)
        paint.shader = LinearGradient(
            startRect.left,
            startRect.top,
            startRect.right,
            startRect.bottom,
            palette.accent,
            ColorUtils.blendARGB(palette.accent, palette.blue, 0.32f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRoundRect(startRect, dp(21f), dp(21f), paint)
        paint.shader = null
        textPaint.color = Color.WHITE
        textPaint.textSize = dp(18f)
        canvas.drawText("开始游戏", startRect.centerX(), startRect.centerY() - dp(1f), textPaint)
        textPaint.textSize = dp(11.5f)
        textPaint.color = ColorUtils.setAlphaComponent(Color.WHITE, 205)
        val selectedRating = if (selectedStars > 0) " · ${"★".repeat(selectedStars)}" else " · 尚未通关"
        canvas.drawText("第 $selectedLevel 关$selectedRating", startRect.centerX(), startRect.centerY() + dp(20f), textPaint)

        val gap = dp(12f)
        val smallWidth = (cardWidth - gap) / 2f
        levelsRect.set(left, startRect.bottom + dp(18f), left + smallWidth, startRect.bottom + dp(88f))
        shopRect.set(levelsRect.right + gap, levelsRect.top, right, levelsRect.bottom)
        drawSecondaryAction(canvas, levelsRect, "选择关卡", "${maxUnlockedLevel - 1} 关已通过 · $totalStars ★", palette.blue)
        drawSecondaryAction(canvas, shopRect, "金币商店", "唯一商品：聪明药水", palette.yellow)

        textPaint.color = palette.textSoft
        textPaint.textSize = dp(11.5f)
        canvas.drawText("每次提示或自动消耗 1 次辅助", width / 2f, levelsRect.bottom + dp(35f), textPaint)
    }

    private fun drawSecondaryAction(
        canvas: Canvas,
        rect: RectF,
        title: String,
        subtitle: String,
        color: Int,
    ) {
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(Color.BLACK, 18)
        canvas.drawRoundRect(rect.left, rect.top + dp(4f), rect.right, rect.bottom + dp(4f), dp(19f), dp(19f), paint)
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 218)
        canvas.drawRoundRect(rect, dp(19f), dp(19f), paint)
        paint.color = ColorUtils.setAlphaComponent(color, 28)
        canvas.drawCircle(rect.right - dp(23f), rect.top + dp(22f), dp(10f), paint)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = palette.text
        textPaint.textSize = dp(14f)
        canvas.drawText(title, rect.left + dp(18f), rect.top + dp(38f), textPaint)
        textPaint.color = palette.textSoft
        textPaint.textSize = dp(10f)
        canvas.drawText(subtitle, rect.left + dp(18f), rect.bottom - dp(10f), textPaint)
        textPaint.textAlign = Paint.Align.CENTER
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (kotlin.math.hypot(event.x - downX, event.y - downY) <= dp(12f)) {
                    when {
                        startRect.contains(event.x, event.y) -> listener?.onStartGame()
                        levelsRect.contains(event.x, event.y) -> listener?.onSelectLevel()
                        shopRect.contains(event.x, event.y) -> listener?.onShop()
                        settingsRect.contains(event.x, event.y) -> listener?.onLobbySettings()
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

    private data class AmbientTrack(
        val measure: PathMeasure,
        val duration: Long,
        val phaseOffset: Long,
        val trailLength: Float,
        val strokeWidth: Float,
        val color: Int,
        val alpha: Int,
        val blurIndex: Int,
    )

    private fun dp(value: Float): Float = value * density
}
