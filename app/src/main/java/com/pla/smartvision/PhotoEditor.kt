package com.pla.smartvision

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min

/**
 * Edit otomatis foto wajah oleh aplikasi sendiri, supaya foto yang
 * tersimpan sudah rapi, berkualitas, dan siap langsung dibagikan —
 * pengguna tunanetra tidak perlu mengedit apa pun.
 *
 * Langkahnya:
 * 1. Putar foto supaya tegak benar sesuai orientasi kamera.
 * 2. Potong rapi berpusat pada wajah (rasio potret 4:5, wajah di
 *    tengah-atas dengan ruang napas di sekelilingnya). Bila kotak
 *    wajah tidak tersedia, foto disimpan utuh tanpa potong.
 * 3. Kecerahan dan kontras otomatis (auto-levels dari persentil
 *    histogram) supaya foto tidak terlalu gelap atau pucat.
 * 4. Keseimbangan warna otomatis (gray-world) supaya warna kulit
 *    dan cahaya tidak kekuningan/kebiruan berlebihan.
 * 5. Sedikit peningkatan saturasi warna dan penajaman ringan —
 *    dijaga halus supaya tidak terlihat palsu.
 *
 * Batas jujur: edit otomatis memperbaiki terang, warna, dan
 * komposisi, tapi tidak bisa membuat foto yang sangat buram jadi
 * tajam atau wajah yang terpotong jadi utuh.
 */
object PhotoEditor {

    /**
     * Mengedit [source]. [rotationDegrees] adalah rotasi frame kamera
     * supaya foto tegak. [faceBox] adalah kotak wajah terbesar dalam
     * koordinat ternormalisasi [0,1] pada gambar yang SUDAH tegak,
     * atau null bila tidak ada.
     */
    fun edit(source: Bitmap, rotationDegrees: Int, faceBox: RectF?): Bitmap {
        var bmp = rotateUpright(source, rotationDegrees)
        if (faceBox != null) {
            cropAroundFace(bmp, faceBox)?.let { bmp = it }
        }
        bmp = enhanceColors(bmp)
        bmp = sharpen(bmp)
        return bmp
    }

    private fun rotateUpright(source: Bitmap, rotationDegrees: Int): Bitmap {
        val deg = ((rotationDegrees % 360) + 360) % 360
        if (deg == 0) return source
        val matrix = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /**
     * Potong 4:5 berpusat pada wajah: wajah kira-kira 45% lebar
     * potongan, titik tengah wajah di 38% dari atas supaya ada ruang
     * napas di atas kepala dan bahu terlihat di bawah.
     * Mengembalikan null bila potongan hampir sama dengan foto utuh.
     */
    private fun cropAroundFace(bmp: Bitmap, faceBox: RectF): Bitmap? {
        val w = bmp.width
        val h = bmp.height
        if (w < 16 || h < 16) return null

        val faceW = faceBox.width() * w
        val faceH = faceBox.height() * h
        if (faceW <= 0f || faceH <= 0f) return null
        val cx = faceBox.centerX() * w
        val cy = faceBox.centerY() * h

        var cropW = faceW / 0.45f
        var cropH = cropW * 1.25f // rasio potret 4:5
        // Pastikan ada ruang untuk kepala + bahu.
        if (cropH < faceH * 2.2f) {
            cropH = faceH * 2.2f
            cropW = cropH * 0.8f
        }
        // Kecilkan menjaga rasio bila melebihi ukuran foto.
        if (cropW > w) {
            cropW = w.toFloat()
            cropH = cropW * 1.25f
        }
        if (cropH > h) {
            cropH = h.toFloat()
            cropW = cropH * 0.8f
        }
        if (cropW >= w * 0.98f && cropH >= h * 0.98f) return null

        val left = (cx - cropW / 2f).coerceIn(0f, w - cropW)
        val top = (cy - cropH * 0.38f).coerceIn(0f, h - cropH)
        val x = left.toInt().coerceIn(0, w - 1)
        val y = top.toInt().coerceIn(0, h - 1)
        val cw = cropW.toInt().coerceIn(1, w - x)
        val ch = cropH.toInt().coerceIn(1, h - y)
        if (cw < 16 || ch < 16) return null
        return Bitmap.createBitmap(bmp, x, y, cw, ch)
    }

    /**
     * White balance gray-world + auto-levels + saturasi ringan
     * dalam satu lintasan piksel. Statistik diambil dari sampel
     * piksel supaya cepat.
     */
    private fun enhanceColors(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        // Statistik dari sampel: rata-rata tiap kanal (gray-world)
        // dan histogram kecerahan (auto-levels persentil).
        var sumR = 0L
        var sumG = 0L
        var sumB = 0L
        var sampled = 0L
        val histogram = IntArray(256)
        val step = max(1, pixels.size / 20000)
        var i = 0
        while (i < pixels.size) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            sumR += r
            sumG += g
            sumB += b
            val lum = (0.299f * r + 0.587f * g + 0.114f * b).toInt().coerceIn(0, 255)
            histogram[lum]++
            sampled++
            i += step
        }
        if (sampled == 0L) return source

        val avgR = sumR.toFloat() / sampled
        val avgG = sumG.toFloat() / sampled
        val avgB = sumB.toFloat() / sampled
        val avgAll = (avgR + avgG + avgB) / 3f
        // Gain dibatasi supaya tidak menggeser warna berlebihan.
        val gainR = if (avgR > 1f) (avgAll / avgR).coerceIn(0.80f, 1.25f) else 1f
        val gainG = if (avgG > 1f) (avgAll / avgG).coerceIn(0.80f, 1.25f) else 1f
        val gainB = if (avgB > 1f) (avgAll / avgB).coerceIn(0.80f, 1.25f) else 1f

        // Auto-levels: rentangkan persentil 1%..99% ke 0..255,
        // penguatan dibatasi supaya noise tidak meledak.
        val lowTarget = sampled / 100
        val highTarget = sampled - sampled / 100
        var lo = 0
        var hi = 255
        var acc = 0L
        for (v in 0..255) {
            acc += histogram[v]
            if (acc >= lowTarget) {
                lo = v
                break
            }
        }
        acc = 0L
        for (v in 255 downTo 0) {
            acc += histogram[v]
            if (acc >= sampled - highTarget) {
                hi = v
                break
            }
        }
        val levelScale = if (hi - lo >= 40) {
            min(255f / (hi - lo), 1.6f)
        } else {
            1f
        }
        val levelOffset = if (levelScale > 1f) -lo * levelScale else 0f

        val saturation = 1.12f
        for (idx in pixels.indices) {
            val p = pixels[idx]
            var r = (((p shr 16) and 0xFF) * gainR) * levelScale + levelOffset
            var g = (((p shr 8) and 0xFF) * gainG) * levelScale + levelOffset
            var b = ((p and 0xFF) * gainB) * levelScale + levelOffset
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            r = lum + (r - lum) * saturation
            g = lum + (g - lum) * saturation
            b = lum + (b - lum) * saturation
            pixels[idx] = (p and 0xFF000000.toInt()) or
                (clamp255(r) shl 16) or (clamp255(g) shl 8) or clamp255(b)
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    /** Penajaman ringan 3x3 (kernel jumlah 1,0). */
    private fun sharpen(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 3 || h < 3) return source
        val src = IntArray(w * h)
        source.getPixels(src, 0, w, 0, 0, w, h)
        val dst = src.copyOf()
        val center = 1.6f
        val side = -0.15f
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = src[idx]
                val up = src[idx - w]
                val down = src[idx + w]
                val left = src[idx - 1]
                val right = src[idx + 1]
                val r = ((c shr 16) and 0xFF) * center +
                    (((up shr 16) and 0xFF) + ((down shr 16) and 0xFF) +
                        ((left shr 16) and 0xFF) + ((right shr 16) and 0xFF)) * side
                val g = ((c shr 8) and 0xFF) * center +
                    (((up shr 8) and 0xFF) + ((down shr 8) and 0xFF) +
                        ((left shr 8) and 0xFF) + ((right shr 8) and 0xFF)) * side
                val b = (c and 0xFF) * center +
                    ((up and 0xFF) + (down and 0xFF) +
                        (left and 0xFF) + (right and 0xFF)) * side
                dst[idx] = (c and 0xFF000000.toInt()) or
                    (clamp255(r) shl 16) or (clamp255(g) shl 8) or clamp255(b)
            }
        }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(dst, 0, w, 0, 0, w, h)
        return out
    }

    private fun clamp255(v: Float): Int = v.toInt().coerceIn(0, 255)
}
