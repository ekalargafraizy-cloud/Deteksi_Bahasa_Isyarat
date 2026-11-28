package com.example.deteksi_bahasa_isyarat

import org.junit.Assert.assertEquals
import org.junit.Test

class HandBoxOverlayTest {

    /** Titik tengah frame harus jatuh tepat di tengah View (FILL_CENTER memusatkan crop). */
    @Test
    fun centerOfFrameMapsToCenterOfView() {
        val m = mapBoxToView(floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f), 1200, 900, 1080, 2000)
        assertEquals(540f, m[0], 0.01f)
        assertEquals(1000f, m[1], 0.01f)
        assertEquals(540f, m[2], 0.01f)
        assertEquals(1000f, m[3], 0.01f)
    }

    /** Skala seragam: rasio sisi kotak tidak boleh berubah saat dipetakan. */
    @Test
    fun aspectRatioIsPreserved() {
        val m = mapBoxToView(floatArrayOf(0.25f, 0.25f, 0.75f, 0.75f), 1200, 900, 1080, 2000)
        val w = m[2] - m[0]
        val h = m[3] - m[1]
        assertEquals(1200f / 900f, w / h, 0.001f)
    }
}
