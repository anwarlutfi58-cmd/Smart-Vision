package com.pla.smartvision

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

/**
 * Cek Uang yang dirancang untuk pengguna tunanetra: mendeteksi
 * UANGNYA dulu, memandu posisi lewat suara, baru membacakan
 * nominalnya. Bekerja on-device (ML Kit Text Recognition Latin,
 * model sudah terbundle), tanpa internet.
 *
 * Cara kerja, tiap ~1 detik satu frame dianalisis dua lapis:
 *
 * 1) LEWAT PIKSEL (heuristik jujur pada grid sampel, bukan sulap):
 *    - Apakah uang terlihat: fraksi piksel "mirip uang" (bukan
 *      latar putih polos dan bukan gelap pekat) di seluruh frame.
 *    - Seberapa besar uang mengisi frame: terlalu jauh (kecil),
 *      terlalu dekat (memenuhi frame), atau pas.
 *    - Di mana pusat uang: titik berat piksel mirip uang — kiri,
 *      kanan, atas, atau bawah dari tengah frame.
 *    - Apakah uang miring sekali / tidak utuh: kotak pembatas
 *      piksel mirip uang yang sangat pipih (seperti strip tipis).
 *    - Warna dominan uang: rona yang paling banyak di antara
 *      piksel berwarna. Hanya warna yang khas SATU nominal yang
 *      dipakai sebagai kandidat: coklat -> 5000, hijau -> 20000,
 *      biru -> 50000. Ungu (1000 vs 10000), merah (75000 vs
 *      100000), dan abu-abu (2000 vs latar) TIDAK ditebak dari
 *      warna — menunggu OCR.
 *
 * 2) OCR: angka yang tercetak dicocokkan persis dengan nominal
 *    rupiah (1000, 2000, 5000, 10000, 20000, 50000, 75000,
 *    100000). Tulisan angka ("SERATUS RIBU" dst.) hanya penguat:
 *    bila tulisan menyebut nominal lain dari angka yang terbaca,
 *    frame itu dianggap belum terbaca.
 *
 * Kestabilan: panduan dan kandidat warna hanya berubah setelah
 * SAMA pada 2 siklus berurutan, supaya tidak berkedip. Nominal
 * OCR hanya diucapkan bila terbaca SAMA pada 2 frame berurutan.
 *
 * "Kemungkinan": bila uang sudah pada posisi yang baik dan warna
 * dominannya stabil menunjuk SATU nominal yang khas, tetapi
 * angkanya belum terbaca OCR, aplikasi berkata "Kemungkinan uang
 * ... rupiah, angka belum terbaca, coba gerakkan sedikit." —
 * TIDAK PERNAH mengaku yakin hanya dari warna.
 *
 * Batas jujur: fitur ini membaca ANGKA dan WARNA yang tercetak
 * pada uang, BUKAN memeriksa keaslian uang. Uang palsu yang
 * angka dan warnanya sama akan terbaca sama. Butuh cahaya cukup.
 */
class MoneyAnalyzer(
    private val onResult: (MoneyResult) -> Unit
) : ImageAnalysis.Analyzer {

    data class MoneyResult(
        /** Nominal terkonfirmasi OCR (stabil 2 frame), null bila belum. */
        val amount: Int?,
        /** "Uang lima puluh ribu rupiah." bila amount != null. */
        val spoken: String,
        /** Panduan posisi / "kemungkinan" / menunggu, selalu ada. */
        val guidance: String,
        /** False hanya bila uang tidak terlihat sama sekali. */
        val noteVisible: Boolean,
        /** Untuk flash otomatis. */
        val luminance: Float
    )

    companion object {
        val NOMINAL = intArrayOf(1000, 2000, 5000, 10000, 20000, 50000, 75000, 100000)

        private val WORD_AMOUNTS = listOf(
            "TUJUH PULUH LIMA RIBU" to 75000,
            "LIMA PULUH RIBU" to 50000,
            "DUA PULUH RIBU" to 20000,
            "SERATUS RIBU" to 100000,
            "SEPULUH RIBU" to 10000,
            "LIMA RIBU" to 5000,
            "DUA RIBU" to 2000,
            "SERIBU" to 1000
        )

        private val SPOKEN_NAMES = mapOf(
            1000 to "seribu",
            2000 to "dua ribu",
            5000 to "lima ribu",
            10000 to "sepuluh ribu",
            20000 to "dua puluh ribu",
            50000 to "lima puluh ribu",
            75000 to "tujuh puluh lima ribu",
            100000 to "seratus ribu"
        )
    }

    // ---- Panduan suara (kalimat pendek, alami) ----
    private val GUIDE_NOT_VISIBLE = "Uang belum terlihat, arahkan kamera ke uangnya."
    private val GUIDE_TOO_CLOSE = "Terlalu dekat, jauhkan HP sedikit."
    private val GUIDE_TOO_FAR = "Terlalu jauh, dekatkan HP sedikit."
    private val GUIDE_LEFT = "Uang di kiri, geser kamera sedikit ke kiri."
    private val GUIDE_RIGHT = "Uang di kanan, geser kamera sedikit ke kanan."
    private val GUIDE_UP = "Uang di atas, geser kamera sedikit ke atas."
    private val GUIDE_DOWN = "Uang di bawah, geser kamera sedikit ke bawah."
    private val GUIDE_SKEW = "Coba luruskan uangnya."
    private val GUIDE_WAITING = "Angka belum terbaca, coba gerakkan sedikit."

    // ---- Ambang heuristik piksel ----
    private val NOT_VISIBLE_FRACTION = 0.06f
    private val TOO_FAR_FRACTION = 0.20f
    private val TOO_CLOSE_FRACTION = 0.82f
    private val CENTER_OFFSET = 0.24f
    private val SKEW_RATIO = 4.0f
    private val COLOR_DOMINANCE = 0.45f
    private val SAMPLE_STEP = 8

    private val recognizer = TextRecognition.getClient(
        TextRecognizerOptions.DEFAULT_OPTIONS
    )

    private var lastAnalyzeTime = 0L
    private val analyzeIntervalMs = 1000L

    private var lastCandidate: Int? = null
    private var isProcessing = false

    // Hasil lewat piksel dari frame yang sedang di-OCR.
    private var frameGuidance = GUIDE_NOT_VISIBLE
    private var frameNoteVisible = false
    private var frameLuminance = 0.5f

    // Kestabilan: panduan dan warna hanya berubah setelah
    // SAMA pada 2 siklus berurutan.
    private var pendingGuidance: String? = null
    private var pendingGuidanceCount = 0
    private var stableGuidance = GUIDE_NOT_VISIBLE
    private var pendingColor: Int? = null
    private var pendingColorCount = 0
    private var stableColor: Int? = null

    override fun analyze(image: ImageProxy) {
        val now = System.currentTimeMillis()
        if (now - lastAnalyzeTime < analyzeIntervalMs || isProcessing) {
            image.close()
            return
        }
        val mediaImage = image.image
        if (mediaImage == null) {
            image.close()
            return
        }
        lastAnalyzeTime = now
        isProcessing = true
        try {
            // 1) Lewat piksel: keberadaan, posisi, dan warna uang.
            val pixel = analyzePixels(image)
            frameLuminance = pixel.luminance
            frameNoteVisible = pixel.noteVisible
            stabilize(pixel)
            frameGuidance = currentGuidance()

            // 2) OCR seperti sebelumnya.
            val input = InputImage.fromMediaImage(
                mediaImage,
                image.imageInfo.rotationDegrees
            )
            recognizer.process(input)
                .addOnSuccessListener { visionText ->
                    val amount = findDenomination(visionText.text)
                    if (amount != null) {
                        if (amount == lastCandidate) {
                            lastCandidate = null
                            val name = SPOKEN_NAMES[amount] ?: amount.toString()
                            onResult(
                                MoneyResult(
                                    amount,
                                    "Uang $name rupiah.",
                                    frameGuidance,
                                    true,
                                    frameLuminance
                                )
                            )
                        } else {
                            lastCandidate = amount
                        }
                    } else {
                        lastCandidate = null
                        onResult(
                            MoneyResult(
                                null, "", frameGuidance,
                                frameNoteVisible, frameLuminance
                            )
                        )
                    }
                }
                .addOnFailureListener {
                    lastCandidate = null
                    onResult(
                        MoneyResult(
                            null, "", frameGuidance,
                            frameNoteVisible, frameLuminance
                        )
                    )
                }
                .addOnCompleteListener {
                    isProcessing = false
                    image.close()
                }
        } catch (_: Exception) {
            isProcessing = false
            lastCandidate = null
            image.close()
        }
    }

    /**
     * Panduan yang stabil saat ini. Bila uang sudah pada posisi
     * yang baik tetapi angkanya belum terbaca, dan warna
     * dominannya stabil menunjuk SATU nominal yang khas,
     * ucapkan "Kemungkinan ..." — jujur, bukan keyakinan.
     */
    private fun currentGuidance(): String {
        if (stableGuidance != GUIDE_WAITING) return stableGuidance
        val candidate = stableColor ?: return GUIDE_WAITING
        val name = SPOKEN_NAMES[candidate] ?: return GUIDE_WAITING
        return "Kemungkinan uang $name rupiah, angka belum terbaca, " +
            "coba gerakkan sedikit."
    }

    /** Terapkan kestabilan 2 siklus pada panduan dan warna. */
    private fun stabilize(pixel: PixelInfo) {
        if (pixel.guidance == pendingGuidance) {
            pendingGuidanceCount++
        } else {
            pendingGuidance = pixel.guidance
            pendingGuidanceCount = 1
        }
        if (pendingGuidanceCount >= 2) {
            stableGuidance = pendingGuidance!!
            pendingGuidance = null
            pendingGuidanceCount = 0
        }

        if (pixel.colorCandidate == pendingColor) {
            pendingColorCount++
        } else {
            pendingColor = pixel.colorCandidate
            pendingColorCount = 1
        }
        if (pendingColorCount >= 2) {
            stableColor = pendingColor
            pendingColor = null
            pendingColorCount = 0
        }
    }

    private data class PixelInfo(
        val guidance: String,
        val colorCandidate: Int?,
        val noteVisible: Boolean,
        val luminance: Float
    )

    /**
     * Lewat piksel pada grid sampel di SELURUH frame:
     * keberadaan uang, jarak, posisi pusat, kemiringan,
     * dan kandidat nominal dari warna dominan.
     */
    private fun analyzePixels(image: ImageProxy): PixelInfo {
        try {
            val bitmap = image.toBitmap()
            val w = bitmap.width
            val h = bitmap.height
            if (w <= 0 || h <= 0) {
                return PixelInfo(GUIDE_NOT_VISIBLE, null, false, 0.5f)
            }

            var sampled = 0
            var noteLike = 0
            var sumX = 0.0
            var sumY = 0.0
            var minX = Int.MAX_VALUE
            var maxX = Int.MIN_VALUE
            var minY = Int.MAX_VALUE
            var maxY = Int.MIN_VALUE
            var lumSum = 0.0
            var colored = 0
            var green = 0
            var blue = 0
            var brown = 0

            var x = 0
            while (x < w) {
                var y = 0
                while (y < h) {
                    val p = bitmap.getPixel(x, y)
                    val r = (p shr 16) and 0xFF
                    val g = (p shr 8) and 0xFF
                    val b = p and 0xFF
                    sampled++
                    val hsv = FloatArray(3)
                    android.graphics.Color.RGBToHSV(r, g, b, hsv)
                    val hue = hsv[0]
                    val s = hsv[1]
                    val v = hsv[2]
                    lumSum += 0.299 * r + 0.587 * g + 0.114 * b

                    // Piksel "mirip uang": bukan latar putih polos
                    // dan bukan gelap pekat. Uang kertas — termasuk
                    // yang abu-abu seperti Rp2.000 — masuk di sini.
                    val isWhiteBg = v > 0.92f && s < 0.15f
                    val isDarkBg = v < 0.12f
                    if (!isWhiteBg && !isDarkBg) {
                        noteLike++
                        sumX += x
                        sumY += y
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }

                    // Rona untuk kandidat warna nominal.
                    if (s > 0.30f && v > 0.15f) {
                        colored++
                        when {
                            hue in 70f..160f -> green++
                            hue in 190f..255f -> blue++
                            hue in 10f..40f && s in 0.25f..0.75f &&
                                v in 0.20f..0.60f -> brown++
                        }
                    }
                    y += SAMPLE_STEP
                }
                x += SAMPLE_STEP
            }

            if (sampled == 0) {
                return PixelInfo(GUIDE_NOT_VISIBLE, null, false, 0.5f)
            }
            val luminance = (lumSum / sampled / 255.0).toFloat()
            val fraction = noteLike.toFloat() / sampled

            if (fraction < NOT_VISIBLE_FRACTION) {
                return PixelInfo(GUIDE_NOT_VISIBLE, null, false, luminance)
            }
            if (fraction > TOO_CLOSE_FRACTION) {
                return PixelInfo(GUIDE_TOO_CLOSE, null, true, luminance)
            }
            if (fraction < TOO_FAR_FRACTION) {
                return PixelInfo(GUIDE_TOO_FAR, null, true, luminance)
            }

            // Pusat uang: titik berat piksel mirip uang.
            val cx = (sumX / noteLike / w).toFloat()
            val cy = (sumY / noteLike / h).toFloat()
            val dx = cx - 0.5f
            val dy = cy - 0.5f
            if (abs(dx) > CENTER_OFFSET || abs(dy) > CENTER_OFFSET) {
                val guide = if (abs(dx) >= abs(dy)) {
                    if (dx < 0) GUIDE_LEFT else GUIDE_RIGHT
                } else {
                    if (dy < 0) GUIDE_UP else GUIDE_DOWN
                }
                return PixelInfo(guide, null, true, luminance)
            }

            // Miring sekali / tidak utuh: kotak pembatas piksel
            // mirip uang yang sangat pipih seperti strip tipis.
            val boxW = (maxX - minX + 1).toFloat()
            val boxH = (maxY - minY + 1).toFloat()
            if (boxW / boxH > SKEW_RATIO || boxH / boxW > SKEW_RATIO) {
                return PixelInfo(GUIDE_SKEW, null, true, luminance)
            }

            // Posisi sudah baik: kandidat nominal dari warna dominan.
            val candidate = dominantColorCandidate(colored, green, blue, brown)
            return PixelInfo(GUIDE_WAITING, candidate, true, luminance)
        } catch (_: Exception) {
            return PixelInfo(GUIDE_NOT_VISIBLE, null, false, 0.5f)
        }
    }

    /**
     * Kandidat nominal dari warna dominan — HANYA warna yang khas
     * satu nominal: hijau -> 20000, biru -> 50000, coklat -> 5000.
     * Ungu (1000 vs 10000), merah (75000 vs 100000), dan abu-abu
     * (2000 vs latar) tidak pernah ditebak dari warna.
     * Rona pemenang harus jelas dominan (>45% piksel berwarna).
     */
    private fun dominantColorCandidate(
        colored: Int,
        green: Int,
        blue: Int,
        brown: Int
    ): Int? {
        if (colored < 10) return null
        return when {
            green >= blue && green >= brown &&
                green.toFloat() / colored >= COLOR_DOMINANCE -> 20000
            blue >= green && blue >= brown &&
                blue.toFloat() / colored >= COLOR_DOMINANCE -> 50000
            brown >= green && brown >= blue &&
                brown.toFloat() / colored >= COLOR_DOMINANCE -> 5000
            else -> null
        }
    }

    /**
     * Cari nominal dari ANGKA yang terbaca ("100.000", "100 000",
     * "Rp100000" dst. dibersihkan lalu dicocokkan persis).
     * Tulisan angka hanya penguat: bila tulisan menyebut nominal
     * lain dari angka yang terbaca, frame ini dianggap belum
     * terbaca, karena salah satu dari keduanya pasti salah baca.
     */
    private fun findDenomination(rawText: String): Int? {
        val digitGroups = Regex("[0-9][0-9., ]*").findAll(rawText)
        for (match in digitGroups) {
            val cleaned = match.value
                .replace(".", "")
                .replace(",", "")
                .replace(" ", "")
            val value = cleaned.toIntOrNull() ?: continue
            if (value !in NOMINAL) continue
            val upper = rawText.uppercase().replace(Regex("\\s+"), " ")
            val wordAmount = findWordAmount(upper)
            if (wordAmount != null && wordAmount != value) {
                return null
            }
            return value
        }
        return null
    }

    private fun findWordAmount(upperText: String): Int? {
        for ((words, amount) in WORD_AMOUNTS) {
            if (upperText.contains(words)) return amount
        }
        return null
    }

    fun close() {
        try {
            recognizer.close()
        } catch (_: Exception) {
            // abaikan
        }
    }
}
