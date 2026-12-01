package dev.voxt.android.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import dev.voxt.android.R
import kotlin.math.sqrt

class AudioLevelWaveformView @JvmOverloads constructor(
    context: Context,
    attributes: AttributeSet? = null,
) : View(context, attributes) {
    private val density = resources.displayMetrics.density
    private val bars = FloatArray(32)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var running = false

    fun setRecording(recording: Boolean) {
        if (recording && !running) {
            bars.fill(0f)
        }
        running = recording
        invalidate()
    }

    fun setLevel(amplitude: Float, capturedMillis: Long) {
        bars.copyInto(bars, 0, 1, bars.size)
        bars[bars.lastIndex] = sqrt(amplitude.coerceIn(0f, 1f))
        contentDescription = context.getString(R.string.ime_audio_level, capturedMillis / 1000)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        paint.color = context.getColor(R.color.ime_record)
        val availableWidth = (width - paddingLeft - paddingRight).coerceAtLeast(0f)
        val step = availableWidth / bars.size
        val centerY = height / 2f
        for (index in bars.indices) {
            val barHeight = maxOf(2f * density, bars[index] * (height - paddingTop - paddingBottom) * 0.8f)
            val left = paddingLeft + index * step
            canvas.drawRoundRect(left, centerY - barHeight / 2, left + step * 0.55f,
                centerY + barHeight / 2, density, density, paint)
        }
        if (running && isAttachedToWindow) postInvalidateDelayed(100L)
    }
}
