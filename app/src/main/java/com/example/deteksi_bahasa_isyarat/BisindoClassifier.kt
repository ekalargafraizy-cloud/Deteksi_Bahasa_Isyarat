package com.example.deteksi_bahasa_isyarat

import android.content.Context
import android.graphics.Bitmap
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.max
import kotlin.math.min

data class PredictionResult(
    val letter: String,
    val confidence: Float,
    val handDetected: Boolean,
    /** Kotak tangan ternormalisasi (0..1) pada frame yang dianalisis: kiri, atas, kanan, bawah. */
    val box: FloatArray? = null
)

class BisindoClassifier(context: Context) {

    private val interpreter: Interpreter
    private val handLandmarker: HandLandmarker
    private val labels: List<String>

    private val inputSize = 224
    private val paddingRatio = 0.20f

    init {
        labels = context.assets.open("labels.txt").bufferedReader()
            .readLines().filter { it.isNotBlank() }

        // Model hanya memakai operator builtin TFLite, jadi tidak perlu FlexDelegate.
        val modelBuffer = context.assets.openFd("bisindo_cnn_lstm.tflite").use { fd ->
            FileInputStream(fd.fileDescriptor).channel
                .map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
        }
        interpreter = Interpreter(modelBuffer, Interpreter.Options().setNumThreads(4))

        val baseOptions = BaseOptions.builder()
            .setModelAssetPath("hand_landmarker.task")
            .build()
        val handOptions = HandLandmarker.HandLandmarkerOptions.builder()
            .setBaseOptions(baseOptions)
            .setNumHands(2)
            .setMinHandDetectionConfidence(0.4f)
            .setMinHandPresenceConfidence(0.4f)
            .setRunningMode(RunningMode.IMAGE)
            .build()
        handLandmarker = HandLandmarker.createFromOptions(context, handOptions)
    }

    fun classify(frameBitmap: Bitmap): PredictionResult {
        val box = handBox(frameBitmap)
            ?: return PredictionResult("-", 0f, handDetected = false)

        val x1 = (box[0] * frameBitmap.width).toInt()
        val y1 = (box[1] * frameBitmap.height).toInt()
        val x2 = (box[2] * frameBitmap.width).toInt()
        val y2 = (box[3] * frameBitmap.height).toInt()
        if (x2 - x1 <= 0 || y2 - y1 <= 0) return PredictionResult("-", 0f, false)

        val cropped = Bitmap.createBitmap(frameBitmap, x1, y1, x2 - x1, y2 - y1)
        val resized = Bitmap.createScaledBitmap(cropped, inputSize, inputSize, true)

        val outputArray = Array(1) { FloatArray(labels.size) }
        interpreter.run(convertBitmapToByteBuffer(resized), outputArray)

        val probabilities = outputArray[0]
        var maxIdx = 0
        var maxConf = probabilities[0]
        for (i in 1 until probabilities.size) {
            if (probabilities[i] > maxConf) {
                maxConf = probabilities[i]
                maxIdx = i
            }
        }

        val predictedLabel = if (maxIdx < labels.size) labels[maxIdx] else "?"
        return PredictionResult(predictedLabel, maxConf, handDetected = true, box = box)
    }

    /** Kotak pembatas semua tangan, ternormalisasi 0..1. Null kalau tidak ada tangan. */
    private fun handBox(bitmap: Bitmap): FloatArray? {
        val result = handLandmarker.detect(BitmapImageBuilder(bitmap).build())
        val landmarksList = result.landmarks()
        if (landmarksList.isEmpty()) return null

        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE

        for (handLandmarks in landmarksList) {
            for (lm in handLandmarks) {
                if (lm.x() < minX) minX = lm.x()
                if (lm.y() < minY) minY = lm.y()
                if (lm.x() > maxX) maxX = lm.x()
                if (lm.y() > maxY) maxY = lm.y()
            }
        }

        val padX = (maxX - minX) * paddingRatio
        val padY = (maxY - minY) * paddingRatio
        return floatArrayOf(
            max(0f, minX - padX), max(0f, minY - padY),
            min(1f, maxX + padX), min(1f, maxY + padY)
        )
    }

    /** Model menerima piksel mentah 0..255 (normalisasi /255-1 sudah ada di dalam graph). */
    private fun convertBitmapToByteBuffer(bitmap: Bitmap): ByteBuffer {
        val byteBuffer = ByteBuffer.allocateDirect(4 * inputSize * inputSize * 3)
        byteBuffer.order(ByteOrder.nativeOrder())

        val intValues = IntArray(inputSize * inputSize)
        bitmap.getPixels(intValues, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)

        for (pixelValue in intValues) {
            byteBuffer.putFloat(((pixelValue shr 16) and 0xFF).toFloat())
            byteBuffer.putFloat(((pixelValue shr 8) and 0xFF).toFloat())
            byteBuffer.putFloat((pixelValue and 0xFF).toFloat())
        }
        return byteBuffer
    }

    fun close() {
        interpreter.close()
        handLandmarker.close()
    }
}
