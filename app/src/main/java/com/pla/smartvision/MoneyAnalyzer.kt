package com.pla.smartvision

import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Membaca nominal uang kertas rupiah lewat OCR on-device
 * (ML Kit Text Recognition Latin, model sudah terbundle,
 * bekerja tanpa internet).
 *
 * Cara kerja:
 * - Tiap ~1 detik satu frame dibaca teksnya.
 * - Nominal hanya diakui bila ANGKA yang tercetak cocok persis
 *   dengan nominal rupiah (1000, 2000, 5000, 10000, 20000,
 *   50000, 75000, 100000). Tulisan angka ("SERATUS RIBU" dst.)
 *   hanya penguat: bila tulisan menyebut nominal lain dari
 *   angka yang terbaca, frame itu dianggap belum terbaca.
 * - Nominal baru hanya dilaporkan bila terbaca SAMA pada
 *   2 frame berurutan, supaya salah baca sesaat tidak diucapkan.
 * - Angka yang bukan nominal (misalnya 12345) diabaikan.
 *
 * Batas jujur: fitur ini membaca ANGKA yang tercetak pada uang,
 * BUKAN memeriksa keaslian uang. Uang palsu yang angkanya sama
 * akan terbaca sama.
 */
class MoneyAnalyzer(
    private val onResult: (MoneyResult) -> Unit
) : ImageAnalysis.Analyzer {

    data class MoneyResult(
        val amount: Int?,
        val spoken: String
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

    private val recognizer = TextRecognition.getClient(
        TextRecognizerOptions.DEFAULT_OPTIONS
    )

    private var lastAnalyzeTime = 0L
    private val analyzeIntervalMs = 1000L

    private var lastCandidate: Int? = null
    private var isProcessing = false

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
                                    "Uang $name rupiah."
                                )
                            )
                        } else {
                            lastCandidate = amount
                        }
                    } else {
                        lastCandidate = null
                        onResult(MoneyResult(null, ""))
                    }
                }
                .addOnFailureListener {
                    lastCandidate = null
                    onResult(MoneyResult(null, ""))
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
