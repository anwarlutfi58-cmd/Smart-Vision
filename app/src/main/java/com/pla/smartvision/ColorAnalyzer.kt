package com.pla.smartvision

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy

/**
 * Menentukan warna DOMINAN di area tengah frame, bukan rata-rata:
 * warna yang paling banyak muncul di kotak tengah itulah yang
 * diucapkan, supaya hasil rata-rata dua warna tidak menjadi
 * warna yang sebenarnya tidak ada di benda itu.
 * Sekaligus menghitung luminance untuk mode flash otomatis.
 *
 * Nama warna memakai bahasa Indonesia sehari-hari, dengan
 * peningkat kecerahan dari nilai V/S: "muda", "tua", "terang".
 * Warna gelap tetap disebut warnanya ("Merah gelap"), bukan
 * cuma "Gelap". "Gelap" sendiri hanya untuk warna yang memang
 * tidak bisa dikenali.
 */
class ColorAnalyzer(
    private val onResult: (ColorResult) -> Unit,
    private val onError: (() -> Unit)? = null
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
    private val reportIntervalMs = 350L
    private var gagalBerurutan = 0
    private var galatDiumumkan = false

    override fun analyze(image: ImageProxy) {
        try {
            val now = System.currentTimeMillis()
            if (now - lastReportTime < reportIntervalMs) return

            val bitmap = image.toBitmap()
            val cx = bitmap.width / 2
            val cy = bitmap.height / 2
            val half = minOf(bitmap.width, bitmap.height) / 5

            val counts = LinkedHashMap<String, Int>()
            val sums = HashMap<String, LongArray>()
            var lumSum = 0.0
            var count = 0L

            var x = cx - half
            while (x <= cx + half) {
                var y = cy - half
                while (y <= cy + half) {
                    if (x in 0 until bitmap.width && y in 0 until bitmap.height) {
                        val p = bitmap.getPixel(x, y)
                        val r = (p shr 16) and 0xFF
                        val g = (p shr 8) and 0xFF
                        val b = p and 0xFF
                        val name = classify(r, g, b)
                        counts[name] = (counts[name] ?: 0) + 1
                        val sum = sums.getOrPut(name) { longArrayOf(0, 0, 0, 0) }
                        sum.set(0, sum.get(0) + r)
                        sum.set(1, sum.get(1) + g)
                        sum.set(2, sum.get(2) + b)
                        sum.set(3, sum.get(3) + 1)
                        lumSum += 0.299 * r + 0.587 * g + 0.114 * b
                        count++
                    }
                    y += 6
                }
                x += 6
            }

            if (count == 0L) return

            val dominant = counts.maxByOrNull { it.value }?.key ?: return
            val sum = sums[dominant] ?: return
            val n = sum[3]
            val r = (sum[0] / n).toInt()
            val g = (sum[1] / n).toInt()
            val b = (sum[2] / n).toInt()
            val luminance = (lumSum / count / 255.0).toFloat()

            lastReportTime = now
            gagalBerurutan = 0
            onResult(
                ColorResult(
                    dominant,
                    String.format("#%02X%02X%02X", r, g, b),
                    r, g, b,
                    luminance
                )
            )
        } catch (_: Exception) {
            gagalBerurutan++
            if (gagalBerurutan >= 5 && !galatDiumumkan) {
                galatDiumumkan = true
                onError?.invoke()
            }
        } finally {
            image.close()
        }
    }

    private fun classify(r: Int, g: Int, b: Int): String {
        val hsv = FloatArray(3)
        android.graphics.Color.RGBToHSV(r, g, b, hsv)
        val h = hsv[0]
        val s = hsv[1]
        val v = hsv[2]

        // Hitam, putih, abu-abu, krem, dan coklat didahulukan.
        if (v < 0.12f) return "Hitam"
        if (s in 0.04f..0.35f && v > 0.88f && h in 25f..65f) return "Krem"
        if (s < 0.12f) return if (v > 0.85f) "Putih" else "Abu-abu"
        if (h in 10f..40f && s in 0.25f..0.75f && v in 0.20f..0.60f) return "Coklat"

        val base = when {
            h < 15f || h >= 345f -> "Merah"
            h < 40f -> "Oranye"
            h < 55f -> if (s > 0.4f && v > 0.55f) "Emas" else "Kuning"
            h < 70f -> "Kuning"
            h < 150f -> "Hijau"
            h < 190f -> "Toska"
            h < 250f -> "Biru"
            h < 290f -> "Ungu"
            h < 330f -> if (s > 0.65f && v > 0.65f) "Magenta" else "Merah muda"
            else -> "Merah muda"
        }
        // "Merah muda" sudah terang dengan sendirinya.
        if (base == "Merah muda" || base == "Magenta") return base
        val modifier = when {
            v < 0.30f -> "gelap"
            s > 0.65f && v > 0.70f -> "terang"
            v > 0.80f && s < 0.55f -> "muda"
            v < 0.55f -> "tua"
            else -> ""
        }
        if (modifier.isEmpty()) return base
        if (base == "Emas" && modifier == "muda") return base
        return "$base $modifier"
    }
}
