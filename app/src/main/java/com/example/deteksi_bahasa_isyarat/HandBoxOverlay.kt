package com.example.deteksi_bahasa_isyarat

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * Overlay di atas PreviewView.
 *
 * Menampilkan:
 *  - kotak panduan (patokan) tempat meletakkan tangan
 *  - bounding box tangan yang benar-benar terdeteksi
 *
 * Koordinat kotak deteksi masuk sebagai nilai ternormalisasi 0..1 relatif
 * terhadap frame hasil analisis (sudah dirotasi & dicerminkan), lalu dipetakan
 * ke koordinat View memakai aturan FILL_CENTER milik PreviewView.
 */
class HandBoxOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val boxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6f
        color = Color.parseColor("#00E676")
    }
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
        color = Color.parseColor("#99FFFFFF")
        pathEffect = DashPathEffect(floatArrayOf(20f, 16f), 0f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 44f
        isFakeBoldText = true
    }

    private var box: FloatArray? = null
    private var frameW = 0
    private var frameH = 0
    private var label = ""

    /** Kotak ternormalisasi (kiri, atas, kanan, bawah) pada frame berukuran w x h. Null = sembunyikan. */
    fun setBox(box: FloatArray?, frameW: Int, frameH: Int, label: String) {
        this.box = box
        this.frameW = frameW
        this.frameH = frameH
        this.label = label
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        // Kotak panduan: area tengah, 70% lebar, rasio 1:1 (model memakai crop persegi).
        val side = min(width * 0.7f, height * 0.7f)
        val guide = RectF(
            (width - side) / 2f,
            height * 0.10f,
            (width + side) / 2f,
            height * 0.10f + side
        )
        canvas.drawRoundRect(guide, 24f, 24f, guidePaint)

        val b = box ?: return
        if (frameW <= 0 || frameH <= 0) return

        val m = mapBoxToView(b, frameW, frameH, width, height)
        val rect = RectF(m[0], m[1], m[2], m[3])
        canvas.drawRoundRect(rect, 16f, 16f, boxPaint)

        if (label.isNotEmpty()) {
            canvas.drawText(label, rect.left, max(rect.top - 12f, labelPaint.textSize), labelPaint)
        }
    }
}

/**
 * Petakan kotak ternormalisasi (0..1) pada frame ke piksel View memakai aturan
 * FILL_CENTER milik PreviewView: skala terbesar yang menutupi View, sisa di-crop, lalu dipusatkan.
 */
internal fun mapBoxToView(
    box: FloatArray,
    frameW: Int,
    frameH: Int,
    viewW: Int,
    viewH: Int
): FloatArray {
    val scale = max(viewW.toFloat() / frameW, viewH.toFloat() / frameH)
    val dx = (viewW - frameW * scale) / 2f
    val dy = (viewH - frameH * scale) / 2f
    return floatArrayOf(
        dx + box[0] * frameW * scale,
        dy + box[1] * frameH * scale,
        dx + box[2] * frameW * scale,
        dy + box[3] * frameH * scale
    )
}
