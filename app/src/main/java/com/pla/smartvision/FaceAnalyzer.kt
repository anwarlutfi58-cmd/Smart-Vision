package com.pla.smartvision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import java.io.Closeable

/**
 * Mendeteksi wajah memakai detektor PLA sendiri
 * ([PlaFaceDetector], BlazeFace tertanam, tanpa ML Kit dan
 * tanpa internet).
 * - Menghitung luminance untuk mode flash otomatis.
 * - Mengembalikan posisi tengah wajah terbesar (normalized)
 *   untuk logika "foto sekali per posisi".
 * - Bisa menangkap bitmap frame yang sama saat wajah terdeteksi
 *   (captureNextFrame = true); bitmap masih orientasi mentah
 *   kamera, [FaceResult.rotationDegrees] yang menegakkannya.
 *
 * Senyum dan mata terbuka TIDAK lagi dinilai: detektor baru
 * hanya memberi kotak dan enam titik kunci kasar (satu titik
 * per mata, satu titik mulut), yang tidak cukup untuk
 * menyimpulkan senyum atau mata tertutup dengan jujur. Fitur
 * itu menunggu pengklasifikasi kecil buatan sendiri di atas
 * potongan wajah; sampai saat itu aplikasi tidak mengucapkannya
 * daripada mengarang.
 */
class FaceAnalyzer(
    context: Context,
    private val onResult: (FaceResult) -> Unit,
    private val onError: (() -> Unit)? = null
) : ImageAnalysis.Analyzer, Closeable {

    data class FaceResult(
        val count: Int,
        val luminance: Float,
        val faceCenterX: Float = -1f,   // normalized [0,1], -1 jika tidak ada wajah
        val faceCenterY: Float = -1f,
        val faceBitmap: Bitmap? = null,
        // Kotak wajah terbesar, ternormalisasi [0,1] pada gambar
        // yang sudah tegak (setelah rotasi kamera diterapkan).
        val faceBox: RectF? = null,
        // Rotasi frame kamera supaya foto tegak benar.
        val rotationDegrees: Int = 0
    )

    @Volatile var captureNextFrame: Boolean = false

    private val detector = PlaFaceDetector(context)

    private var lastReportTime = 0L
    private val reportIntervalMs = 500L
    @Volatile private var closed = false
    private var gagalBerurutan = 0
    private var galatDiumumkan = false

    override fun analyze(image: ImageProxy) {
        if (closed) {
            image.close()
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastReportTime < reportIntervalMs) {
            image.close()
            return
        }
        lastReportTime = now
        try {
            val luminance = computeLuminance(image)
            val rotation = image.imageInfo.rotationDegrees
            val bitmap = try {
                image.toBitmap()
            } catch (_: Exception) {
                null
            }
            val faces = if (bitmap != null) {
                detector.detect(bitmap, rotation)
            } else {
                emptyList()
            }
            val largest = faces.maxByOrNull { it.area }

            var faceBitmap: Bitmap? = null
            if (captureNextFrame && faces.isNotEmpty() && bitmap != null) {
                captureNextFrame = false
                faceBitmap = bitmap
            }

            gagalBerurutan = 0
            onResult(
                FaceResult(
                    count = faces.size,
                    luminance = luminance,
                    faceCenterX = largest?.centerX ?: -1f,
                    faceCenterY = largest?.centerY ?: -1f,
                    faceBitmap = faceBitmap,
                    faceBox = largest?.let {
                        RectF(it.left, it.top, it.right, it.bottom)
                    },
                    rotationDegrees = rotation
                )
            )
        } catch (_: Exception) {
            // Satu frame gagal tidak boleh mematikan mode wajah;
            // frame berikutnya dicoba lagi. Kegagalan menetap
            // diumumkan sekali, tidak diam selamanya.
            gagalBerurutan++
            if (gagalBerurutan >= 3 && !galatDiumumkan) {
                galatDiumumkan = true
                onError?.invoke()
            }
        } finally {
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

    override fun close() {
        if (closed) return
        closed = true
        detector.close()
    }
}
