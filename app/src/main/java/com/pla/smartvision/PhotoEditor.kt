package com.pla.smartvision

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import kotlin.math.max
import kotlin.math.min

/**
 * Edit otomatis foto wajah oleh aplikasi sendiri, sebagus mungkin,
 * supaya foto yang tersimpan sudah rapi, berkualitas, dan siap
 * langsung dibagikan — pengguna tunanetra tidak perlu mengedit
 * apa pun.
 *
 * Langkahnya:
 * 1. Putar foto supaya tegak benar sesuai orientasi kamera.
 * 2. Potong rapi berpusat pada wajah (rasio potret 4:5, wajah di
 *    tengah-atas dengan ruang napas pas). Bila kotak wajah tidak
 *    tersedia, foto disimpan utuh tanpa potong.
 * 3. Kecerahan diukur dari WAJAH (face-aware exposure): wajah harus
 *    terang dan jelas, bukan latarnya yang menentukan.
 * 4. Keseimbangan warna otomatis (gray-world, dibatasi halus) dan
 *    kurva kontras lembut; saturasi hidup tapi wajar, dan warna
 *    kulit dijaga tetap alami (tidak jadi oranye atau pucat).
 * 5. Kurangi noise bila cahaya kurang, lalu pertajam dengan halus,
 *    supaya hasil akhir terasa seperti foto yang sudah diedit orang.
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
        var boxInBmp: RectF? = faceBox
        if (faceBox != null) {
            val cropped = cropAroundFace(bmp, faceBox)
            if (cropped != null) {
                bmp = cropped.first
                boxInBmp = cropped.second
            }
        }
        bmp = enhanceColors(bmp, boxInBmp)
        bmp = denoiseAndSharpen(bmp)
        return bmp
    }

    private fun rotateUpright(source: Bitmap, rotationDegrees: Int): Bitmap {
        val deg = ((rotationDegrees % 360) + 360) % 360
        if (deg == 0) return source
        val matrix = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /**
     * Potong 4:5 berpusat pada wajah: wajah kira-kira 42% lebar
     * potongan, titik tengah wajah di 38% dari atas supaya ada ruang
     * napas di atas kepala dan bahu terlihat di bawah.
     * Mengembalikan bitmap hasil potong beserta kotak wajah dalam
     * koordinat ternormalisasi bitmap hasil potong, atau null bila
     * potongan hampir sama dengan foto utuh.
     */
    private fun cropAroundFace(bmp: Bitmap, faceBox: RectF): Pair<Bitmap, RectF>? {
        val w = bmp.width
        val h = bmp.height
        if (w < 16 || h < 16) return null

        val faceW = faceBox.width() * w
        val faceH = faceBox.height() * h
        if (faceW <= 0f || faceH <= 0f) return null
        val cx = faceBox.centerX() * w
        val cy = faceBox.centerY() * h

        var cropW = faceW / 0.42f
        var cropH = cropW * 1.25f // rasio potret 4:5
        // Pastikan ada ruang untuk kepala + bahu.
        if (cropH < faceH * 2.3f) {
            cropH = faceH * 2.3f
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

        val cropped = Bitmap.createBitmap(bmp, x, y, cw, ch)
        val boxInCrop = RectF(
            ((faceBox.left * w - x) / cw).coerceIn(0f, 1f),
            ((faceBox.top * h - y) / ch).coerceIn(0f, 1f),
            ((faceBox.right * w - x) / cw).coerceIn(0f, 1f),
            ((faceBox.bottom * h - y) / ch).coerceIn(0f, 1f)
        )
        return Pair(cropped, boxInCrop)
    }

    /**
     * Warna sebagus mungkin dalam satu lintasan piksel:
     * white balance gray-world halus, kecerahan diukur dari wajah,
     * auto-levels, kurva kontras lembut (S-curve), dan saturasi
     * hidup dengan perlindungan warna kulit.
     */
    private fun enhanceColors(source: Bitmap, faceBox: RectF?): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        // Statistik dari sampel: rata-rata tiap kanal (gray-world),
        // histogram kecerahan (auto-levels), dan kecerahan wajah.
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
        // Gain dibatasi halus supaya warna kulit tetap alami.
        val gainR = if (avgR > 1f) (avgAll / avgR).coerceIn(0.85f, 1.18f) else 1f
        val gainG = if (avgG > 1f) (avgAll / avgG).coerceIn(0.85f, 1.18f) else 1f
        val gainB = if (avgB > 1f) (avgAll / avgB).coerceIn(0.85f, 1.18f) else 1f

        // Kecerahan wajah: ukur di bagian dalam kotak wajah
        // (disusutkan 20% tiap sisi supaya latar tidak ikut).
        // Target wajah terang dan jelas di sekitar 0,55.
        var exposure = 1f
        if (faceBox != null) {
            val insetX = faceBox.width() * 0.20f
            val insetY = faceBox.height() * 0.20f
            val fx0 = ((faceBox.left + insetX) * w).toInt().coerceIn(0, w - 1)
            val fy0 = ((faceBox.top + insetY) * h).toInt().coerceIn(0, h - 1)
            val fx1 = ((faceBox.right - insetX) * w).toInt().coerceIn(fx0 + 1, w)
            val fy1 = ((faceBox.bottom - insetY) * h).toInt().coerceIn(fy0 + 1, h)
            var faceSum = 0L
            var faceCount = 0L
            val fStepX = max(1, (fx1 - fx0) / 40)
            val fStepY = max(1, (fy1 - fy0) / 40)
            var fy = fy0
            while (fy < fy1) {
                var fx = fx0
                while (fx < fx1) {
                    val p = pixels[fy * w + fx]
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    faceSum += (0.299f * r + 0.587f * g + 0.114f * b).toLong()
                    faceCount++
                    fx += fStepX
                }
                fy += fStepY
            }
            if (faceCount > 0) {
                val faceLum = faceSum.toFloat() / faceCount // 0..255
                if (faceLum > 5f) {
                    exposure = (140f / faceLum).coerceIn(0.75f, 1.80f)
                }
            }
        }

        // Auto-levels: rentangkan persentil 1%..99% ke 0..255,
        // penguatan dibatasi supaya noise tidak meledak.
        val lowTarget = sampled / 100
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
            if (acc >= sampled - lowTarget) {
                hi = v
                break
            }
        }
        val levelScale = if (hi - lo >= 40) {
            min(255f / (hi - lo), 1.5f)
        } else {
            1f
        }
        val levelOffset = if (levelScale > 1f) -lo * levelScale else 0f

        for (idx in pixels.indices) {
            val p = pixels[idx]
            var r = (((p shr 16) and 0xFF) * gainR * exposure) * levelScale + levelOffset
            var g = (((p shr 8) and 0xFF) * gainG * exposure) * levelScale + levelOffset
            var b = ((p and 0xFF) * gainB * exposure) * levelScale + levelOffset
            // Kurva kontras lembut (S-curve halus).
            r = sCurve(r)
            g = sCurve(g)
            b = sCurve(b)
            // Saturasi hidup tapi wajar; warna kulit dilindungi
            // supaya tidak jadi oranye atau pucat.
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val isSkin = r > g && g > b && r > 90f && (r - b) in 15f..95f
            val saturation = if (isSkin) 1.04f else 1.14f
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

    /** S-curve halus: campuran linear dan smoothstep. */
    private fun sCurve(v: Float): Float {
        val t = (v / 255f).coerceIn(0f, 1f)
        val s = t * t * (3f - 2f * t)
        return 255f * (t * 0.72f + s * 0.28f)
    }

    /**
     * Kurangi noise lalu pertajam halus (unsharp mask).
     * Foto gelap (cahaya kurang) noise-nya lebih banyak, jadi
     * peredaman lebih kuat dan penajaman lebih lembut; foto terang
     * peredaman tipis dan penajaman lebih terasa.
     */
    private fun denoiseAndSharpen(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 3 || h < 3) return source
        val src = IntArray(w * h)
        source.getPixels(src, 0, w, 0, 0, w, h)

        // Kecerahan rata-rata untuk menentukan kekuatan.
        var sum = 0L
        var sampled = 0L
        val step = max(1, src.size / 10000)
        var i = 0
        while (i < src.size) {
            val p = src[i]
            sum += ((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)
            sampled++
            i += step
        }
        val meanLum = if (sampled > 0) sum.toFloat() / (sampled * 3) else 128f
        val denoiseBlend = when {
            meanLum < 70f -> 0.45f
            meanLum < 110f -> 0.30f
            else -> 0.15f
        }
        val sharpenAmount = when {
            meanLum < 70f -> 0.45f
            meanLum < 110f -> 0.60f
            else -> 0.75f
        }

        // Versi buram 3x3 (box blur) sebagai dasar peredaman
        // dan unsharp mask.
        val blur = src.copyOf()
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                var sr = 0
                var sg = 0
                var sb = 0
                for (dy in -1..1) {
                    val r0 = idx + dy * w
                    for (dx in -1..1) {
                        val p = src[r0 + dx]
                        sr += (p shr 16) and 0xFF
                        sg += (p shr 8) and 0xFF
                        sb += p and 0xFF
                    }
                }
                blur[idx] = (src[idx] and 0xFF000000.toInt()) or
                    ((sr / 9) shl 16) or ((sg / 9) shl 8) or (sb / 9)
            }
        }

        val dst = src.copyOf()
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = src[idx]
                val bl = blur[idx]
                // Dasar hasil peredaman noise, lalu detail
                // ditambahkan kembali dengan halus.
                val baseR = mix((c shr 16) and 0xFF, (bl shr 16) and 0xFF, denoiseBlend)
                val baseG = mix((c shr 8) and 0xFF, (bl shr 8) and 0xFF, denoiseBlend)
                val baseB = mix(c and 0xFF, bl and 0xFF, denoiseBlend)
                val r = baseR + sharpenAmount * (baseR - ((bl shr 16) and 0xFF))
                val g = baseG + sharpenAmount * (baseG - ((bl shr 8) and 0xFF))
                val b = baseB + sharpenAmount * (baseB - (bl and 0xFF))
                dst[idx] = (c and 0xFF000000.toInt()) or
                    (clamp255(r) shl 16) or (clamp255(g) shl 8) or clamp255(b)
            }
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(dst, 0, w, 0, 0, w, h)
        return out
    }

    private fun mix(a: Int, b: Int, t: Float): Float = a + (b - a) * t

    private fun clamp255(v: Float): Int = v.toInt().coerceIn(0, 255)
}
