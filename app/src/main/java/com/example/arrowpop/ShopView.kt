package com.example.arrowpop

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.hypot
import kotlin.math.min

class ShopView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : View(context, attrs) {

    interface Listener {
        fun onBackFromShop()
        fun onBuySmartPotion()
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
    private val buyRect = RectF()

    private var palette = ArrowGameView.Palettes.ALL.first()
    private var coins = 0
    private var assists = 0
    private var stars = 0
    private var topInset = 0f
    private var bottomInset = 0f
    private var downX = 0f
    private var downY = 0f

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "聪明药水杂货铺"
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

    fun setState(coins: Int, assists: Int, stars: Int) {
        this.coins = coins.coerceAtLeast(0)
        this.assists = assists.coerceAtLeast(0)
        this.stars = stars.coerceAtLeast(0)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        drawShopBackground(canvas)
        drawHeader(canvas)
        drawProduct(canvas)
        drawStarReserve(canvas)
    }

    private fun drawShopBackground(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(
            0f,
            0f,
            0f,
            height.toFloat(),
            Color.rgb(255, 244, 218),
            Color.rgb(238, 214, 177),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null

        // Wooden wall panels and shelves make the page read as a small neighbourhood shop.
        paint.color = ColorUtils.setAlphaComponent(Color.rgb(157, 104, 67), 24)
        val panelWidth = dp(42f)
        var panelX = 0f
        while (panelX < width) {
            canvas.drawRect(panelX, topInset + dp(80f), panelX + dp(1f), height.toFloat(), paint)
            panelX += panelWidth
        }
        drawShelf(canvas, topInset + dp(205f))
        drawShelf(canvas, topInset + dp(365f))
        drawShelfJars(canvas, topInset + dp(177f), 0)
        drawShelfJars(canvas, topInset + dp(337f), 1)

        val counterTop = height - bottomInset - dp(86f)
        paint.color = Color.rgb(139, 84, 48)
        canvas.drawRect(0f, counterTop, width.toFloat(), height.toFloat(), paint)
        paint.color = Color.rgb(179, 112, 61)
        canvas.drawRect(0f, counterTop, width.toFloat(), counterTop + dp(13f), paint)
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 34)
        canvas.drawRect(0f, counterTop + dp(16f), width.toFloat(), counterTop + dp(19f), paint)
    }

    private fun drawShelf(canvas: Canvas, y: Float) {
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(Color.BLACK, 28)
        canvas.drawRoundRect(dp(19f), y + dp(7f), width - dp(19f), y + dp(18f), dp(4f), dp(4f), paint)
        paint.color = Color.rgb(160, 99, 54)
        canvas.drawRoundRect(dp(15f), y, width - dp(15f), y + dp(12f), dp(4f), dp(4f), paint)
    }

    private fun drawShelfJars(canvas: Canvas, baseline: Float, row: Int) {
        val colors = intArrayOf(
            Color.rgb(112, 190, 161),
            Color.rgb(237, 176, 73),
            Color.rgb(140, 132, 217),
            Color.rgb(221, 117, 108),
            Color.rgb(90, 166, 214),
        )
        for (index in 0 until 6) {
            val x = dp(34f) + index * (width - dp(68f)) / 5f
            val jarWidth = dp(18f + (index + row) % 3 * 3f)
            val jarHeight = dp(27f + (index * 2 + row) % 3 * 5f)
            paint.color = ColorUtils.setAlphaComponent(colors[(index + row) % colors.size], 82)
            canvas.drawRoundRect(
                x - jarWidth / 2f,
                baseline - jarHeight,
                x + jarWidth / 2f,
                baseline,
                dp(5f),
                dp(5f),
                paint,
            )
            paint.color = Color.rgb(105, 78, 57)
            canvas.drawRoundRect(
                x - jarWidth * 0.38f,
                baseline - jarHeight - dp(4f),
                x + jarWidth * 0.38f,
                baseline - jarHeight + dp(2f),
                dp(2f),
                dp(2f),
                paint,
            )
        }
    }

    private fun drawHeader(canvas: Canvas) {
        val awningTop = topInset + dp(6f)
        val awningBottom = topInset + dp(77f)
        paint.style = Paint.Style.FILL
        paint.color = Color.rgb(255, 252, 240)
        canvas.drawRect(0f, awningTop, width.toFloat(), awningBottom, paint)
        val stripeWidth = maxOf(dp(42f), width / 8f)
        var x = 0f
        var stripe = 0
        while (x < width) {
            paint.color = if (stripe % 2 == 0) palette.accent else Color.rgb(255, 250, 231)
            val path = Path().apply {
                moveTo(x, awningTop)
                lineTo(min(width.toFloat(), x + stripeWidth), awningTop)
                lineTo(min(width.toFloat(), x + stripeWidth - dp(11f)), awningBottom)
                lineTo(x - dp(11f), awningBottom)
                close()
            }
            canvas.drawPath(path, paint)
            x += stripeWidth
            stripe++
        }
        paint.color = ColorUtils.setAlphaComponent(Color.BLACK, 28)
        canvas.drawRect(0f, awningBottom, width.toFloat(), awningBottom + dp(5f), paint)

        backRect.set(dp(15f), topInset + dp(18f), dp(57f), topInset + dp(60f))
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 215)
        canvas.drawRoundRect(backRect, dp(14f), dp(14f), paint)
        textPaint.color = palette.text
        textPaint.textSize = dp(24f)
        canvas.drawText("‹", backRect.centerX(), backRect.centerY() + dp(8f), textPaint)

        val sign = RectF(width / 2f - dp(94f), topInset + dp(22f), width / 2f + dp(94f), topInset + dp(67f))
        paint.color = Color.rgb(111, 69, 43)
        canvas.drawRoundRect(sign, dp(10f), dp(10f), paint)
        textPaint.color = Color.rgb(255, 240, 187)
        textPaint.textSize = dp(19f)
        canvas.drawText("小箭头杂货铺", sign.centerX(), sign.centerY() + dp(7f), textPaint)
    }

    private fun drawProduct(canvas: Canvas) {
        val cardWidth = min(width - dp(42f), dp(330f))
        val top = topInset + dp(112f)
        val card = RectF(width / 2f - cardWidth / 2f, top, width / 2f + cardWidth / 2f, top + dp(255f))
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(Color.BLACK, 28)
        canvas.drawRoundRect(card.left, card.top + dp(7f), card.right, card.bottom + dp(7f), dp(27f), dp(27f), paint)
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 238)
        canvas.drawRoundRect(card, dp(27f), dp(27f), paint)

        drawPotion(canvas, card.centerX(), card.top + dp(79f))
        textPaint.color = palette.text
        textPaint.textSize = dp(22f)
        canvas.drawText("聪明药水", card.centerX(), card.top + dp(143f), textPaint)
        textPaint.color = palette.textSoft
        textPaint.textSize = dp(12f)
        canvas.drawText("饮用后获得 1 次提示 / 自动", card.centerX(), card.top + dp(169f), textPaint)
        textPaint.color = palette.blue
        textPaint.textSize = dp(12f)
        canvas.drawText("金币 $coins  ·  当前库存 $assists 次", card.centerX(), card.top + dp(190f), textPaint)

        buyRect.set(card.left + dp(30f), card.top + dp(204f), card.right - dp(30f), card.top + dp(244f))
        paint.color = if (coins >= POTION_PRICE) palette.accent else Color.rgb(174, 176, 184)
        canvas.drawRoundRect(buyRect, dp(15f), dp(15f), paint)
        textPaint.color = Color.WHITE
        textPaint.textSize = dp(14f)
        canvas.drawText("购买 1 瓶  ·  $POTION_PRICE 金币", buyRect.centerX(), buyRect.centerY() + dp(5f), textPaint)
    }

    private fun drawPotion(canvas: Canvas, x: Float, y: Float) {
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(palette.blue, 30)
        canvas.drawCircle(x, y, dp(48f), paint)
        paint.color = Color.rgb(95, 69, 51)
        canvas.drawRoundRect(x - dp(13f), y - dp(40f), x + dp(13f), y - dp(26f), dp(4f), dp(4f), paint)
        paint.shader = LinearGradient(
            x - dp(28f),
            y - dp(20f),
            x + dp(28f),
            y + dp(35f),
            palette.blue,
            palette.mint,
            Shader.TileMode.CLAMP,
        )
        val bottle = Path().apply {
            moveTo(x - dp(11f), y - dp(27f))
            lineTo(x - dp(11f), y - dp(18f))
            cubicTo(x - dp(30f), y - dp(8f), x - dp(30f), y + dp(30f), x, y + dp(34f))
            cubicTo(x + dp(30f), y + dp(30f), x + dp(30f), y - dp(8f), x + dp(11f), y - dp(18f))
            lineTo(x + dp(11f), y - dp(27f))
            close()
        }
        canvas.drawPath(bottle, paint)
        paint.shader = null
        paint.color = ColorUtils.setAlphaComponent(Color.WHITE, 145)
        canvas.drawCircle(x - dp(10f), y, dp(6f), paint)
        canvas.drawCircle(x + dp(8f), y + dp(13f), dp(4f), paint)
        textPaint.color = Color.WHITE
        textPaint.textSize = dp(18f)
        canvas.drawText("?", x, y + dp(10f), textPaint)
    }

    private fun drawStarReserve(canvas: Canvas) {
        val counterTop = height - bottomInset - dp(86f)
        val reserve = RectF(dp(25f), counterTop - dp(69f), width - dp(25f), counterTop - dp(15f))
        paint.style = Paint.Style.FILL
        paint.color = ColorUtils.setAlphaComponent(Color.rgb(89, 62, 45), 224)
        canvas.drawRoundRect(reserve, dp(17f), dp(17f), paint)
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.color = Color.rgb(255, 205, 75)
        textPaint.textSize = dp(15f)
        canvas.drawText("★  珍贵星星  $stars", reserve.left + dp(17f), reserve.centerY() + dp(5f), textPaint)
        textPaint.textAlign = Paint.Align.RIGHT
        textPaint.color = ColorUtils.setAlphaComponent(Color.WHITE, 180)
        textPaint.textSize = dp(10.5f)
        canvas.drawText("用途筹备中", reserve.right - dp(17f), reserve.centerY() + dp(4f), textPaint)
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
                if (hypot(event.x - downX, event.y - downY) <= dp(12f)) {
                    when {
                        backRect.contains(event.x, event.y) -> listener?.onBackFromShop()
                        buyRect.contains(event.x, event.y) -> listener?.onBuySmartPotion()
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

    companion object {
        const val POTION_PRICE = 60
    }
}
