package com.pla.smartvision

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

/**
 * Menganalisis rata-rata warna di area tengah frame,
 * lalu mengklasifikasikan ke nama warna sederhana.
 * Sekaligus menghitung luminance untuk mode flash otomatis.
 */
class ColorAnalyzer(
    private val onResult: (ColorResult) -> Unit
) : ImageAnalysis.Analyzer {

    data class ColorResult(
        val name: String,
        val hex: String,
        val r: Int,
        val g: Int,
        val b: Int,
        val luminance: Float
    )

    private var lastReportTime = 0L
    private val reportIntervalMs = 1200L

    override fun analyze(image: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            if (now - lastReportTime < reportIntervalMs) return

            val bitmap = image.toBitmap()
            val cx = bitmap.width / 2
            val cy = bitmap.height / 2
            val half = minOf(bitmap.width, bitmap.height) / 5

            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var count = 0L

            var x = cx - half
            while (x <= cx + half) {
                var y = cy - half
                while (y <= cy + half) {
                    if (x in 0 until bitmap.width && y in 0 until bitmap.height) {
                        val p = bitmap.getPixel(x, y)
                        rSum += (p shr 16) and 0xFF
                        gSum += (p shr 8) and 0xFF
                        bSum += p and 0xFF
                        count++
                    }
                    y += 6
                }
                x += 6
            }

            if (count == 0L) return

            val r = (rSum / count).toInt()
            val g = (gSum / count).toInt()
            val b = (bSum / count).toInt()
            val name = classify(r, g, b)
            val luminance = (0.299f * r + 0.587f * g + 0.114f * b) / 255f

            lastReportTime = now
            onResult(
                ColorResult(
                    name,
                    String.format("#%02X%02X%02X", r, g, b),
                    r, g, b,
                    luminance
                )
            )
        } catch (_: Exception) {
            // abaikan frame rusak
        } finally {
            image.close()
        }
    }

    private fun classify(r: Int, g: Int, b: Int): String {
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV(r, g, b, hsv)
        val h = hsv[0]; val s = hsv[1]; val v = hsv[2]
        return when {
            v < 0.12f -> "Hitam"
            s < 0.12f && v > 0.85f -> "Putih"
            s < 0.18f -> "Abu-abu"
            v < 0.30f -> "Gelap"
            h < 15f || h >= 345f -> "Merah"
            h < 40f -> "Oranye"
            h < 65f -> "Kuning"
            h < 150f -> "Hijau"
            h < 190f -> "Cyan"
            h < 250f -> "Biru"
            h < 290f -> "Ungu"
            h < 345f -> "Pink"
            else -> "Tidak diketahui"
        }
    }
}