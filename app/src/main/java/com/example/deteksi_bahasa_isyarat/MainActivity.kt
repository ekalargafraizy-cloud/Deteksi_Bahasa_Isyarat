package com.example.deteksi_bahasa_isyarat

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Bundle
import android.widget.Button
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var viewFinder: PreviewView
    private lateinit var handOverlay: HandBoxOverlay
    private lateinit var tvDetectedLetter: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvConfidence: TextView
    private lateinit var tvSentence: TextView
    private lateinit var tvStats: TextView

    private lateinit var classifier: BisindoClassifier
    private lateinit var cameraExecutor: ExecutorService

    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var currentLetter = ""
    private val sentenceBuilder = StringBuilder()

    // Stabilisasi: kotak di-EMA, huruf divoting mayoritas.
    private var smoothBox: FloatArray? = null
    private val letterVotes = ArrayDeque<Pair<String, Float>>()
    private var lastAccepted = ""

    // Statistik: FPS (interval antar frame) & waktu inferensi, di-EMA agar stabil.
    private var lastFrameNs = 0L
    private var lastStatsNs = 0L
    private var emaFps = 0f
    private var emaInferMs = 0f

    private val requestPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (isGranted) startCamera()
            else Toast.makeText(this, "Izin kamera wajib diaktifkan", Toast.LENGTH_LONG).show()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        viewFinder = findViewById(R.id.viewFinder)
        handOverlay = findViewById(R.id.handOverlay)
        tvDetectedLetter = findViewById(R.id.tvDetectedLetter)
        tvStatus = findViewById(R.id.tvStatus)
        tvConfidence = findViewById(R.id.tvConfidence)
        tvSentence = findViewById(R.id.tvSentence)
        tvStats = findViewById(R.id.tvStats)

        classifier = BisindoClassifier(this)
        cameraExecutor = Executors.newSingleThreadExecutor()

        findViewById<ImageButton>(R.id.btnSwitchCamera).setOnClickListener {
            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                CameraSelector.LENS_FACING_FRONT
            } else {
                CameraSelector.LENS_FACING_BACK
            }
            startCamera()
        }

        findViewById<Button>(R.id.btnAddLetter).setOnClickListener {
            if (currentLetter.isNotEmpty() && currentLetter != "-") {
                sentenceBuilder.append(currentLetter)
                tvSentence.text = "Kata: $sentenceBuilder"
            }
        }

        findViewById<Button>(R.id.btnClear).setOnClickListener {
            sentenceBuilder.clear()
            tvSentence.text = "Kata: "
        }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            requestPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()

            // Rasio sama untuk preview & analisis supaya bounding box sejajar dengan tampilan.
            val resolutionSelector = ResolutionSelector.Builder()
                .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                .build()

            val preview = Preview.Builder()
                .setResolutionSelector(resolutionSelector)
                .build().also {
                    it.setSurfaceProvider(viewFinder.surfaceProvider)
                }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setResolutionSelector(resolutionSelector)
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
                .also { analysis ->
                    analysis.setAnalyzer(cameraExecutor) { imageProxy ->
                        processImageProxy(imageProxy)
                    }
                }

            val cameraSelector = CameraSelector.Builder()
                .requireLensFacing(lensFacing)
                .build()

            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageAnalyzer)
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun processImageProxy(imageProxy: ImageProxy) {
        try {
            val rawBitmap = imageProxy.toBitmap()
            val rotatedBitmap = rotateAndMirrorBitmap(
                rawBitmap,
                imageProxy.imageInfo.rotationDegrees.toFloat(),
                isFrontCamera = (lensFacing == CameraSelector.LENS_FACING_FRONT)
            )

            val t0 = System.nanoTime()
            val result = classifier.classify(rotatedBitmap)
            val inferMs = (System.nanoTime() - t0) / 1_000_000f
            val frameW = rotatedBitmap.width
            val frameH = rotatedBitmap.height
            val statsText = updateStats(inferMs)

            runOnUiThread {
                if (statsText != null) tvStats.text = statsText

                handOverlay.setBox(
                    smooth(result.box),
                    frameW,
                    frameH,
                    if (result.confidence >= CONFIDENCE_THRESHOLD) result.letter else ""
                )

                if (result.handDetected && result.confidence >= CONFIDENCE_THRESHOLD) {
                    val stable = vote(result.letter, result.confidence)
                    if (stable != lastAccepted) {
                        lastAccepted = stable
                        currentLetter = stable
                        tvDetectedLetter.text = stable
                        tvStatus.text = "Isyarat BISINDO Terdeteksi"
                    }
                    tvConfidence.text = String.format("Akurasi: %.1f%%", result.confidence * 100)
                } else if (result.handDetected) {
                    reset()
                    tvDetectedLetter.text = "?"
                    tvStatus.text = "Posisi tangan kurang jelas"
                    tvConfidence.text = String.format("Akurasi: %.1f%%", result.confidence * 100)
                } else {
                    reset()
                    tvDetectedLetter.text = "-"
                    tvStatus.text = "Tangan tidak terdeteksi"
                    tvConfidence.text = "Akurasi: 0.0%"
                }
            }
        } finally {
            imageProxy.close()
        }
    }

    /**
     * Hitung FPS dari interval antar frame dan EMA waktu inferensi.
     * Mengembalikan teks hanya ~4x/detik agar UI tidak di-invalidate tiap frame.
     */
    private fun updateStats(inferMs: Float): String? {
        val now = System.nanoTime()
        val dt = now - lastFrameNs
        lastFrameNs = now

        if (dt in 1..1_000_000_000L) {
            val inst = 1_000_000_000f / dt
            emaFps = if (emaFps == 0f) inst else emaFps + (inst - emaFps) * STATS_SMOOTHING
        }
        emaInferMs = if (emaInferMs == 0f) inferMs else emaInferMs + (inferMs - emaInferMs) * STATS_SMOOTHING

        if (now - lastStatsNs < 250_000_000L) return null
        lastStatsNs = now
        return String.format("%.1f FPS | %.0f ms", emaFps, emaInferMs)
    }

    /** EMA kotak: 35% frame baru + 65% posisi sebelumnya -> kotak tidak gemetar. */
    private fun smooth(b: FloatArray?): FloatArray? {
        if (b == null) { smoothBox = null; return null }
        val prev = smoothBox
        if (prev == null || prev.size != b.size) { smoothBox = b; return b }
        for (i in b.indices) prev[i] += (b[i] - prev[i]) * BOX_SMOOTHING
        return prev
    }

    /** Voting mayoritas 9 frame terakhir; butuh >= 60% suara agar huruf berubah. */
    private fun vote(letter: String, conf: Float): String {
        letterVotes.addLast(letter to conf)
        while (letterVotes.size > VOTE_WINDOW) letterVotes.removeFirst()
        val counts = letterVotes.groupingBy { it.first }.eachCount()
        val (best, n) = counts.maxBy { it.value }
        return if (n >= letterVotes.size * VOTE_RATIO) best else lastAccepted.ifEmpty { best }
    }

    private fun reset() {
        letterVotes.clear()
        lastAccepted = ""
        currentLetter = ""
    }

    private fun rotateAndMirrorBitmap(bitmap: Bitmap, degrees: Float, isFrontCamera: Boolean): Bitmap {
        val matrix = Matrix().apply {
            postRotate(degrees)
            if (isFrontCamera) {
                postScale(-1f, 1f, bitmap.width / 2f, bitmap.height / 2f)
            }
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        classifier.close()
    }

    private companion object {
        const val CONFIDENCE_THRESHOLD = 0.50f
        const val BOX_SMOOTHING = 0.35f
        const val VOTE_WINDOW = 9
        const val VOTE_RATIO = 0.60
        const val STATS_SMOOTHING = 0.2f
    }
}