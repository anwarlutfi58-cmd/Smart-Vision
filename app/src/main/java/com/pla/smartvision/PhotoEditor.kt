package com.pla.smartvision

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.RectF
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Pipa Edit PLA: edit otomatis foto wajah oleh aplikasi sendiri,
 * sebagus mungkin, supaya foto yang tersimpan sudah rapi,
 * berkualitas, dan siap langsung dibagikan — pengguna tunanetra
 * tidak perlu mengedit apa pun.
 *
 * Dirancang dari hasil belajar pengolahan foto profesional
 * (catatan belajar 03) dan kebutuhan tunanetra:
 * - Wajah adalah raja: kecerahan diukur dari wajah dengan pita
 *   target kulit (bukan satu angka untuk semua), digeser sebagian
 *   saja supaya kulit sawo matang tidak dipudarkan.
 * - Kurva tone sekali jalan: paparan di ruang linear, bahu
 *   highlight supaya langit/dinding terang tidak pecah putih,
 *   kurva S lembut untuk kontras.
 * - Melawan cahaya (wajah gelap, latar terang) ditangani tone
 *   lokal dasar/detail supaya wajah terangkat tanpa latar pecah.
 * - White balance korektif lembut (shades of gray) terbatas,
 *   dengan perlindungan kulit; dilewati bila tebakannya ekstrem.
 * - Potong komposisi aman: mata di sepertiga atas, ruang kepala
 *   pas, dagu dan rambut tidak terpotong; bila ragu lebih longgar.
 * - Vibrance lembut melindungi kulit, denoise kroma, penajaman
 *   terang berambang di akhir.
 *
 * Semua buatan sendiri di HP: Kotlin murni, tanpa internet,
 * tanpa Google, tanpa pustaka tambahan. Kotak wajah datang dari
 * detektor yang ada; pipa ini hanya butuh kotaknya.
 */
object PhotoEditor {

    // Tabel sRGB <-> linear supaya cepat dan persis.
    private val SRGB_TO_LINEAR = FloatArray(256) { i ->
        val c = i / 255f
        if (c <= 0.04045f) c / 12.92f
        else ((c + 0.055f) / 1.055f).pow(2.4f)
    }
    private val LINEAR_TO_SRGB = IntArray(4097) { i ->
        val v = i / 4096f
        val c = if (v <= 0.0031308f) 12.92f * v
        else 1.055f * v.pow(1f / 2.4f) - 0.055f
        (c * 255f + 0.5f).toInt().coerceIn(0, 255)
    }

    private fun linearToSrgb255(v: Float): Int {
        if (v <= 0f) return 0
        if (v >= 1f) return 255
        return LINEAR_TO_SRGB[(v * 4096f).toInt()]
    }

    private fun srgb01ToLinear(c: Float): Float {
        return if (c <= 0.04045f) c / 12.92f
        else ((c + 0.055f) / 1.055f).pow(2.4f)
    }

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
            val cropped = cropSafe(bmp, faceBox)
            if (cropped != null) {
                bmp = cropped.first
                boxInBmp = cropped.second
            }
        }
        bmp = limitSize(bmp, 2560)
        bmp = enhance(bmp, boxInBmp)
        bmp = finish(bmp)
        return bmp
    }

    fun rotateUpright(source: Bitmap, rotationDegrees: Int): Bitmap {
        val deg = ((rotationDegrees % 360) + 360) % 360
        if (deg == 0) return source
        val matrix = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
    }

    /** Sisi panjang dibatasi supaya pipa cepat dan berkas wajar. */
    private fun limitSize(bmp: Bitmap, maxSide: Int): Bitmap {
        val w = bmp.width
        val h = bmp.height
        val longest = max(w, h)
        if (longest <= maxSide) return bmp
        val scale = maxSide.toFloat() / longest
        return Bitmap.createScaledBitmap(
            bmp,
            max(1, (w * scale).toInt()),
            max(1, (h * scale).toInt()),
            true
        )
    }

    /**
     * Potong komposisi aman 4:5 dari kotak wajah.
     * Kotak deteksi biasanya dahi-dagu, jadi diperluas dulu:
     * atas untuk rambut + ruang kepala, bawah untuk leher-bahu,
     * samping untuk napas. Mata ditaruh di sepertiga atas.
     * Jendela potong wajib memuat perluasan itu; bila tidak muat
     * di foto, jendela digeser, wajah tidak pernah dipotong.
     * Mengembalikan bitmap potong + kotak wajah ternormalisasi
     * di dalamnya, atau null bila potongan hampir sama foto utuh.
     */
    private fun cropSafe(bmp: Bitmap, faceBox: RectF): Pair<Bitmap, RectF>? {
        val w = bmp.width
        val h = bmp.height
        if (w < 16 || h < 16) return null

        val faceL = faceBox.left * w
        val faceT = faceBox.top * h
        val faceR = faceBox.right * w
        val faceB = faceBox.bottom * h
        val faceW = faceR - faceL
        val faceH = faceB - faceT
        if (faceW <= 0f || faceH <= 0f) return null

        // Perluasan aman: rambut+ruang kepala, bahu, napas samping.
        val expL = faceL - faceW * 0.60f
        val expR = faceR + faceW * 0.60f
        val expT = faceT - faceH * 0.50f
        val expB = faceB + faceH * 1.25f
        val expW = expR - expL
        val expH = expB - expT

        // Rasio potret 4:5 yang memuat seluruh perluasan.
        var cropW = max(expW, expH * 0.8f)
        var cropH = cropW * 1.25f
        // Kecilkan menjaga rasio bila melebihi ukuran foto.
        if (cropW > w) {
            cropW = w.toFloat()
            cropH = cropW * 1.25f
        }
        if (cropH > h) {
            cropH = h.toFloat()
            cropW = cropH * 0.8f
        }
        // Wajah sendiri harus muat; kalau tidak, jangan potong.
        if (cropW < faceW || cropH < faceH) return null
        if (cropW >= w * 0.98f && cropH >= h * 0.98f) return null

        // Posisi: tengah mendatar; mata (kira-kira 38% dari atas
        // kotak wajah) di sepertiga atas potongan. Lalu dijepit
        // supaya perluasan aman tetap di dalam jendela sebisa
        // mungkin dan jendela tetap di dalam foto.
        val eyeY = faceT + faceH * 0.38f
        var left = (faceL + faceR) / 2f - cropW / 2f
        var top = eyeY - cropH / 3f
        // Rentang jepit tidak boleh terbalik. Pada selfie dekat,
        // perluasan aman lebih lebar daripada jendela potong;
        // dalam keadaan itu wajah sendiri yang wajib muat dan
        // perluasan dipakai sebisa mungkin, bukan galat.
        val kiriMin = minOf(expR - cropW, expL)
        val kiriMaks = maxOf(expR - cropW, expL)
        val atasMin = minOf(expB - cropH, expT)
        val atasMaks = maxOf(expB - cropH, expT)
        left = left.coerceIn(kiriMin, kiriMaks)
        top = top.coerceIn(atasMin, atasMaks)
        // Wajah sendiri tidak boleh terpotong.
        left = left.coerceIn(faceR - cropW, faceL)
        top = top.coerceIn(faceB - cropH, faceT)
        left = left.coerceIn(0f, max(0f, w - cropW))
        top = top.coerceIn(0f, max(0f, h - cropH))

        val x = left.toInt().coerceIn(0, w - 1)
        val y = top.toInt().coerceIn(0, h - 1)
        val cw = cropW.toInt().coerceIn(1, w - x)
        val ch = cropH.toInt().coerceIn(1, h - y)
        if (cw < 16 || ch < 16) return null

        val cropped = Bitmap.createBitmap(bmp, x, y, cw, ch)
        val boxInCrop = RectF(
            ((faceL - x) / cw).coerceIn(0f, 1f),
            ((faceT - y) / ch).coerceIn(0f, 1f),
            ((faceR - x) / cw).coerceIn(0f, 1f),
            ((faceB - y) / ch).coerceIn(0f, 1f)
        )
        return Pair(cropped, boxInCrop)
    }

    /** Persentil dari histogram 256 bin nilai 0..1. */
    private fun percentile(hist: IntArray, total: Long, q: Float): Float {
        if (total <= 0L) return 0f
        val target = (total * q).toLong().coerceIn(1L, total)
        var acc = 0L
        for (v in 0..255) {
            acc += hist[v]
            if (acc >= target) return v / 255f
        }
        return 1f
    }

    /**
     * Kurva tone sekali jalan pada luminansi linear [v] yang sudah
     * dikalikan penguatan paparan: bahu highlight lembut (lutut
     * makin rendah bila paparan diangkat, supaya terang tidak
     * pecah) lalu kurva S lembut di ruang sRGB.
     */
    private fun tone(v: Float, expGain: Float): Float {
        val knee = (0.85f / sqrt(expGain)).coerceIn(0.45f, 0.85f)
        val t = if (v <= knee) {
            v
        } else {
            val u = v - knee
            knee + (1f - knee) * u / (u + (1f - knee))
        }
        var s = if (t <= 0.0031308f) 12.92f * t
        else 1.055f * t.pow(1f / 2.4f) - 0.055f
        s = (s + 0.25f * s * (1f - s) * (s - 0.5f)).coerceIn(0f, 1f)
        return srgb01ToLinear(s)
    }

    /** Blur kotak terpisah dengan jumlah berjalan, O(1) per piksel. */
    private fun boxBlur(src: FloatArray, w: Int, h: Int, radius: Int): FloatArray {
        val tmp = FloatArray(src.size)
        val out = FloatArray(src.size)
        val win = radius * 2 + 1
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (x in -radius..radius) {
                sum += src[row + x.coerceIn(0, w - 1)]
            }
            for (x in 0 until w) {
                tmp[row + x] = sum / win
                val xOut = (x - radius).coerceIn(0, w - 1)
                val xIn = (x + radius + 1).coerceIn(0, w - 1)
                sum += src[row + xIn] - src[row + xOut]
            }
        }
        for (x in 0 until w) {
            var sum = 0f
            for (y in -radius..radius) {
                sum += tmp[y.coerceIn(0, h - 1) * w + x]
            }
            for (y in 0 until h) {
                out[y * w + x] = sum / win
                val yOut = (y - radius).coerceIn(0, h - 1)
                val yIn = (y + radius + 1).coerceIn(0, h - 1)
                sum += tmp[yIn * w + x] - tmp[yOut * w + x]
            }
        }
        return out
    }

    /**
     * Inti pipa: analisis sampel kecil, white balance korektif,
     * paparan wajah pita target, kurva tone sekali jalan (lokal
     * bila melawan cahaya), vibrance pelindung kulit. Satu
     * lintasan penerapan di ruang linear, warna dijaga dengan
     * menskalakan RGB menurut perbandingan luminansi.
     */
    private fun enhance(source: Bitmap, faceBox: RectF?): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= 0 || h <= 0) return source
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        // ---------- Analisis dari sampel ----------
        val step = max(1, pixels.size / 20000)
        val histAll = IntArray(256)
        var sampled = 0L
        // Shades of gray p=6 di linear, buang gelap dan pecah.
        var sumPowR = 0.0
        var sumPowG = 0.0
        var sumPowB = 0.0
        var wbCount = 0L
        var i = 0
        while (i < pixels.size) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val yp = (0.2126f * r + 0.7152f * g + 0.0722f * b).toInt().coerceIn(0, 255)
            histAll[yp]++
            sampled++
            if (max(r, max(g, b)) < 250 && min(r, min(g, b)) > 8) {
                val lr = SRGB_TO_LINEAR[r].toDouble()
                val lg = SRGB_TO_LINEAR[g].toDouble()
                val lb = SRGB_TO_LINEAR[b].toDouble()
                sumPowR += lr * lr * lr * lr * lr * lr
                sumPowG += lg * lg * lg * lg * lg * lg
                sumPowB += lb * lb * lb * lb * lb * lb
                wbCount++
            }
            i += step
        }
        if (sampled == 0L) return source
        val medianAll = percentile(histAll, sampled, 0.50f)
        val p90 = percentile(histAll, sampled, 0.90f)

        // ---------- Ukur wajah (susut 20% tiap sisi) ----------
        var faceP65: Float? = null
        var faceMedian: Float? = null
        var faceMeanR = 0f
        var faceMeanG = 0f
        var faceMeanB = 0f
        if (faceBox != null) {
            val insetX = faceBox.width() * 0.20f
            val insetY = faceBox.height() * 0.20f
            val fx0 = ((faceBox.left + insetX) * w).toInt().coerceIn(0, w - 1)
            val fy0 = ((faceBox.top + insetY) * h).toInt().coerceIn(0, h - 1)
            val fx1 = ((faceBox.right - insetX) * w).toInt().coerceIn(fx0 + 1, w)
            val fy1 = ((faceBox.bottom - insetY) * h).toInt().coerceIn(fy0 + 1, h)
            val histFace = IntArray(256)
            var faceCount = 0L
            var sumR = 0L
            var sumG = 0L
            var sumB = 0L
            val fStepX = max(1, (fx1 - fx0) / 60)
            val fStepY = max(1, (fy1 - fy0) / 60)
            var fy = fy0
            while (fy < fy1) {
                var fx = fx0
                while (fx < fx1) {
                    val p = pixels[fy * w + fx]
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    val yp = (0.2126f * r + 0.7152f * g + 0.0722f * b)
                        .toInt().coerceIn(0, 255)
                    histFace[yp]++
                    faceCount++
                    sumR += r
                    sumG += g
                    sumB += b
                    fx += fStepX
                }
                fy += fStepY
            }
            if (faceCount > 0) {
                faceP65 = percentile(histFace, faceCount, 0.65f)
                faceMedian = percentile(histFace, faceCount, 0.50f)
                faceMeanR = sumR.toFloat() / faceCount
                faceMeanG = sumG.toFloat() / faceCount
                faceMeanB = sumB.toFloat() / faceCount
            }
        }

        // ---------- Paparan pita target kulit ----------
        val bandLo: Float
        val bandHi: Float
        val move: Float
        val evMin: Float
        val evMax: Float
        val current: Float
        if (faceP65 != null) {
            bandLo = 0.38f; bandHi = 0.55f; move = 0.80f
            evMin = -1.0f; evMax = 1.5f; current = faceP65
        } else {
            bandLo = 0.35f; bandHi = 0.45f; move = 0.45f
            evMin = -0.7f; evMax = 0.7f; current = medianAll
        }
        var ev = 0f
        if (current < bandLo && current > 0.01f) {
            ev = (ln(srgb01ToLinear(bandLo) / srgb01ToLinear(current)) / ln(2f)) * move
        } else if (current > bandHi) {
            ev = (ln(srgb01ToLinear(bandHi) / srgb01ToLinear(current)) / ln(2f)) * move
        }
        ev = ev.coerceIn(evMin, evMax)
        val expGain = 2f.pow(ev)

        // ---------- White balance korektif lembut ----------
        var gainR = 1f
        var gainB = 1f
        if (wbCount > 100) {
            val eR = (sumPowR / wbCount).pow(1.0 / 6.0).toFloat()
            val eG = (sumPowG / wbCount).pow(1.0 / 6.0).toFloat()
            val eB = (sumPowB / wbCount).pow(1.0 / 6.0).toFloat()
            if (eR > 0.0001f && eG > 0.0001f && eB > 0.0001f) {
                val rawR = eG / eR
                val rawB = eG / eB
                val rawMax = max(rawR, rawB)
                val rawMin = min(rawR, rawB)
                // Tebakan ekstrem = pemandangan satu warna; lewati.
                if (rawMax < 2.4f && rawMin > 0.45f) {
                    var partial = if (rawMax < 1.6f) 0.60f else 0.45f
                    // Perlindungan kulit: kulit tidak boleh jadi hijau.
                    repeat(4) {
                        gainR = (1f + (rawR - 1f) * partial).coerceIn(0.80f, 1.25f)
                        gainB = (1f + (rawB - 1f) * partial).coerceIn(0.80f, 1.25f)
                        if (faceP65 == null) return@repeat
                        val skinR = SRGB_TO_LINEAR[faceMeanR.toInt().coerceIn(0, 255)] * gainR
                        val skinG = SRGB_TO_LINEAR[faceMeanG.toInt().coerceIn(0, 255)]
                        if (skinG <= skinR * 1.02f) return@repeat
                        partial *= 0.6f
                    }
                    gainR = (1f + (rawR - 1f) * partial).coerceIn(0.80f, 1.25f)
                    gainB = (1f + (rawB - 1f) * partial).coerceIn(0.80f, 1.25f)
                }
            }
        }

        // ---------- Deteksi melawan cahaya ----------
        var backlight = false
        if (faceBox != null && faceMedian != null && faceMedian > 0.01f) {
            val diffEv = ln(srgb01ToLinear(p90) / srgb01ToLinear(faceMedian)) / ln(2f)
            val faceArea = faceBox.width() * faceBox.height()
            backlight = diffEv > 1.6f && faceArea < 0.35f
        }

        // ---------- Luminansi linear sesudah white balance ----------
        val yLin = FloatArray(pixels.size)
        for (idx in pixels.indices) {
            val p = pixels[idx]
            val lr = SRGB_TO_LINEAR[(p shr 16) and 0xFF] * gainR
            val lg = SRGB_TO_LINEAR[(p shr 8) and 0xFF]
            val lb = SRGB_TO_LINEAR[p and 0xFF] * gainB
            yLin[idx] = 0.2126f * lr + 0.7152f * lg + 0.0722f * lb
        }
        val yOut = FloatArray(pixels.size)
        if (backlight) {
            // Tone lokal: mampatkan lapisan dasar, detail utuh.
            val radius = max(8, min(w, h) / 24)
            val base = boxBlur(yLin, w, h, radius)
            for (idx in pixels.indices) {
                val detail = yLin[idx] - base[idx]
                yOut[idx] = max(0f, tone(base[idx] * expGain, expGain) + detail * 0.9f)
            }
        } else {
            for (idx in pixels.indices) {
                yOut[idx] = tone(yLin[idx] * expGain, expGain)
            }
        }

        // ---------- Terapkan: skala warna, vibrance, gamut ----------
        for (idx in pixels.indices) {
            val p = pixels[idx]
            val scale = if (yLin[idx] > 0.00001f) yOut[idx] / yLin[idx] else 1f
            var r = linearToSrgb255(SRGB_TO_LINEAR[(p shr 16) and 0xFF] * gainR * scale).toFloat()
            var g = linearToSrgb255(SRGB_TO_LINEAR[(p shr 8) and 0xFF] * scale).toFloat()
            var b = linearToSrgb255(SRGB_TO_LINEAR[p and 0xFF] * gainB * scale).toFloat()

            // Vibrance: naikkan yang kusam, lindungi kulit dan
            // daerah nyaris putih.
            val lum = 0.299f * r + 0.587f * g + 0.114f * b
            val mx = max(r, max(g, b))
            val mn = min(r, min(g, b))
            val sat = if (mx > 1f) (mx - mn) / mx else 0f
            val isSkin = r > g && g > b && r > 90f && (r - b) in 15f..95f
            val fade = ((235f - lum) / 60f).coerceIn(0f, 1f)
            val vib = if (isSkin) 1.03f else 1f + 0.16f * (1f - sat) * fade
            r = lum + (r - lum) * vib
            g = lum + (g - lum) * vib
            b = lum + (b - lum) * vib

            // Jaga gamut tanpa memecah kanal: skala ketiganya.
            val m = max(r, max(g, b))
            if (m > 252f) {
                val k = 252f / m
                r *= k; g *= k; b *= k
            }
            pixels[idx] = (p and 0xFF000000.toInt()) or
                (clamp255(r) shl 16) or (clamp255(g) shl 8) or clamp255(b)
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(pixels, 0, w, 0, 0, w, h)
        return out
    }

    /**
     * Sentuhan akhir: denoise kroma (warna) yang lebih kuat saat
     * gelap, lalu penajaman terang unsharp berambang supaya kulit
     * rata dan langit tidak ikut bernoise. Terakhir, sesudah
     * ukuran akhir ditentukan.
     */
    private fun finish(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        if (w < 3 || h < 3) return source
        val src = IntArray(w * h)
        source.getPixels(src, 0, w, 0, 0, w, h)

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
        val chromaBlend = when {
            meanLum < 70f -> 0.55f
            meanLum < 110f -> 0.40f
            else -> 0.25f
        }
        val sharpenAmount = when {
            meanLum < 70f -> 0.45f
            meanLum < 110f -> 0.55f
            else -> 0.65f
        }

        // Pisahkan terang (Y) dan kroma (Cb, Cr).
        val yArr = FloatArray(src.size)
        val cbArr = FloatArray(src.size)
        val crArr = FloatArray(src.size)
        for (idx in src.indices) {
            val p = src[idx]
            val r = ((p shr 16) and 0xFF).toFloat()
            val g = ((p shr 8) and 0xFF).toFloat()
            val b = (p and 0xFF).toFloat()
            val y = 0.299f * r + 0.587f * g + 0.114f * b
            yArr[idx] = y
            cbArr[idx] = b - y
            crArr[idx] = r - y
        }
        val yBlur = blur3(yArr, w, h)
        val cbBlur = blur3(cbArr, w, h)
        val crBlur = blur3(crArr, w, h)

        val dst = src.copyOf()
        for (idx in src.indices) {
            val detail = yArr[idx] - yBlur[idx]
            val y = if (kotlin.math.abs(detail) > 4f) {
                yArr[idx] + sharpenAmount * detail
            } else {
                yArr[idx]
            }
            val cb = cbArr[idx] + (cbBlur[idx] - cbArr[idx]) * chromaBlend
            val cr = crArr[idx] + (crBlur[idx] - crArr[idx]) * chromaBlend
            val r = y + cr
            val b = y + cb
            val g = (y - 0.299f * r - 0.114f * b) / 0.587f
            dst[idx] = (src[idx] and 0xFF000000.toInt()) or
                (clamp255(r) shl 16) or (clamp255(g) shl 8) or clamp255(b)
        }

        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        out.setPixels(dst, 0, w, 0, 0, w, h)
        return out
    }

    /** Blur Gaussian 3x3 terpisah bobot [1 2 1], tepi dijepit. */
    private fun blur3(src: FloatArray, w: Int, h: Int): FloatArray {
        val tmp = FloatArray(src.size)
        val out = FloatArray(src.size)
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val xm = row + max(0, x - 1)
                val xp = row + min(w - 1, x + 1)
                tmp[row + x] = (src[xm] + 2f * src[row + x] + src[xp]) / 4f
            }
        }
        for (y in 0 until h) {
            val row = y * w
            val rowM = max(0, y - 1) * w
            val rowP = min(h - 1, y + 1) * w
            for (x in 0 until w) {
                out[row + x] = (tmp[rowM + x] + 2f * tmp[row + x] + tmp[rowP + x]) / 4f
            }
        }
        return out
    }

    private fun clamp255(v: Float): Int = v.toInt().coerceIn(0, 255)
}
