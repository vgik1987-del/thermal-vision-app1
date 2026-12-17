package com.thermalapp

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.View

class OverlayView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    constructor(context: Context) : this(context, null as AttributeSet?)

    companion object {
        const val FRAME_W = MainActivity.CAM_W
        const val FRAME_H = MainActivity.CAM_H
    }

    @Volatile
    private var detections: List<Detection> = emptyList()

    private val handler = Handler(Looper.getMainLooper())
    private var gpsRunning = false

    private val boxPaintPerson = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.RED
    }
    private val boxPaintAnimal = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.rgb(255, 170, 0)
    }
    private val labelPaint = Paint().apply {
        color = Color.WHITE
        textSize = 34f
        setShadowLayer(5f, 0f, 0f, Color.BLACK)
    }
    private val gpsPaint = Paint().apply {
        color = Color.rgb(0, 255, 120)
        textSize = 44f
        isAntiAlias = true
        setShadowLayer(6f, 0f, 0f, Color.BLACK)
    }

    fun setDetections(boxes: List<Detection>) {
        detections = boxes
        invalidate()
    }

    /** Лёгкий тикер, который каждую секунду перерисовывает строку GPS */
    fun keepGpsUpdating(run: Boolean) {
        gpsRunning = run
        if (run) handler.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            invalidate()
            if (gpsRunning) handler.postDelayed(this, 500)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val sx = width / FRAME_W.toFloat()
        val sy = height / FRAME_H.toFloat()

        for (d in detections) {
            val paint = if (d.label == "person") boxPaintPerson else boxPaintAnimal
            canvas.drawRect(d.x1 * sx, d.y1 * sy, d.x2 * sx, d.y2 * sy, paint)
            val text = d.label + " " + (d.conf * 100).toInt() + "%"
            canvas.drawText(text, d.x1 * sx + 4f, (d.y1 * sy - 12f).coerceAtLeast(38f), labelPaint)
        }

        val gpsLine: String = if (GpsService.hasFix) {
            String.format(
                "%.6f, %.6f   %.0f km/h",
                GpsService.lat, GpsService.lon, GpsService.speedKmh
            )
        } else {
            "GPS: no fix"
        }
        canvas.drawText(gpsLine, 24f, height - 40f, gpsPaint)
    }
}
