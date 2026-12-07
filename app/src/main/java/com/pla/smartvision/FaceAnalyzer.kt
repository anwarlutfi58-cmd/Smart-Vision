package com.pla.smartvision

import android.graphics.Bitmap
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions

/**
 * Mendeteksi wajah memakai ML Kit Face Detection.
 * - Menghitung luminance untuk mode flash otomatis.
 * - Mengembalikan posisi tengah wajah terbesar (normalized) untuk logika
 *   "foto sekali per posisi".
 * - Bisa menangkap bitmap frame saat wajah terdeteksi (captureNextFrame = true).
 */
class FaceAnalyzer(
    private val onResult: (FaceResult) -> Unit
) : ImageAnalysis.Analyzer {

    data class FaceResult(
        val count: Int,
        val smiling: Boolean,
        val eyesOpen: Boolean,
        val luminance: Float,
        val faceCenterX: Float = -1f,   // normalized [0,1], -1 jika tidak ada wajah
        val faceCenterY: Float = -1f,
        val faceBitmap: Bitmap? = null
    )

    @Volatile var captureNextFrame: Boolean = false

    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.15f)
            .build()
    )

    private var lastReportTime = 0L
    private val reportIntervalMs = 800L
    @Volatile private var processing = false

    @androidx.camera.core.ExperimentalGetImage
    override fun analyze(image: ImageProxy) {
        val mediaImage = image.image
        if (mediaImage == null || processing) {
            image.close()
            return
        }
        processing = true

        val input = InputImage.fromMediaImage(mediaImage, image.imageInfo.rotationDegrees)
        val imageWidth = image.width.toFloat()
        val imageHeight = image.height.toFloat()

        detector.process(input)
            .addOnSuccessListener { faces ->
                val now = System.currentTimeMillis()
                if (now - lastReportTime < reportIntervalMs) return@addOnSuccessListener
                lastReportTime = now

                val smiling = faces.any {
                    it.smilingProbability != null && it.smilingProbability!! > 0.6f
                }
                val eyesOpen = faces.all {
                    it.leftEyeOpenProbability == null || it.leftEyeOpenProbability!! > 0.3f
                }

                var centerX = -1f
                var centerY = -1f
                if (faces.isNotEmpty()) {
                    val largest = faces.maxByOrNull {
                        it.boundingBox.width().toLong() * it.boundingBox.height().toLong()
                    }
                    if (largest != null && imageWidth > 0 && imageHeight > 0) {
                        centerX = largest.boundingBox.centerX() / imageWidth
                        centerY = largest.boundingBox.centerY() / imageHeight
                    }
                }

                var faceBitmap: Bitmap? = null
                if (captureNextFrame && faces.isNotEmpty()) {
                    captureNextFrame = false
                    try {
                        faceBitmap = image.toBitmap()
                    } catch (_: Exception) {
                        faceBitmap = null
                    }
                }

                val luminance = computeLuminance(image)
                onResult(
                    FaceResult(
                        count = faces.size,
                        smiling = smiling,
                        eyesOpen = eyesOpen,
                        luminance = luminance,
                        faceCenterX = centerX,
                        faceCenterY = centerY,
                        faceBitmap = faceBitmap
                    )
                )
            }
            .addOnCompleteListener {
                processing = false
                image.close()
            }
    }

    private fun computeLuminance(image: ImageProxy): Float {
        return try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val size = buffer.remaining()
            if (size <= 0) return 0.5f
            var sum = 0L
            var count = 0
            val step = maxOf(1, size / 500)
            var i = 0
            while (i < size) {
                sum += buffer.get(i).toInt() and 0xFF
                count++
                i += step
            }
            if (count > 0) (sum.toFloat() / count) / 255f else 0.5f
        } catch (_: Exception) {
            0.5f
        }
    }
}