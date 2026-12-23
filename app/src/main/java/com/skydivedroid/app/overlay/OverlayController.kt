package com.skydivedroid.app.overlay

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import com.skydivedroid.app.data.AgentMode
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

data class OverlayShape(
    val shape: String, // circle, box, arrow, text
    val x: Float,
    val y: Float,
    val x2: Float = 0f,
    val y2: Float = 0f,
    val label: String = "",
    val bgColor: Int = Color.parseColor("#EB0B1120"),
    val textColor: Int = Color.WHITE
)

class OverlayController(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onVoiceClicked: () -> Unit,
    private val onTextSubmitted: (String) -> Unit,
    private val onCycleMode: () -> AgentMode,
    private val onPauseResumeClicked: () -> Unit,
    private val onStopClicked: () -> Unit,
    private val onOutsideUserTouch: () -> Unit
) {
    private var canvasView: SkydiveCanvasView? = null
    private var pillView: LinearLayout? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var statusText: TextView? = null
    private var milestoneText: TextView? = null
    private var modeBtn: TextView? = null
    private var pauseBtn: TextView? = null
    private var inputRow: LinearLayout? = null
    private var inputField: EditText? = null
    private var confirmRow: LinearLayout? = null
    private var confirmText: TextView? = null
    private var pendingConfirmCallback: ((Boolean) -> Unit)? = null

    fun show(initialMode: AgentMode = AgentMode.ACT) {
        if (canvasView != null) {
            setModeVisual(initialMode)
            return
        }

        canvasView = SkydiveCanvasView(context)
        val canvasParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        windowManager.addView(canvasView, canvasParams)

        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F00B1120"))
            setPadding(16, 10, 16, 10)
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, 0, 0, 8)
        }

        val dragHandle = TextView(context).apply {
            text = "≡"
            setTextColor(Color.parseColor("#94A3B8"))
            textSize = 14f
            isSingleLine = true
            setPadding(4, 2, 12, 2)
        }

        statusText = TextView(context).apply {
            text = "Skydive v6"
            setTextColor(Color.WHITE)
            textSize = 11.5f
            maxLines = 1
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        headerRow.addView(dragHandle)
        headerRow.addView(statusText)
        pill.addView(headerRow)

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        modeBtn = TextView(context).apply {
            setTextColor(Color.WHITE)
            setPadding(18, 10, 18, 10)
            textSize = 10.5f
            isSingleLine = true
            isClickable = true
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { setModeVisual(onCycleMode()) }
        }
        setModeVisual(initialMode)

        pauseBtn = TextView(context).apply {
            text = "PAUSE"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#B45309"))
            setPadding(18, 10, 18, 10)
            textSize = 10.5f
            isSingleLine = true
            isClickable = true
            isFocusable = false
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onPauseResumeClicked() }
        }

        val typeBtn = TextView(context).apply {
            text = "TYPE"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#334155"))
            setPadding(18, 10, 18, 10)
            textSize = 10.5f
            isSingleLine = true
            isClickable = true
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { toggleInputBar() }
        }

        val micBtn = TextView(context).apply {
            text = "MIC"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#2563EB"))
            setPadding(18, 10, 18, 10)
            textSize = 10.5f
            isSingleLine = true
            isClickable = true
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onVoiceClicked() }
        }

        val stopBtn = TextView(context).apply {
            text = "STOP"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#DC2626"))
            setPadding(18, 10, 18, 10)
            textSize = 10.5f
            isSingleLine = true
            isClickable = true
            isFocusable = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { onStopClicked() }
        }

        fun gap() = View(context).apply { layoutParams = LinearLayout.LayoutParams(8, 1) }

        btnRow.addView(modeBtn)
        btnRow.addView(gap())
        btnRow.addView(pauseBtn)
        btnRow.addView(gap())
        btnRow.addView(typeBtn)
        btnRow.addView(gap())
        btnRow.addView(micBtn)
        btnRow.addView(gap())
        btnRow.addView(stopBtn)
        pill.addView(btnRow)

        milestoneText = TextView(context).apply {
            setTextColor(Color.parseColor("#93C5FD"))
            textSize = 11f
            setPadding(0, 6, 0, 0)
            visibility = View.GONE
        }
        pill.addView(milestoneText)

        inputRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(0, 8, 0, 0)
        }
        inputField = EditText(context).apply {
            hint = "Big task or mid-task steer..."
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            textSize = 13f
            setSingleLine(true)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val goBtn = TextView(context).apply {
            text = "GO"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#1D4ED8"))
            setPadding(18, 10, 18, 10)
            textSize = 12f
            isSingleLine = true
            isClickable = true
            setOnClickListener {
                val cmd = inputField?.text?.toString()?.trim().orEmpty()
                inputField?.setText("")
                setFocusableMode(false)
                inputRow?.visibility = View.GONE
                if (cmd.isNotBlank()) onTextSubmitted(cmd)
            }
        }
        inputRow?.addView(inputField)
        inputRow?.addView(gap())
        inputRow?.addView(goBtn)
        pill.addView(inputRow)

        confirmRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(0, 8, 0, 0)
        }
        confirmText = TextView(context).apply {
            setTextColor(Color.parseColor("#FDE68A"))
            textSize = 11.5f
            setPadding(0, 0, 10, 0)
        }
        val allowBtn = TextView(context).apply {
            text = "ALLOW"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#0F766E"))
            setPadding(18, 10, 18, 10)
            textSize = 11f
            isSingleLine = true
            isClickable = true
            setOnClickListener {
                confirmRow?.visibility = View.GONE
                pendingConfirmCallback?.invoke(true)
                pendingConfirmCallback = null
            }
        }
        val denyBtn = TextView(context).apply {
            text = "CANCEL"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#475569"))
            setPadding(18, 10, 18, 10)
            textSize = 11f
            isSingleLine = true
            isClickable = true
            setOnClickListener {
                confirmRow?.visibility = View.GONE
                pendingConfirmCallback?.invoke(false)
                pendingConfirmCallback = null
            }
        }
        confirmRow?.addView(confirmText)
        confirmRow?.addView(allowBtn)
        confirmRow?.addView(gap())
        confirmRow?.addView(denyBtn)
        pill.addView(confirmRow)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 92
        }
        pillParams = params

        var initialY = 0
        var initialTouchY = 0f
        headerRow.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialY = params.y
                    initialTouchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.y = initialY + (event.rawY - initialTouchY).toInt()
                    runCatching { windowManager.updateViewLayout(pill, params) }
                    true
                }
                else -> false
            }
        }

        pill.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                onOutsideUserTouch()
            }
            false
        }

        pillView = pill
        windowManager.addView(pillView, params)
    }

    fun setModeVisual(mode: AgentMode) {
        modeBtn?.post {
            when (mode) {
                AgentMode.ACT -> {
                    modeBtn?.text = "ACT"
                    modeBtn?.setBackgroundColor(Color.parseColor("#0F766E"))
                }
                AgentMode.GUIDE -> {
                    modeBtn?.text = "GUIDE"
                    modeBtn?.setBackgroundColor(Color.parseColor("#0284C7"))
                }
                AgentMode.GAME -> {
                    modeBtn?.text = "GAME"
                    modeBtn?.setBackgroundColor(Color.parseColor("#7C3AED"))
                }
            }
        }
    }

    fun setPauseState(visible: Boolean, isPaused: Boolean) {
        pauseBtn?.post {
            pauseBtn?.visibility = if (visible) View.VISIBLE else View.GONE
            pauseBtn?.text = if (isPaused) "RESUME" else "PAUSE"
            pauseBtn?.setBackgroundColor(Color.parseColor(if (isPaused) "#16A34A" else "#B45309"))
        }
    }

    fun updateMilestone(text: String?) {
        milestoneText?.post {
            if (text.isNullOrBlank()) {
                milestoneText?.visibility = View.GONE
            } else {
                milestoneText?.text = text.take(48)
                milestoneText?.visibility = View.VISIBLE
            }
        }
    }

    private fun toggleInputBar() {
        val visible = inputRow?.visibility == View.VISIBLE
        if (visible) {
            inputRow?.visibility = View.GONE
            setFocusableMode(false)
        } else {
            inputRow?.visibility = View.VISIBLE
            setFocusableMode(true)
            inputField?.requestFocus()
        }
    }

    private fun setFocusableMode(focusable: Boolean) {
        val p = pillParams ?: return
        val v = pillView ?: return
        p.flags = if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        }
        runCatching { windowManager.updateViewLayout(v, p) }
    }

    fun updateStatus(message: String) {
        statusText?.post { statusText?.text = message.take(30) }
    }

    fun glideCursorTo(x: Float, y: Float, durationMs: Long, label: String = "") {
        canvasView?.post { canvasView?.glideCursor(x, y, durationMs, label) }
    }

    fun addShape(shape: OverlayShape, clearPrevious: Boolean = false) {
        canvasView?.post { canvasView?.addShape(shape, clearPrevious) }
    }

    fun clearShapesOnly() {
        canvasView?.post { canvasView?.clearShapesOnly() }
    }

    fun clearGraphics() {
        canvasView?.post { canvasView?.clearAll() }
    }

    fun requestConfirmation(reason: String, onDecision: (Boolean) -> Unit) {
        pillView?.post {
            pendingConfirmCallback = onDecision
            confirmText?.text = reason.take(32)
            confirmRow?.visibility = View.VISIBLE
        }
    }

    fun hide() {
        canvasView?.let { runCatching { windowManager.removeView(it) } }
        pillView?.let { runCatching { windowManager.removeView(it) } }
        canvasView = null
        pillView = null
    }
}

/**
 * Skydive-style animated virtual cursor with tap ripple + multi-shape persistent teaching overlay.
 */
private class SkydiveCanvasView(context: Context) : View(context) {
    private var cursorX = -100f
    private var cursorY = -100f
    private var cursorVisible = false
    private var cursorLabel = ""
    private var rippleRadius = 0f
    private val shapes = mutableListOf<OverlayShape>()
    private var animator: ValueAnimator? = null
    private var rippleAnimator: ValueAnimator? = null

    private val cursorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3B82F6")
        style = Paint.Style.FILL
    }
    private val cursorStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }
    private val ripplePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8838BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val shapeStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#38BDF8")
        style = Paint.Style.STROKE
        strokeWidth = 7f
    }
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EB0B1120")
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 28f
    }

    fun glideCursor(targetX: Float, targetY: Float, durationMs: Long, label: String) {
        cursorLabel = label
        if (!cursorVisible || durationMs <= 0L) {
            cursorX = targetX
            cursorY = targetY
            cursorVisible = true
            triggerRipple()
            invalidate()
            return
        }
        val startX = cursorX
        val startY = cursorY
        animator?.cancel()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = durationMs
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                val f = anim.animatedValue as Float
                cursorX = startX + (targetX - startX) * f
                cursorY = startY + (targetY - startY) * f
                if (f >= 0.98f) triggerRipple()
                invalidate()
            }
            start()
        }
    }

    private fun triggerRipple() {
        rippleAnimator?.cancel()
        rippleAnimator = ValueAnimator.ofFloat(10f, 52f).apply {
            duration = 280L
            addUpdateListener { anim ->
                rippleRadius = anim.animatedValue as Float
                ripplePaint.alpha = ((1f - anim.animatedFraction) * 180).toInt()
                invalidate()
            }
            start()
        }
    }

    fun addShape(shape: OverlayShape, clearPrevious: Boolean) {
        if (clearPrevious) shapes.clear()
        shapes.add(shape)
        if (shapes.size > 8) shapes.removeAt(0)
        invalidate()
    }

    fun clearShapesOnly() {
        shapes.clear()
        invalidate()
    }

    fun clearAll() {
        animator?.cancel()
        rippleAnimator?.cancel()
        cursorVisible = false
        rippleRadius = 0f
        shapes.clear()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        for (s in shapes) {
            bgPaint.color = s.bgColor
            textPaint.color = s.textColor
            when (s.shape) {
                "circle" -> canvas.drawCircle(s.x, s.y, 46f, shapeStroke)
                "box" -> {
                    val x2 = if (s.x2 > 0f) s.x2 else s.x + 180f
                    val y2 = if (s.y2 > 0f) s.y2 else s.y + 90f
                    canvas.drawRoundRect(
                        RectF(minOf(s.x, x2), minOf(s.y, y2), maxOf(s.x, x2), maxOf(s.y, y2)),
                        14f, 14f, shapeStroke
                    )
                }
                "arrow" -> {
                    val tx = if (s.x2 > 0f) s.x2 else s.x + 120f
                    val ty = if (s.y2 > 0f) s.y2 else s.y + 120f
                    canvas.drawLine(s.x, s.y, tx, ty, shapeStroke)
                    val angle = atan2((ty - s.y).toDouble(), (tx - s.x).toDouble())
                    val headLen = 28.0
                    canvas.drawLine(tx, ty, (tx - headLen * cos(angle - 0.5)).toFloat(), (ty - headLen * sin(angle - 0.5)).toFloat(), shapeStroke)
                    canvas.drawLine(tx, ty, (tx - headLen * cos(angle + 0.5)).toFloat(), (ty - headLen * sin(angle + 0.5)).toFloat(), shapeStroke)
                }
            }
            if (s.label.isNotBlank()) {
                val w = textPaint.measureText(s.label) + 28f
                val left = (s.x - w / 2f).coerceIn(20f, (width - w - 20f).coerceAtLeast(20f))
                val top = (s.y - 102f).coerceAtLeast(150f)
                canvas.drawRoundRect(RectF(left, top, left + w, top + 48f), 12f, 12f, bgPaint)
                canvas.drawText(s.label, left + 14f, top + 34f, textPaint)
            }
        }

        if (cursorVisible) {
            if (rippleRadius > 0f && ripplePaint.alpha > 5) {
                canvas.drawCircle(cursorX, cursorY, rippleRadius, ripplePaint)
            }
            val pointer = Path().apply {
                moveTo(cursorX, cursorY)
                lineTo(cursorX, cursorY + 38f)
                lineTo(cursorX + 12f, cursorY + 28f)
                lineTo(cursorX + 28f, cursorY + 28f)
                close()
            }
            canvas.drawPath(pointer, cursorFill)
            canvas.drawPath(pointer, cursorStroke)
            if (cursorLabel.isNotBlank()) {
                bgPaint.color = Color.parseColor("#E61D4ED8")
                textPaint.color = Color.WHITE
                val w = textPaint.measureText(cursorLabel) + 20f
                val left = (cursorX + 24f).coerceAtMost((width - w - 16f).coerceAtLeast(16f))
                canvas.drawRoundRect(RectF(left, cursorY + 32f, left + w, cursorY + 72f), 8f, 8f, bgPaint)
                canvas.drawText(cursorLabel, left + 10f, cursorY + 60f, textPaint)
            }
        }
    }
}
