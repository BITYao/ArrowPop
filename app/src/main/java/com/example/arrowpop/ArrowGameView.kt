package com.example.arrowpop

import android.animation.TimeInterpolator
import android.content.Context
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
import android.view.animation.AccelerateDecelerateInterpolator
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class ArrowGameView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    interface Listener {
        fun onSettingsRequested()
        fun onFeedbackRequested()
        fun onThemeRequested()
        fun onLevelPickerRequested()
        fun onHomeRequested()
        fun onRunChanged(
            level: Int,
            removedIds: Set<Int>,
            hearts: Int,
            elapsedMs: Long,
            usedHint: Boolean,
        )
        fun onLevelCompleted(level: Int, coinsEarned: Int, starsEarned: Int)
        fun onConsumeHint(): Boolean
        fun onConsumeBooster(): Boolean
        fun onEffect(effect: Effect)
    }

    enum class Effect { TAP, FLY, BLOCKED, COMPLETE, STAR_ONE, STAR_TWO, STAR_THREE, BUTTON }

    var listener: Listener? = null

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = android.graphics.Typeface.create("sans", android.graphics.Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val interpolator: TimeInterpolator = AccelerateDecelerateInterpolator()

    private var engine = GameEngine(LevelGenerator.generate(1))
    private var paletteIndex = 0
    private var palette = Palettes.ALL.first()
    private var zoom = 1f
    private var minimumZoom = 0.96f
    private var assistCredits = 4
    private var coinBalance = 0
    private var lastCoinReward = 0
    private var lastStarRating = 0
    private var celebrationSoundStage = 0
    private var usedHint = false
    private var timedOut = false
    private var clockBaseMs = 0L
    private var clockStartedAt = 0L
    private var clockRunning = false
    private var lastAutoSaveBucket = -1L
    private var paused = false
    private var completionVisible = false
    private var completedAt = Long.MAX_VALUE
    private var hintPieceId: Int? = null
    private var hintUntil = 0L
    private var blockedPieceId: Int? = null
    private var blockedAt = 0L
    private var blockedShakeAt = 0L
    private var recoveringPieceId: Int? = null
    private var recoveringAt = 0L
    private var heartPulseAt = 0L

    private val flyingPieces = mutableListOf<FlyingPiece>()
    private val particles = mutableListOf<Particle>()
    private val settingsRect = RectF()
    private val feedbackRect = RectF()
    private val themeRect = RectF()
    private val levelRect = RectF()
    private val pauseRect = RectF()
    private val restartRect = RectF()
    private val autoRect = RectF()
    private val hintRect = RectF()
    private val sliderRect = RectF()
    private val boardRect = RectF()
    private val primaryOverlayRect = RectF()
    private val secondaryOverlayRect = RectF()

    private var headerHeight = 0f
    private var footerHeight = 0f
    private var cellSize = 1f
    private var boardLeft = 0f
    private var boardTop = 0f
    private var boardOffsetX = 0f
    private var boardOffsetY = 0f
    private var systemTopInset = 0f
    private var systemBottomInset = 0f
    private var touchDownX = 0f
    private var touchDownY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var draggingSlider = false
    private var panningBoard = false
    private var gestureMoved = false
    private var pinchStartDistance = 0f
    private var pinchStartZoom = 1f

    init {
        isFocusable = true
        isClickable = true
        contentDescription = "箭头突围游戏区域"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val newTop = bars.top.toFloat()
            val newBottom = bars.bottom.toFloat()
            if (newTop != systemTopInset || newBottom != systemBottomInset) {
                systemTopInset = newTop
                systemBottomInset = newBottom
                invalidate()
            }
            insets
        }
    }

    fun loadLevel(level: Int, savedRun: GameProgress.SavedRun? = null) {
        val now = SystemClock.uptimeMillis()
        val board = LevelGenerator.generate(level)
        engine = GameEngine(board, savedRun?.removedPieceIds.orEmpty(), savedRun?.hearts ?: 3)
        flyingPieces.clear()
        particles.clear()
        boardOffsetX = 0f
        boardOffsetY = 0f
        hintPieceId = null
        blockedPieceId = null
        recoveringPieceId = null
        paused = false
        usedHint = savedRun?.usedHint ?: false
        clockBaseMs = savedRun?.elapsedMs?.coerceAtMost(RewardCalculator.TIME_LIMIT_MS) ?: 0L
        clockStartedAt = now
        timedOut = clockBaseMs >= RewardCalculator.TIME_LIMIT_MS
        clockRunning = !engine.isComplete && !engine.isGameOver && !timedOut
        lastAutoSaveBucket = clockBaseMs / AUTO_SAVE_INTERVAL_MS
        lastCoinReward = 0
        lastStarRating = 0
        celebrationSoundStage = 0
        completionVisible = engine.isComplete
        completedAt = if (engine.isComplete) 0L else Long.MAX_VALUE
        notifyRunChanged(now)
        announceForAccessibility("第 ${board.number} 关，剩余 ${engine.remainingCount} 个箭头")
        invalidate()
    }

    fun restartLevel() {
        loadLevel(engine.board.number, null)
    }

    fun setPalette(index: Int) {
        paletteIndex = index.coerceIn(Palettes.ALL.indices)
        palette = Palettes.ALL[paletteIndex]
        invalidate()
    }

    fun setResourceCounts(assists: Int, coins: Int) {
        assistCredits = assists.coerceAtLeast(0)
        coinBalance = coins.coerceAtLeast(0)
        invalidate()
    }

    fun showPause() {
        if (!engine.isComplete && !engine.isGameOver && !timedOut) {
            freezeClock()
            paused = true
            notifyRunChanged()
            invalidate()
        }
    }

    fun isPaused(): Boolean = paused

    fun currentLevel(): Int = engine.board.number

    private fun elapsedMs(now: Long = SystemClock.uptimeMillis()): Long =
        (clockBaseMs + if (clockRunning) now - clockStartedAt else 0L)
            .coerceIn(0L, RewardCalculator.TIME_LIMIT_MS)

    private fun freezeClock(now: Long = SystemClock.uptimeMillis()) {
        if (!clockRunning) return
        clockBaseMs = elapsedMs(now)
        clockRunning = false
    }

    private fun resumeClock(now: Long = SystemClock.uptimeMillis()) {
        if (paused || timedOut || engine.isComplete || engine.isGameOver || clockRunning) return
        clockStartedAt = now
        clockRunning = true
    }

    private fun updateClock(now: Long) {
        if (!clockRunning) return
        val elapsed = elapsedMs(now)
        if (elapsed >= RewardCalculator.TIME_LIMIT_MS) {
            clockBaseMs = RewardCalculator.TIME_LIMIT_MS
            clockRunning = false
            timedOut = true
            listener?.onEffect(Effect.BLOCKED)
            notifyRunChanged(now)
            announceForAccessibility("时间到，本关挑战失败")
            invalidate()
            return
        }
        val bucket = elapsed / AUTO_SAVE_INTERVAL_MS
        if (bucket > lastAutoSaveBucket) {
            lastAutoSaveBucket = bucket
            notifyRunChanged(now)
        }
    }

    private fun notifyRunChanged(now: Long = SystemClock.uptimeMillis()) {
        listener?.onRunChanged(
            engine.board.number,
            engine.removedIds,
            engine.hearts,
            elapsedMs(now),
            usedHint,
        )
    }

    private fun remainingTimeText(now: Long): String {
        val remainingMs = (RewardCalculator.TIME_LIMIT_MS - elapsedMs(now)).coerceAtLeast(0L)
        val totalSeconds = (remainingMs + 999L) / 1_000L
        return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
    }

    private fun elapsedTimeText(): String {
        val totalSeconds = elapsedMs() / 1_000L
        return "%d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        updateClock(now)
        updateLayout()

        canvas.drawColor(palette.boardBackground)
        drawHeader(canvas, now)
        drawBoard(canvas, now)
        drawFooter(canvas)
        drawParticles(canvas, now)

        if (engine.isGameOver || timedOut) drawGameOverOverlay(canvas)
        else if (paused) drawPauseOverlay(canvas)
        else {
            if (now >= completedAt) completionVisible = true
            if (completionVisible) drawCompleteOverlay(canvas, now)
        }

        val animating = flyingPieces.isNotEmpty() || particles.isNotEmpty() ||
            now < hintUntil || now - blockedShakeAt < 420L ||
            (blockedPieceId != null && now - blockedAt < ERROR_COLOR_DURATION) ||
            (recoveringPieceId != null && now - recoveringAt < ERROR_COLOR_DURATION) ||
            (engine.isComplete && !completionVisible) ||
            (completionVisible && now - completedAt < CELEBRATION_DURATION)
        if (animating) postInvalidateOnAnimation()
        else if (clockRunning) postInvalidateDelayed(CLOCK_REFRESH_MS)
    }

    private fun updateLayout() {
        headerHeight = systemTopInset + dp(80f)
        footerHeight = systemBottomInset + dp(72f)
        val horizontalMargin = dp(12f)
        boardRect.set(
            horizontalMargin,
            headerHeight + dp(6f),
            width - horizontalMargin,
            height - footerHeight - dp(6f),
        )
        val unscaledCell = min(
            boardRect.width() / (engine.board.columns - 0.1f),
            boardRect.height() / (engine.board.rows - 0.1f),
        )
        val unscaledGridWidth = unscaledCell * (engine.board.columns - 1)
        val preferredMinimumWidth = boardRect.width() * 0.80f
        minimumZoom = max(MIN_ZOOM_FLOOR, preferredMinimumWidth / max(1f, unscaledGridWidth))
            .coerceAtMost(1f)
        if (zoom < minimumZoom) zoom = minimumZoom
        cellSize = unscaledCell * zoom
        val boardWidth = cellSize * (engine.board.columns - 1)
        val boardHeight = cellSize * (engine.board.rows - 1)
        val visualWidth = cellSize * (engine.board.columns - 0.16f)
        val visualHeight = cellSize * (engine.board.rows - 0.16f)
        val maxOffsetX = max(0f, (visualWidth - boardRect.width()) / 2f)
        val maxOffsetY = max(0f, (visualHeight - boardRect.height()) / 2f)
        boardOffsetX = boardOffsetX.coerceIn(-maxOffsetX, maxOffsetX)
        boardOffsetY = boardOffsetY.coerceIn(-maxOffsetY, maxOffsetY)
        boardLeft = boardRect.centerX() - boardWidth / 2f + boardOffsetX
        boardTop = boardRect.centerY() - boardHeight / 2f + boardOffsetY
    }

    private fun drawHeader(canvas: Canvas, now: Long) {
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f,
            0f,
            width.toFloat(),
            headerHeight,
            palette.chrome,
            ColorUtils.blendARGB(palette.chrome, Color.WHITE, 0.56f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, width.toFloat(), headerHeight, paint)
        paint.shader = null
        paint.color = ColorUtils.setAlphaComponent(palette.accent, 24)
        canvas.drawRect(0f, headerHeight - dp(1f), width.toFloat(), headerHeight, paint)

        val itemTop = systemTopInset + dp(7f)
        val itemWidth = min(dp(43f), width * 0.106f)
        val itemGap = min(dp(5f), width * 0.011f)
        settingsRect.set(dp(9f), itemTop, dp(9f) + itemWidth, itemTop + dp(60f))
        feedbackRect.set(settingsRect.right + itemGap, itemTop, settingsRect.right + itemGap + itemWidth, itemTop + dp(60f))
        themeRect.set(feedbackRect.right + itemGap, itemTop, feedbackRect.right + itemGap + itemWidth, itemTop + dp(60f))
        drawMenuItem(canvas, settingsRect, "设置", MenuIcon.GEAR, palette.mint)
        drawMenuItem(canvas, feedbackRect, "反馈", MenuIcon.CHAT, palette.yellow)
        drawMenuItem(canvas, themeRect, "主题", MenuIcon.SPARKLE, palette.blue)

        val controlsRight = width - dp(10f)
        val controlsWidth = min(dp(84f), width * 0.22f)
        val controlTop = systemTopInset + dp(12f)
        pauseRect.set(controlsRight - controlsWidth, controlTop, controlsRight - controlsWidth / 2f, controlTop + dp(40f))
        restartRect.set(controlsRight - controlsWidth / 2f, controlTop, controlsRight, controlTop + dp(40f))

        val headerCenterX = (themeRect.right + pauseRect.left) / 2f
        levelRect.set(themeRect.right + dp(7f), systemTopInset + dp(7f), pauseRect.left - dp(7f), systemTopInset + dp(62f))
        paint.color = ColorUtils.setAlphaComponent(Color.BLACK, 12)
        canvas.drawRoundRect(
            levelRect.left,
            levelRect.top + dp(2f),
            levelRect.right,
            levelRect.bottom + dp(2f),
            dp(17f),
            dp(17f),
            paint,
        )
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 174)
        canvas.drawRoundRect(levelRect, dp(17f), dp(17f), paint)
        textPaint.color = if (RewardCalculator.TIME_LIMIT_MS - elapsedMs(now) <= 60_000L) palette.red else palette.text
        textPaint.textSize = min(dp(17f), width * 0.042f)
        canvas.drawText(
            "第 ${engine.board.number} 关  ·  ${remainingTimeText(now)}",
            headerCenterX,
            levelRect.top + dp(23f),
            textPaint,
        )
        val heartScale = if (now - heartPulseAt < 360L) {
            1f + 0.18f * sin((now - heartPulseAt) / 360f * Math.PI).toFloat()
        } else 1f
        val heartY = levelRect.top + dp(42f)
        val heartGap = min(dp(20f), width * 0.052f)
        for (index in 0 until 3) {
            drawHeart(
                canvas,
                headerCenterX + (index - 1) * heartGap,
                heartY,
                dp(7.5f) * heartScale,
                index < engine.hearts,
            )
        }

        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 148)
        canvas.drawRoundRect(
            pauseRect.left,
            pauseRect.top,
            restartRect.right,
            restartRect.bottom,
            dp(20f),
            dp(20f),
            paint,
        )
        paint.color = palette.textSoft
        paint.strokeWidth = dp(3f)
        paint.style = Paint.Style.STROKE
        val px = pauseRect.centerX()
        canvas.drawLine(px - dp(4f), pauseRect.centerY() - dp(7f), px - dp(4f), pauseRect.centerY() + dp(7f), paint)
        canvas.drawLine(px + dp(4f), pauseRect.centerY() - dp(7f), px + dp(4f), pauseRect.centerY() + dp(7f), paint)
        drawRestartIcon(canvas, restartRect.centerX(), restartRect.centerY(), dp(10f), palette.textSoft)

        val total = max(1, engine.board.pieces.size)
        val progress = 1f - engine.remainingCount.toFloat() / total
        val progressRect = RectF(dp(13f), headerHeight - dp(7f), width - dp(13f), headerHeight - dp(3f))
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(palette.text, 25)
        canvas.drawRoundRect(progressRect, dp(3f), dp(3f), paint)
        paint.color = palette.accent
        canvas.drawRoundRect(
            progressRect.left,
            progressRect.top,
            progressRect.left + progressRect.width() * progress,
            progressRect.bottom,
            dp(3f),
            dp(3f),
            paint,
        )
    }

    private fun drawMenuItem(canvas: Canvas, rect: RectF, label: String, icon: MenuIcon, color: Int) {
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(Color.BLACK, 11)
        canvas.drawRoundRect(rect.left, rect.top + dp(2f), rect.right, rect.bottom + dp(2f), dp(14f), dp(14f), paint)
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 154)
        canvas.drawRoundRect(rect, dp(14f), dp(14f), paint)
        val iconRect = RectF(rect.left + dp(5f), rect.top + dp(4f), rect.right - dp(5f), rect.top + dp(37f))
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.blendARGB(color, Color.BLACK, 0.10f)
        canvas.drawRoundRect(iconRect.left, iconRect.top + dp(2f), iconRect.right, iconRect.bottom + dp(3f), dp(10f), dp(10f), paint)
        paint.color = color
        canvas.drawRoundRect(iconRect, dp(10f), dp(10f), paint)
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 45)
        canvas.drawCircle(iconRect.left + dp(8f), iconRect.top + dp(7f), dp(7f), paint)
        when (icon) {
            MenuIcon.GEAR -> drawGear(canvas, iconRect.centerX(), iconRect.centerY(), dp(8f))
            MenuIcon.CHAT -> drawChat(canvas, iconRect)
            MenuIcon.SPARKLE -> drawSparkle(canvas, iconRect)
        }
        textPaint.textSize = dp(11.5f)
        textPaint.color = palette.text
        canvas.drawText(label, rect.centerX(), rect.bottom - dp(5.5f), textPaint)
    }

    private fun drawBoard(canvas: Canvas, now: Long) {
        canvas.save()
        canvas.clipRect(boardRect)
        // Every logical cell gets a dot. Besides matching the reference, this lets players line
        // up the arrowhead with distant blockers without guessing between empty areas.
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(palette.text, 48)
        for (row in 0 until engine.board.rows) {
            for (column in 0 until engine.board.columns) {
                val (x, y) = cellCenter(Cell(row, column))
                val radius = if (row % 5 == 0 && column % 5 == 0) {
                    max(dp(1.5f), cellSize * 0.07f)
                } else {
                    max(dp(1f), cellSize * 0.045f)
                }
                canvas.drawCircle(x, y, radius, paint)
            }
        }

        if (recoveringPieceId != null && now - recoveringAt >= ERROR_COLOR_DURATION) {
            recoveringPieceId = null
        }
        for (piece in engine.activePieces) {
            val shake = if (piece.id == blockedPieceId && now - blockedShakeAt < 420L) {
                sin((now - blockedShakeAt) * 0.09).toFloat() * dp(5f) * (1f - (now - blockedShakeAt) / 420f)
            } else 0f
            val hinted = piece.id == hintPieceId && now < hintUntil
            val arrowColor = when (piece.id) {
                blockedPieceId -> ColorUtils.blendARGB(
                    palette.arrow,
                    palette.red,
                    ((now - blockedAt) / ERROR_COLOR_DURATION.toFloat()).coerceIn(0f, 1f),
                )
                recoveringPieceId -> ColorUtils.blendARGB(
                    palette.red,
                    palette.arrow,
                    ((now - recoveringAt) / ERROR_COLOR_DURATION.toFloat()).coerceIn(0f, 1f),
                )
                else -> palette.arrow
            }
            drawArrow(canvas, piece, shake, 0f, hinted, 1f, arrowColor)
        }

        val iterator = flyingPieces.iterator()
        while (iterator.hasNext()) {
            val flying = iterator.next()
            val elapsed = now - flying.startedAt
            val progress = (elapsed / FLY_DURATION.toFloat()).coerceIn(0f, 1f)
            if (progress >= 1f) {
                iterator.remove()
            } else {
                drawFlyingArrow(canvas, flying.piece, interpolator.getInterpolation(progress))
            }
        }
        canvas.restore()
    }

    /**
     * Slides a flexible arrow along its own polyline and then along the final arrow direction.
     * PathMeasure extracts a moving segment from that trajectory, so each bend visibly follows
     * the preceding bend instead of translating or vanishing as one rigid shape.
     */
    private fun drawFlyingArrow(canvas: Canvas, piece: ArrowPiece, progress: Float) {
        val trajectory = Path()
        val head = cellCenter(piece.head)
        val originalLength: Float
        if (piece.cells.size == 1) {
            originalLength = cellSize * 0.34f
            trajectory.moveTo(
                head.first - piece.direction.dx * originalLength,
                head.second - piece.direction.dy * originalLength,
            )
            trajectory.lineTo(head.first, head.second)
        } else {
            trajectory.addPath(buildRoundedArrowPath(piece.cells))
            originalLength = PathMeasure(trajectory, false).length
        }
        val toBoardEdge = when (piece.direction) {
            Direction.UP -> head.second - boardRect.top
            Direction.RIGHT -> boardRect.right - head.first
            Direction.DOWN -> boardRect.bottom - head.second
            Direction.LEFT -> head.first - boardRect.left
        } + cellSize
        val extension = toBoardEdge + originalLength
        trajectory.lineTo(
            head.first + piece.direction.dx * extension,
            head.second + piece.direction.dy * extension,
        )

        val measure = PathMeasure(trajectory, false)
        val travel = originalLength + toBoardEdge
        val startDistance = travel * progress
        val movingPath = Path()
        measure.getSegment(
            startDistance.coerceAtMost(measure.length),
            (startDistance + originalLength).coerceAtMost(measure.length),
            movingPath,
            true,
        )

        val stroke = max(dp(2.6f), cellSize * 0.20f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = palette.arrow
        canvas.drawPath(movingPath, paint)

        val position = FloatArray(2)
        val tangent = FloatArray(2)
        val headDistance = (startDistance + originalLength).coerceIn(0f, max(0f, measure.length - 0.01f))
        if (measure.getPosTan(headDistance, position, tangent)) {
            val tangentLength = max(0.001f, hypot(tangent[0], tangent[1]))
            val dx = tangent[0] / tangentLength
            val dy = tangent[1] / tangentLength
            val tipX = position[0] + dx * cellSize * 0.42f
            val tipY = position[1] + dy * cellSize * 0.42f
            val baseX = position[0] - dx * cellSize * 0.13f
            val baseY = position[1] - dy * cellSize * 0.13f
            val halfWidth = cellSize * 0.30f
            val triangle = Path().apply {
                moveTo(tipX, tipY)
                lineTo(baseX - dy * halfWidth, baseY + dx * halfWidth)
                lineTo(baseX + dy * halfWidth, baseY - dx * halfWidth)
                close()
            }
            paint.style = Paint.Style.FILL
            canvas.drawPath(triangle, paint)
        }
    }

    private fun drawArrow(
        canvas: Canvas,
        piece: ArrowPiece,
        offsetX: Float,
        offsetY: Float,
        highlighted: Boolean,
        alpha: Float,
        arrowColor: Int,
    ) {
        val path = if (piece.cells.size == 1) {
            val center = cellCenter(piece.head)
            Path().apply {
                moveTo(
                center.first + offsetX - piece.direction.dx * cellSize * 0.34f,
                center.second + offsetY - piece.direction.dy * cellSize * 0.34f,
                )
                lineTo(center.first + offsetX, center.second + offsetY)
            }
        } else {
            buildRoundedArrowPath(piece.cells, offsetX, offsetY)
        }
        val stroke = max(dp(2.6f), cellSize * 0.20f)
        if (highlighted) {
            val pulse = (0.5f + 0.5f * sin(SystemClock.uptimeMillis() * 0.012).toFloat())
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = stroke + dp(8f) + pulse * dp(3f)
            paint.color = ColorUtils.setAlphaComponent(palette.hint, 90)
            canvas.drawPath(path, paint)
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.color = ColorUtils.setAlphaComponent(if (highlighted) palette.hint else arrowColor, (255 * alpha).toInt())
        canvas.drawPath(path, paint)

        val head = cellCenter(piece.head)
        val tipX = head.first + offsetX + piece.direction.dx * cellSize * 0.42f
        val tipY = head.second + offsetY + piece.direction.dy * cellSize * 0.42f
        val baseX = head.first + offsetX - piece.direction.dx * cellSize * 0.13f
        val baseY = head.second + offsetY - piece.direction.dy * cellSize * 0.13f
        val halfWidth = cellSize * 0.30f
        val triangle = Path().apply {
            moveTo(tipX, tipY)
            lineTo(baseX - piece.direction.dy * halfWidth, baseY + piece.direction.dx * halfWidth)
            lineTo(baseX + piece.direction.dy * halfWidth, baseY - piece.direction.dx * halfWidth)
            close()
        }
        paint.style = Paint.Style.FILL
        canvas.drawPath(triangle, paint)
    }

    /** Rounds grid corners so long turns read as deliberate loops instead of pixel-like zigzags. */
    private fun buildRoundedArrowPath(
        cells: List<Cell>,
        offsetX: Float = 0f,
        offsetY: Float = 0f,
    ): Path {
        val points = cells.map { cell ->
            val center = cellCenter(cell)
            center.first + offsetX to center.second + offsetY
        }
        return Path().apply {
            moveTo(points.first().first, points.first().second)
            for (index in 1 until points.lastIndex) {
                val previous = points[index - 1]
                val corner = points[index]
                val next = points[index + 1]
                val incomingLength = hypot(corner.first - previous.first, corner.second - previous.second)
                val outgoingLength = hypot(next.first - corner.first, next.second - corner.second)
                val radius = min(cellSize * 0.42f, min(incomingLength, outgoingLength) * 0.44f)
                val entryX = corner.first - (corner.first - previous.first) / incomingLength * radius
                val entryY = corner.second - (corner.second - previous.second) / incomingLength * radius
                val exitX = corner.first + (next.first - corner.first) / outgoingLength * radius
                val exitY = corner.second + (next.second - corner.second) / outgoingLength * radius
                lineTo(entryX, entryY)
                quadTo(corner.first, corner.second, exitX, exitY)
            }
            lineTo(points.last().first, points.last().second)
        }
    }

    private fun drawFooter(canvas: Canvas) {
        val footerTop = height - footerHeight
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f,
            footerTop,
            0f,
            height.toFloat(),
            ColorUtils.blendARGB(palette.chrome, Color.WHITE, 0.48f),
            palette.chrome,
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, footerTop, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        paint.color = ColorUtils.setAlphaComponent(palette.accent, 22)
        canvas.drawRect(0f, footerTop, width.toFloat(), footerTop + dp(1f), paint)

        val usableBottom = height - systemBottomInset
        val footerCenterY = (footerTop + usableBottom) / 2f
        val radius = min(dp(29f), (usableBottom - footerTop) * 0.42f)
        autoRect.set(dp(13f), footerCenterY - radius, dp(13f) + radius * 2, footerCenterY + radius)
        hintRect.set(width - dp(16f) - radius * 2, autoRect.top, width - dp(16f), autoRect.bottom)
        drawFooterButton(canvas, autoRect, "自动", assistCredits, false)
        drawFooterButton(canvas, hintRect, "提示", assistCredits, true)

        val sliderLeft = autoRect.right + dp(20f)
        val sliderRight = hintRect.left - dp(20f)
        val sliderY = footerCenterY - dp(2f)
        sliderRect.set(sliderLeft, sliderY - dp(20f), sliderRight, sliderY + dp(20f))
        val sliderCard = RectF(sliderLeft - dp(10f), sliderY - dp(19f), sliderRight + dp(10f), sliderY + dp(25f))
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 150)
        canvas.drawRoundRect(sliderCard, dp(18f), dp(18f), paint)
        paint.color = ColorUtils.setAlphaComponent(palette.text, 45)
        canvas.drawRoundRect(sliderLeft, sliderY - dp(3.5f), sliderRight, sliderY + dp(3.5f), dp(4f), dp(4f), paint)
        val ratio = ((zoom - minimumZoom) / (MAX_ZOOM - minimumZoom)).coerceIn(0f, 1f)
        val thumbX = sliderLeft + ratio * (sliderRight - sliderLeft)
        paint.color = palette.accent
        canvas.drawRoundRect(sliderLeft, sliderY - dp(3.5f), thumbX, sliderY + dp(3.5f), dp(4f), dp(4f), paint)
        paint.color = ColorUtils.setAlphaComponent(Color.BLACK, 24)
        canvas.drawCircle(thumbX, sliderY + dp(2f), dp(10.5f), paint)
        paint.color = Color.WHITE
        canvas.drawCircle(thumbX, sliderY, dp(10.5f), paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(3f)
        paint.color = palette.accent
        canvas.drawCircle(thumbX, sliderY, dp(10.5f), paint)
        paint.style = Paint.Style.FILL
        textPaint.color = palette.accent
        textPaint.textSize = dp(17f)
        canvas.drawText("−", sliderLeft - dp(5f), sliderY + dp(6f), textPaint)
        canvas.drawText("+", sliderRight + dp(5f), sliderY + dp(6f), textPaint)
        textPaint.textSize = dp(9.5f)
        textPaint.color = palette.textSoft
        canvas.drawText(
            "金币 $coinBalance  ·  缩放 ${(zoom * 100f).toInt()}%",
            (sliderLeft + sliderRight) / 2f,
            sliderY + dp(20f),
            textPaint,
        )
    }

    private fun drawFooterButton(canvas: Canvas, rect: RectF, label: String, count: Int, hint: Boolean) {
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(palette.text, 28)
        canvas.drawRoundRect(rect.left, rect.top + dp(3f), rect.right, rect.bottom + dp(3f), dp(18f), dp(18f), paint)
        paint.color = if (hint) palette.yellow else palette.blue
        canvas.drawRoundRect(rect, dp(18f), dp(18f), paint)
        if (hint) drawBulb(canvas, rect.centerX(), rect.top + rect.height() * 0.38f)
        else drawMagic(canvas, rect.centerX(), rect.top + rect.height() * 0.38f)
        textPaint.color = Color.WHITE
        textPaint.textSize = dp(11.5f)
        canvas.drawText(label, rect.centerX(), rect.bottom - dp(5.5f), textPaint)
        paint.color = palette.red
        canvas.drawCircle(rect.right - dp(3f), rect.top + dp(4f), dp(9f), paint)
        textPaint.textSize = dp(9.5f)
        textPaint.color = Color.WHITE
        canvas.drawText(count.toString(), rect.right - dp(3f), rect.top + dp(7.5f), textPaint)
    }

    private fun drawParticles(canvas: Canvas, now: Long) {
        val iterator = particles.iterator()
        while (iterator.hasNext()) {
            val particle = iterator.next()
            val age = (now - particle.startedAt) / 700f
            if (age >= 1f) {
                iterator.remove()
                continue
            }
            val x = particle.x + particle.vx * age
            val y = particle.y + particle.vy * age + dp(46f) * age * age
            paint.style = Paint.Style.FILL
            paint.color = ColorUtils.setAlphaComponent(particle.color, (220 * (1f - age)).toInt())
            canvas.drawCircle(x, y, dp(3f) * (1f - age * 0.4f), paint)
        }
    }

    private fun drawPauseOverlay(canvas: Canvas) {
        drawDim(canvas)
        val card = overlayCard(canvas, dp(270f), dp(255f))
        drawRoundIcon(canvas, card.centerX(), card.top + dp(55f), "Ⅱ", palette.blue)
        drawOverlayTitle(canvas, "游戏已暂停", card.top + dp(112f))
        drawOverlaySubtitle(canvas, "休息一下，进度已经保存", card.top + dp(141f))
        primaryOverlayRect.set(card.left + dp(26f), card.top + dp(166f), card.right - dp(26f), card.top + dp(211f))
        secondaryOverlayRect.set(card.left + dp(26f), card.top + dp(218f), card.right - dp(26f), card.top + dp(246f))
        drawPrimaryButton(canvas, primaryOverlayRect, "继续游戏")
        drawTextButton(canvas, secondaryOverlayRect, "返回大厅")
    }

    private fun drawGameOverOverlay(canvas: Canvas) {
        drawDim(canvas)
        val card = overlayCard(canvas, dp(280f), dp(278f))
        drawRoundIcon(canvas, card.centerX(), card.top + dp(57f), "!", palette.red)
        drawOverlayTitle(canvas, if (timedOut) "时间到" else "差一点就成功", card.top + dp(116f))
        drawOverlaySubtitle(
            canvas,
            if (timedOut) "本关限时 5 分 30 秒，再试一次吧" else "生命用完了，再试一次吧",
            card.top + dp(146f),
        )
        primaryOverlayRect.set(card.left + dp(26f), card.top + dp(174f), card.right - dp(26f), card.top + dp(220f))
        secondaryOverlayRect.set(card.left + dp(26f), card.top + dp(229f), card.right - dp(26f), card.top + dp(261f))
        drawPrimaryButton(canvas, primaryOverlayRect, "重新挑战")
        drawTextButton(canvas, secondaryOverlayRect, "查看可用关卡")
    }

    private fun drawCompleteOverlay(canvas: Canvas, now: Long) {
        drawDim(canvas)
        val celebrationAge = (now - completedAt).coerceAtLeast(0L)
        drawSettlementConfetti(canvas, celebrationAge)
        val card = overlayCard(canvas, dp(296f), dp(342f))

        textPaint.color = palette.accent
        textPaint.textSize = dp(12f)
        canvas.drawText("本局评价", card.centerX(), card.top + dp(34f), textPaint)
        drawOverlayTitle(canvas, "闯关成功！", card.top + dp(67f))
        drawSettlementStars(canvas, card.centerX(), card.top + dp(111f), celebrationAge)

        val ratingText = when (lastStarRating) {
            3 -> "完美通关 · 无提示无失误"
            2 -> "表现不错 · 再快一点可获三星"
            else -> "成功突围 · 下次挑战更高评价"
        }
        drawOverlaySubtitle(canvas, ratingText, card.top + dp(151f))
        drawOverlaySubtitle(canvas, "用时 ${elapsedTimeText()} · 剩余 ${engine.hearts} 颗生命", card.top + dp(177f))
        textPaint.color = palette.accent
        textPaint.textSize = dp(14f)
        canvas.drawText(
            "金币 +$lastCoinReward${if (!usedHint) " · 无提示加成" else ""}",
            card.centerX(),
            card.top + dp(207f),
            textPaint,
        )
        primaryOverlayRect.set(card.left + dp(24f), card.top + dp(236f), card.right - dp(24f), card.top + dp(285f))
        secondaryOverlayRect.set(card.left + dp(24f), card.top + dp(296f), card.right - dp(24f), card.top + dp(329f))
        drawPrimaryButton(canvas, primaryOverlayRect, "下一关")
        drawTextButton(canvas, secondaryOverlayRect, "再玩一次")
    }

    private fun drawSettlementStars(canvas: Canvas, centerX: Float, centerY: Float, age: Long) {
        val revealCount = when {
            age < STAR_REVEAL_DELAY -> 0
            else -> (1 + ((age - STAR_REVEAL_DELAY) / STAR_REVEAL_INTERVAL).toInt())
                .coerceAtMost(lastStarRating)
        }
        while (celebrationSoundStage < revealCount) {
            celebrationSoundStage++
            listener?.onEffect(
                when (celebrationSoundStage) {
                    1 -> Effect.STAR_ONE
                    2 -> Effect.STAR_TWO
                    else -> Effect.STAR_THREE
                },
            )
        }

        textPaint.textSize = dp(42f)
        for (index in 0 until 3) {
            val x = centerX + (index - 1) * dp(63f)
            textPaint.color = ColorUtils.setAlphaComponent(palette.textSoft, 48)
            canvas.drawText("★", x, centerY + dp(14f), textPaint)
            if (index >= lastStarRating) continue
            val start = STAR_REVEAL_DELAY + index * STAR_REVEAL_INTERVAL
            if (age < start) continue
            val progress = ((age - start) / STAR_POP_DURATION.toFloat()).coerceIn(0f, 1f)
            val scale = progress + sin(progress * Math.PI).toFloat() * 0.34f
            canvas.save()
            canvas.scale(scale, scale, x, centerY)
            textPaint.color = palette.yellow
            textPaint.setShadowLayer(dp(5f), 0f, dp(3f), ColorUtils.setAlphaComponent(palette.yellow, 90))
            canvas.drawText("★", x, centerY + dp(14f), textPaint)
            textPaint.clearShadowLayer()
            canvas.restore()
        }
    }

    private fun drawSettlementConfetti(canvas: Canvas, age: Long) {
        val progress = (age / CELEBRATION_DURATION.toFloat()).coerceIn(0f, 1f)
        if (progress >= 1f) return
        val colors = intArrayOf(palette.yellow, palette.mint, palette.blue, palette.accent, palette.red)
        val originX = width / 2f
        val originY = height / 2f - dp(105f)
        for (index in 0 until 28) {
            val angle = (index * 2.39996 + 0.35).toFloat()
            val speed = dp(62f + (index % 7) * 9f)
            val x = originX + cos(angle) * speed * progress
            val y = originY + sin(angle) * speed * progress + dp(72f) * progress * progress
            paint.style = Paint.Style.FILL
            paint.color = ColorUtils.setAlphaComponent(
                colors[index % colors.size],
                (230 * (1f - progress)).toInt(),
            )
            canvas.save()
            canvas.rotate(index * 31f + progress * 190f, x, y)
            canvas.drawRoundRect(
                x - dp(2.3f),
                y - dp(5.5f),
                x + dp(2.3f),
                y + dp(5.5f),
                dp(2f),
                dp(2f),
                paint,
            )
            canvas.restore()
        }
    }

    private fun drawDim(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(Color.rgb(23, 27, 54), 145)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
    }

    private fun overlayCard(canvas: Canvas, cardWidth: Float, cardHeight: Float): RectF {
        val rect = RectF(
            width / 2f - cardWidth / 2f,
            height / 2f - cardHeight / 2f,
            width / 2f + cardWidth / 2f,
            height / 2f + cardHeight / 2f,
        )
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(Color.BLACK, 38)
        canvas.drawRoundRect(rect.left, rect.top + dp(7f), rect.right, rect.bottom + dp(7f), dp(27f), dp(27f), paint)
        paint.color = palette.card
        canvas.drawRoundRect(rect, dp(27f), dp(27f), paint)
        return rect
    }

    private fun drawRoundIcon(canvas: Canvas, x: Float, y: Float, label: String, color: Int, scale: Float = 1f) {
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(color, 42)
        canvas.drawCircle(x, y, dp(38f) * scale, paint)
        paint.color = color
        canvas.drawCircle(x, y, dp(29f) * scale, paint)
        textPaint.textSize = dp(if (label == "★") 31f else 25f) * scale
        textPaint.color = Color.WHITE
        canvas.drawText(label, x, y + dp(9f) * scale, textPaint)
    }

    private fun drawOverlayTitle(canvas: Canvas, title: String, baseline: Float) {
        textPaint.color = palette.text
        textPaint.textSize = dp(23f)
        canvas.drawText(title, width / 2f, baseline, textPaint)
    }

    private fun drawOverlaySubtitle(canvas: Canvas, subtitle: String, baseline: Float) {
        textPaint.color = palette.textSoft
        textPaint.textSize = dp(13f)
        textPaint.typeface = android.graphics.Typeface.create("sans", android.graphics.Typeface.NORMAL)
        canvas.drawText(subtitle, width / 2f, baseline, textPaint)
        textPaint.typeface = android.graphics.Typeface.create("sans", android.graphics.Typeface.BOLD)
    }

    private fun drawPrimaryButton(canvas: Canvas, rect: RectF, label: String) {
        paint.style = Paint.Style.FILL
        paint.color = palette.accentDark
        canvas.drawRoundRect(rect.left, rect.top + dp(3f), rect.right, rect.bottom + dp(3f), dp(16f), dp(16f), paint)
        paint.color = palette.accent
        canvas.drawRoundRect(rect, dp(16f), dp(16f), paint)
        textPaint.color = Color.WHITE
        textPaint.textSize = dp(16f)
        canvas.drawText(label, rect.centerX(), rect.centerY() + dp(6f), textPaint)
    }

    private fun drawTextButton(canvas: Canvas, rect: RectF, label: String) {
        textPaint.color = palette.textSoft
        textPaint.textSize = dp(14f)
        canvas.drawText(label, rect.centerX(), rect.centerY() + dp(5f), textPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = event.x
                touchDownY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                gestureMoved = false
                draggingSlider = sliderRect.contains(event.x, event.y)
                panningBoard = !draggingSlider && boardRect.contains(event.x, event.y)
                if (draggingSlider) updateZoomFromTouch(event.x)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                if (event.pointerCount >= 2) {
                    gestureMoved = true
                    pinchStartDistance = pointerDistance(event)
                    pinchStartZoom = zoom
                    panningBoard = false
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2 && pinchStartDistance > 0f) {
                    gestureMoved = true
                    zoom = (pinchStartZoom * pointerDistance(event) / pinchStartDistance).coerceIn(minimumZoom, MAX_ZOOM)
                    invalidate()
                } else if (draggingSlider) updateZoomFromTouch(event.x)
                else if (panningBoard && hypot(event.x - touchDownX, event.y - touchDownY) > dp(8f)) {
                    gestureMoved = true
                    boardOffsetX += event.x - lastTouchX
                    boardOffsetY += event.y - lastTouchY
                    invalidate()
                }
                lastTouchX = event.x
                lastTouchY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                val moved = gestureMoved || hypot(event.x - touchDownX, event.y - touchDownY) > dp(12f)
                if (!moved && !draggingSlider) handleTap(event.x, event.y)
                draggingSlider = false
                panningBoard = false
                gestureMoved = false
                pinchStartDistance = 0f
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                draggingSlider = false
                panningBoard = false
                gestureMoved = false
                pinchStartDistance = 0f
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun handleTap(x: Float, y: Float) {
        listener?.onEffect(Effect.TAP)
        if (completionVisible) {
            when {
                primaryOverlayRect.contains(x, y) -> listener?.let {
                    it.onEffect(Effect.BUTTON)
                    loadLevel(engine.board.number + 1)
                }
                secondaryOverlayRect.contains(x, y) -> restartLevel()
            }
            return
        }
        if (engine.isGameOver || timedOut) {
            when {
                primaryOverlayRect.contains(x, y) -> restartLevel()
                secondaryOverlayRect.contains(x, y) -> listener?.onLevelPickerRequested()
            }
            return
        }
        if (paused) {
            when {
                primaryOverlayRect.contains(x, y) -> {
                    paused = false
                    resumeClock()
                    notifyRunChanged()
                    invalidate()
                }
                secondaryOverlayRect.contains(x, y) -> listener?.onHomeRequested()
            }
            return
        }
        when {
            settingsRect.contains(x, y) -> listener?.onSettingsRequested()
            feedbackRect.contains(x, y) -> listener?.onFeedbackRequested()
            themeRect.contains(x, y) -> listener?.onThemeRequested()
            levelRect.contains(x, y) -> listener?.onLevelPickerRequested()
            pauseRect.contains(x, y) -> showPause()
            restartRect.contains(x, y) -> restartLevel()
            autoRect.contains(x, y) -> useBooster()
            hintRect.contains(x, y) -> useHint()
            boardRect.contains(x, y) -> findHitPiece(x, y)?.let(::tapPiece)
        }
    }

    private fun tapPiece(pieceId: Int) {
        val piece = engine.piece(pieceId) ?: return
        val now = SystemClock.uptimeMillis()
        if (blockedPieceId != null && blockedPieceId != pieceId) {
            recoveringPieceId = blockedPieceId
            recoveringAt = now
            blockedPieceId = null
        }
        when (val result = engine.tap(pieceId)) {
            MoveResult.REMOVED, MoveResult.COMPLETED -> {
                if (result == MoveResult.COMPLETED) freezeClock(now)
                flyingPieces += FlyingPiece(piece, now)
                addParticles(piece)
                hintPieceId = null
                listener?.onEffect(if (result == MoveResult.COMPLETED) Effect.COMPLETE else Effect.FLY)
                notifyRunChanged(now)
                announceForAccessibility("箭头已移除，剩余 ${engine.remainingCount} 个")
                if (result == MoveResult.COMPLETED) {
                    completedAt = now + FLY_DURATION
                    val stats = CompletionStats(engine.hearts, elapsedMs(now), usedHint)
                    lastCoinReward = RewardCalculator.coins(stats)
                    lastStarRating = RewardCalculator.stars(stats)
                    celebrationSoundStage = 0
                    listener?.onLevelCompleted(engine.board.number, lastCoinReward, lastStarRating)
                    announceForAccessibility("闯关成功，获得 $lastStarRating 颗星和 $lastCoinReward 枚金币")
                }
            }
            MoveResult.BLOCKED, MoveResult.GAME_OVER -> {
                val wasAlreadyRed = blockedPieceId == pieceId
                blockedPieceId = pieceId
                if (!wasAlreadyRed) blockedAt = now
                blockedShakeAt = now
                if (recoveringPieceId == pieceId) recoveringPieceId = null
                heartPulseAt = now
                if (result == MoveResult.GAME_OVER) freezeClock(now)
                listener?.onEffect(Effect.BLOCKED)
                notifyRunChanged(now)
                announceForAccessibility("这个方向有阻挡，还剩 ${engine.hearts} 颗生命")
            }
            MoveResult.IGNORED -> Unit
        }
        invalidate()
    }

    private fun useHint() {
        val id = engine.hint()
        if (id == null) {
            announceForAccessibility("当前没有可提示的箭头")
            return
        }
        if (assistCredits <= 0 || listener?.onConsumeHint() != true) {
            announceForAccessibility("辅助次数不足，可前往商店购买")
            return
        }
        assistCredits--
        usedHint = true
        hintPieceId = id
        hintUntil = SystemClock.uptimeMillis() + 1_800L
        notifyRunChanged()
        announceForAccessibility("已高亮一个可以移除的箭头")
        invalidate()
    }

    private fun useBooster() {
        if (assistCredits <= 0 || listener?.onConsumeBooster() != true) {
            announceForAccessibility("辅助次数不足，可前往商店购买")
            return
        }
        val pieceAndResult = engine.autoClear() ?: return
        val now = SystemClock.uptimeMillis()
        assistCredits--
        val piece = engine.board.pieces.first { it.id == pieceAndResult.first }
        if (pieceAndResult.second == MoveResult.COMPLETED) freezeClock(now)
        flyingPieces += FlyingPiece(piece, now)
        addParticles(piece)
        listener?.onEffect(
            if (pieceAndResult.second == MoveResult.COMPLETED) Effect.COMPLETE else Effect.FLY,
        )
        notifyRunChanged(now)
        if (pieceAndResult.second == MoveResult.COMPLETED) {
            completedAt = now + FLY_DURATION
            val stats = CompletionStats(engine.hearts, elapsedMs(now), usedHint)
            lastCoinReward = RewardCalculator.coins(stats)
            lastStarRating = RewardCalculator.stars(stats)
            celebrationSoundStage = 0
            listener?.onLevelCompleted(engine.board.number, lastCoinReward, lastStarRating)
            announceForAccessibility("闯关成功，获得 $lastStarRating 颗星和 $lastCoinReward 枚金币")
        }
        invalidate()
    }

    private fun findHitPiece(x: Float, y: Float): Int? {
        var bestId: Int? = null
        var bestDistance = Float.MAX_VALUE
        for (piece in engine.activePieces.asReversed()) {
            val head = cellCenter(piece.head)
            val headDistance = hypot(x - head.first, y - head.second)
            if (headDistance < bestDistance) {
                bestDistance = headDistance
                bestId = piece.id
            }
            for (index in 0 until piece.cells.lastIndex) {
                val start = cellCenter(piece.cells[index])
                val end = cellCenter(piece.cells[index + 1])
                val distance = distanceToSegment(x, y, start.first, start.second, end.first, end.second)
                if (distance < bestDistance) {
                    bestDistance = distance
                    bestId = piece.id
                }
            }
        }
        return bestId?.takeIf { bestDistance <= max(dp(7f), cellSize * 0.42f) }
    }

    private fun addParticles(piece: ArrowPiece) {
        val center = cellCenter(piece.head)
        val now = SystemClock.uptimeMillis()
        repeat(8) { index ->
            val angle = index * Math.PI * 2.0 / 8.0
            particles += Particle(
                center.first,
                center.second,
                (kotlin.math.cos(angle) * dp(38f)).toFloat(),
                (kotlin.math.sin(angle) * dp(38f) - dp(22f)).toFloat(),
                now,
                if (index % 2 == 0) palette.accent else palette.yellow,
            )
        }
    }

    private fun updateZoomFromTouch(x: Float) {
        val ratio = ((x - sliderRect.left) / sliderRect.width()).coerceIn(0f, 1f)
        zoom = minimumZoom + ratio * (MAX_ZOOM - minimumZoom)
        invalidate()
    }

    private fun cellCenter(cell: Cell): Pair<Float, Float> =
        Pair(boardLeft + cell.col * cellSize, boardTop + cell.row * cellSize)

    private fun pointerDistance(event: MotionEvent): Float =
        hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))

    private fun distanceToSegment(
        px: Float,
        py: Float,
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
    ): Float {
        val dx = x2 - x1
        val dy = y2 - y1
        if (dx == 0f && dy == 0f) return hypot(px - x1, py - y1)
        val t = (((px - x1) * dx + (py - y1) * dy) / (dx * dx + dy * dy)).coerceIn(0f, 1f)
        return hypot(px - (x1 + t * dx), py - (y1 + t * dy))
    }

    private fun drawHeart(canvas: Canvas, x: Float, y: Float, radius: Float, filled: Boolean) {
        val path = Path().apply {
            moveTo(x, y + radius * 0.9f)
            cubicTo(x - radius * 1.7f, y - radius * 0.1f, x - radius * 0.8f, y - radius * 1.25f, x, y - radius * 0.48f)
            cubicTo(x + radius * 0.8f, y - radius * 1.25f, x + radius * 1.7f, y - radius * 0.1f, x, y + radius * 0.9f)
            close()
        }
        paint.style = Paint.Style.FILL
        paint.color = if (filled) palette.red else ColorUtils.setAlphaComponent(palette.text, 35)
        canvas.drawPath(path, paint)
        if (filled) {
            paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 95)
            canvas.drawCircle(x - radius * 0.45f, y - radius * 0.44f, radius * 0.18f, paint)
        }
    }

    private fun drawGear(canvas: Canvas, x: Float, y: Float, radius: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(4.5f)
        canvas.drawCircle(x, y, radius * 0.68f, paint)
        repeat(8) { index ->
            val angle = index * Math.PI / 4.0
            canvas.drawLine(
                x + (kotlin.math.cos(angle) * radius * 0.8).toFloat(),
                y + (kotlin.math.sin(angle) * radius * 0.8).toFloat(),
                x + (kotlin.math.cos(angle) * radius * 1.18).toFloat(),
                y + (kotlin.math.sin(angle) * radius * 1.18).toFloat(),
                paint,
            )
        }
        paint.style = Paint.Style.FILL
        canvas.drawCircle(x, y, radius * 0.24f, paint)
    }

    private fun drawChat(canvas: Canvas, rect: RectF) {
        paint.color = Color.WHITE
        repeat(3) { index -> canvas.drawCircle(rect.centerX() + (index - 1) * dp(9f), rect.centerY() - dp(2f), dp(3f), paint) }
        val tail = Path().apply {
            moveTo(rect.centerX() - dp(4f), rect.centerY() + dp(8f))
            lineTo(rect.centerX(), rect.centerY() + dp(16f))
            lineTo(rect.centerX() + dp(5f), rect.centerY() + dp(8f))
            close()
        }
        canvas.drawPath(tail, paint)
    }

    private fun drawSparkle(canvas: Canvas, rect: RectF) {
        paint.color = Color.WHITE
        val x = rect.centerX()
        val y = rect.centerY()
        val path = Path().apply {
            moveTo(x, y - dp(14f)); lineTo(x + dp(4f), y - dp(4f)); lineTo(x + dp(13f), y)
            lineTo(x + dp(4f), y + dp(4f)); lineTo(x, y + dp(14f)); lineTo(x - dp(4f), y + dp(4f))
            lineTo(x - dp(13f), y); lineTo(x - dp(4f), y - dp(4f)); close()
        }
        canvas.drawPath(path, paint)
        paint.color = palette.yellow
        canvas.drawCircle(x + dp(12f), y - dp(11f), dp(3f), paint)
    }

    private fun drawRestartIcon(canvas: Canvas, x: Float, y: Float, radius: Float, color: Int) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(3f)
        paint.color = color
        val oval = RectF(x - radius, y - radius, x + radius, y + radius)
        canvas.drawArc(oval, -45f, 285f, false, paint)
        paint.style = Paint.Style.FILL
        val arrow = Path().apply {
            moveTo(x - radius - dp(1f), y - radius * 0.2f)
            lineTo(x - radius - dp(5f), y - radius * 0.9f)
            lineTo(x - radius + dp(4f), y - radius * 0.9f)
            close()
        }
        canvas.drawPath(arrow, paint)
    }

    private fun drawBulb(canvas: Canvas, x: Float, y: Float) {
        paint.color = Color.WHITE
        canvas.drawCircle(x, y - dp(3f), dp(10f), paint)
        paint.strokeWidth = dp(4f)
        canvas.drawLine(x - dp(5f), y + dp(9f), x + dp(5f), y + dp(9f), paint)
        canvas.drawLine(x - dp(3f), y + dp(14f), x + dp(3f), y + dp(14f), paint)
    }

    private fun drawMagic(canvas: Canvas, x: Float, y: Float) {
        paint.color = Color.WHITE
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(4f)
        canvas.drawLine(x - dp(9f), y + dp(9f), x + dp(9f), y - dp(9f), paint)
        paint.style = Paint.Style.FILL
        repeat(4) { index ->
            val dx = if (index % 2 == 0) -dp(12f) else dp(12f)
            val dy = if (index < 2) -dp(11f) else dp(8f)
            canvas.drawCircle(x + dx, y + dy, dp(2.5f), paint)
        }
    }

    private fun dp(value: Float) = value * density

    private data class FlyingPiece(val piece: ArrowPiece, val startedAt: Long)
    private data class Particle(
        val x: Float,
        val y: Float,
        val vx: Float,
        val vy: Float,
        val startedAt: Long,
        val color: Int,
    )

    private enum class MenuIcon { GEAR, CHAT, SPARKLE }

    data class Palette(
        val chrome: Int,
        val boardBackground: Int,
        val card: Int,
        val text: Int,
        val textSoft: Int,
        val arrow: Int,
        val accent: Int,
        val accentDark: Int,
        val hint: Int,
        val mint: Int,
        val yellow: Int,
        val blue: Int,
        val red: Int,
    )

    object Palettes {
        val ALL = listOf(
            Palette(
                Color.rgb(231, 232, 255), Color.rgb(253, 253, 255), Color.WHITE,
                Color.rgb(43, 40, 75), Color.rgb(104, 104, 135), Color.rgb(39, 35, 73),
                Color.rgb(108, 96, 217), Color.rgb(82, 72, 178), Color.rgb(66, 190, 236),
                Color.rgb(87, 207, 148), Color.rgb(248, 190, 57), Color.rgb(88, 126, 232), Color.rgb(239, 83, 91),
            ),
            Palette(
                Color.rgb(224, 246, 241), Color.rgb(250, 255, 253), Color.WHITE,
                Color.rgb(25, 66, 62), Color.rgb(76, 116, 109), Color.rgb(31, 83, 76),
                Color.rgb(34, 171, 143), Color.rgb(24, 132, 111), Color.rgb(252, 161, 75),
                Color.rgb(78, 199, 154), Color.rgb(250, 190, 54), Color.rgb(71, 154, 224), Color.rgb(239, 91, 95),
            ),
            Palette(
                Color.rgb(255, 237, 226), Color.rgb(255, 252, 249), Color.WHITE,
                Color.rgb(82, 49, 46), Color.rgb(136, 92, 84), Color.rgb(91, 53, 49),
                Color.rgb(238, 111, 80), Color.rgb(193, 80, 57), Color.rgb(127, 92, 225),
                Color.rgb(86, 196, 145), Color.rgb(248, 184, 49), Color.rgb(91, 135, 227), Color.rgb(234, 73, 84),
            ),
            Palette(
                Color.rgb(229, 236, 251), Color.rgb(247, 250, 255), Color.WHITE,
                Color.rgb(27, 44, 73), Color.rgb(83, 103, 135), Color.rgb(29, 48, 82),
                Color.rgb(55, 111, 202), Color.rgb(39, 83, 161), Color.rgb(47, 196, 210),
                Color.rgb(69, 190, 142), Color.rgb(247, 185, 53), Color.rgb(64, 128, 221), Color.rgb(235, 76, 89),
            ),
        )
    }

    companion object {
        private const val MIN_ZOOM_FLOOR = 0.96f
        private const val MAX_ZOOM = 4f
        private const val FLY_DURATION = 650L
        private const val ERROR_COLOR_DURATION = 360L
        private const val CLOCK_REFRESH_MS = 250L
        private const val AUTO_SAVE_INTERVAL_MS = 5_000L
        private const val STAR_REVEAL_DELAY = 120L
        private const val STAR_REVEAL_INTERVAL = 240L
        private const val STAR_POP_DURATION = 360L
        private const val CELEBRATION_DURATION = 1_450L
    }
}
