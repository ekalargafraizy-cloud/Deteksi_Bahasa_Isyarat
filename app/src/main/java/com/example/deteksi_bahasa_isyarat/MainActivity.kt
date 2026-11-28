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

    private lateinit var classifier: BisindoClassifier
    private lateinit var cameraExecutor: ExecutorService

    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var currentLetter = ""
    private val sentenceBuilder = StringBuilder()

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
            val preview = Preview.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
                .build().also {
                    it.setSurfaceProvider(viewFinder.surfaceProvider)
                }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setTargetAspectRatio(AspectRatio.RATIO_4_3)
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

            val result = classifier.classify(rotatedBitmap)
            val frameW = rotatedBitmap.width
            val frameH = rotatedBitmap.height

            runOnUiThread {
                handOverlay.setBox(
                    result.box,
                    frameW,
                    frameH,
                    if (result.confidence >= CONFIDENCE_THRESHOLD) result.letter else ""
                )

                if (result.handDetected && result.confidence >= CONFIDENCE_THRESHOLD) {
                    currentLetter = result.letter
                    tvDetectedLetter.text = result.letter
                    tvStatus.text = "Isyarat BISINDO Terdeteksi"
                    tvConfidence.text = String.format("Akurasi: %.1f%%", result.confidence * 100)
                } else if (result.handDetected) {
                    currentLetter = "-"
                    tvDetectedLetter.text = "?"
                    tvStatus.text = "Posisi tangan kurang jelas"
                    tvConfidence.text = String.format("Akurasi: %.1f%%", result.confidence * 100)
                } else {
                    currentLetter = "-"
                    tvDetectedLetter.text = "-"
                    tvStatus.text = "Tangan tidak terdeteksi"
                    tvConfidence.text = "Akurasi: 0.0%"
                }
            }
        } finally {
            imageProxy.close()
        }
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
    }
}