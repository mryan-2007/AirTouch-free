package dev.gestureos.accessibility

import dev.gestureos.ui.PointerDraw
import android.content.Context
import android.graphics.Canvas
import dev.gestureos.gaze.GazeSettings
import dev.gestureos.gaze.GazeStore
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import android.view.WindowInsets
import dev.gestureos.cursor.CursorPoint
import dev.gestureos.cursor.CursorResult
import dev.gestureos.cursor.CursorState

/** A drawing-only view. Its accessibility window is non-touchable and non-focusable. */
class SystemCursorOverlay(context: Context) : View(context) {
    var onGeometryChanged: (() -> Unit)? = null
    var onCursorDraw: ((Long) -> Unit)? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private var point: CursorPoint? = null
    private var result = CursorResult()
    private var outcome = TapOutcome.NONE
    private var frameAt: Long? = null
    var gazeStyle: GazeSettings? = null
    private val draw = PointerDraw(this)
    private var interactionLabel = ""
    private val screenOrigin = IntArray(2)
    val pointerVisible get() = point != null
    val pointerPosition get() = point.takeIf { pointerVisible }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun show(position: CursorPoint?, cursor: CursorResult, tapOutcome: TapOutcome, observedAtMs: Long?, label: String = "") {
        point = position
        draw.submit(position, observedAtMs, cursor.state == CursorState.POINTING)
        result = cursor
        outcome = tapOutcome
        frameAt = observedAtMs
        interactionLabel = label
    }

    override fun onApplyWindowInsets(insets: WindowInsets): WindowInsets {
        post { onGeometryChanged?.invoke() }
        return super.onApplyWindowInsets(insets)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { onGeometryChanged?.invoke() }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!pointerVisible) {
            if (gazeStyle != null && interactionLabel.isNotEmpty()) {
                paint.textSize = 14f * density
                val tx = maxOf(8*density,(width-paint.measureText(interactionLabel))/2)
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 4*density
                paint.color = Color.BLACK
                canvas.drawText(interactionLabel,tx,64*density,paint)
                paint.style = Paint.Style.FILL
                paint.color = Color.WHITE
                canvas.drawText(interactionLabel,tx,64*density,paint)
            }
            return
        }
        val position = draw.next() ?: return
        getLocationOnScreen(screenOrigin)
        val hotX = position.x - screenOrigin[0]
        val hotY = position.y - screenOrigin[1]
        val radius = (gazeStyle?.radius ?: 11f) * density
        // Inset only the ring. The dot always marks the exact dispatch hotspot.
        val margin = minOf(radius * 1.5f, width / 2f, height / 2f)
        val x = hotX.coerceIn(margin, width - margin)
        val y = hotY.coerceIn(margin, height - margin)
        val color = when {
            result.state == CursorState.TRACKING_LOST -> Color.rgb(255, 107, 107)
            result.state == CursorState.CLICKED && outcome == TapOutcome.SUCCEEDED -> Color.rgb(117, 228, 189)
            result.state == CursorState.PINCHING || result.state == CursorState.CLICK_CONFIRMING -> Color.rgb(255, 210, 90)
            else -> (gazeStyle?.let { GazeStore.color(it) } ?: Color.rgb(89, 210, 255))
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f * density
        paint.color = Color.BLACK
        canvas.drawCircle(x, y, radius, paint)
        paint.strokeWidth = 2.5f * density
        paint.color = color
        canvas.drawCircle(x, y, radius, paint)
        paint.style = Paint.Style.FILL
        if (x != hotX || y != hotY) canvas.drawLine(x, y, hotX, hotY, paint)
        canvas.drawCircle(hotX, hotY, 3f * density, paint)
        if (result.progress > 0f) {
            paint.style = Paint.Style.STROKE
            canvas.drawArc(x - radius * 1.4f, y - radius * 1.4f, x + radius * 1.4f, y + radius * 1.4f,
                -90f, result.progress * 360f, false, paint)
        }
        if (interactionLabel.isNotEmpty()) {
            paint.textSize = 14f * density
            val textWidth = paint.measureText(interactionLabel)
            val textX = (x - textWidth / 2f).coerceIn(8f * density, maxOf(8f * density, width - textWidth - 8f * density))
            val textY = (y + 36f * density).coerceAtMost(height - 16f * density)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 4f * density
            paint.color = Color.BLACK
            canvas.drawText(interactionLabel, textX, textY, paint)
            paint.style = Paint.Style.FILL
            paint.color = Color.WHITE
            canvas.drawText(interactionLabel, textX, textY, paint)
        }
        frameAt?.let {
            frameAt = null
            onCursorDraw?.invoke(SystemClock.uptimeMillis() - it)
        }
    }
}
