package com.pla.smartvision

import android.content.Context
import android.graphics.Bitmap
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import org.tensorflow.lite.Interpreter
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Cek Uang profesional: mengenali uang dari GAMBAR yang tercetak di
 * uang itu (terutama potret pahlawannya) — bukan dari angka yang harus
 * dibidik, bukan dari warna. Pengguna tunanetra cukup mengarahkan
 * kamera ke uangnya di mana saja di frame.
 *
 * Cara kerja, on-device tanpa internet, tiap ~1 detik satu frame:
 *
 * 1) MODEL TFLITE (penentu utama): model klasifikasi gambar
 *    MobileNetV2 yang dilatih ana sendiri (lihat README.md) pada
 *    foto-foto uang rupiah asli — 8 kelas: 1000, 2000, 5000, 10000,
 *    20000, 50000, 100000, dan "bukan_uang". Input piksel RGB mentah
 *    224x224. Model dipakai dalam versi int8 atau float16 (kode ini
 *    menyesuaikan otomatis dengan jenis tensor modelnya). Nominal
 *    hanya diucapkan bila keyakinan model >= 0,75 DAN nominal yang
 *    sama terprediksi pada 2 frame berurutan.
 *
 * 2) OCR ANGKA (pemeriksa diam-diam, bukan yang harus dibidik):
 *    bila keyakinan model 0,50–0,75, angka OCR dipakai diam-diam
 *    untuk mengonfirmasi: hanya bila OCR membaca nominal yang SAMA
 *    dengan prediksi model, nominal itu diakui. Bila model YAKIN
 *    (>= 0,75), OCR dipakai sebagai VETO diam-diam: bila OCR
 *    membaca jelas nominal yang BERBEDA, prediksi model tidak
 *    diucapkan (aplikasi berkata belum terbaca) — karena uang yang
 *    salah dibacakan lebih berbahaya daripada tidak terbaca. OCR
 *    tidak pernah berdiri sendiri dan tidak pernah meminta pengguna
 *    mencari angka.
 *
 * 3) Rp75.000: model TIDAK punya kelas 75000 (uang peringatan 2020,
 *    tidak ada di dataset latih). Bila model memprediksi 100000 —
 *    uang yang gambarnya sama-sama Soekarno-Hatta — OCR diperiksa
 *    diam-diam: bila OCR membaca 75000, yang diucapkan 75000.
 *
 * Bila tidak yakin, aplikasi berkata "Belum terbaca, arahkan kamera
 * ke uangnya." — tidak mengarang, tidak menebak.
 *
 * Batas jujur: aplikasi mengenali GAMBAR/DESAIN yang tercetak pada
 * uang, BUKAN memeriksa keaslian uang. Uang palsu yang gambarnya
 * sama akan terbaca sama. Butuh cahaya cukup dan uang cukup terlihat;
 * uang lusuh atau terlipat bisa tidak terbaca.
 */
class MoneyAnalyzer(
    context: Context,
    private val onResult: (MoneyResult) -> Unit
) : ImageAnalysis.Analyzer {

    data class MoneyResult(
        /** Nominal terkonfirmasi (stabil 2 frame), null bila belum. */
        val amount: Int?,
        /** "Uang dua puluh ribu rupiah." bila amount != null. */
        val spoken: String,
        /** Panduan / "belum terbaca", selalu ada bila amount null. */
        val guidance: String,
        /** False hanya bila model yakin tidak ada uang di frame. */
        val noteVisible: Boolean,
        /** Untuk flash otomatis. */
        val luminance: Float
    )

    companion object {
        val NOMINAL = intArrayOf(1000, 2000, 5000, 10000, 20000, 50000, 75000, 100000)

        private const val MODEL_FILE = "rupiah_model.tflite"
        private const val LABELS_FILE = "labels.txt"
        private const val INPUT_SIZE = 224
        private const val CONFIRM_THRESHOLD = 0.75f
        private const val OCR_CHECK_THRESHOLD = 0.50f
        private const val NOT_READ =
            "Belum terbaca, arahkan kamera ke uangnya."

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

    private val labels: List<String> = loadLabels(context)
    private val interpreter: Interpreter? = try {
        Interpreter(loadModelFile(context))
    } catch (_: Exception) {
        null
    }

    private val recognizer = TextRecognition.getClient(
        TextRecognizerOptions.DEFAULT_OPTIONS
    )

    // Model bisa int8 (tensor uint8) atau float16 (tensor float32);
    // kode menyesuaikan input/output dengan jenis tensor modelnya.
    private val modelInputIsFloat: Boolean = try {
        interpreter?.getInputTensor(0)?.dataType() ==
            org.tensorflow.lite.DataType.FLOAT32
    } catch (_: Exception) {
        false
    }

    private var lastAnalyzeTime = 0L
    private val analyzeIntervalMs = 1000L
    private var isProcessing = false

    private var lastCandidate: Int? = null

    private fun loadLabels(context: Context): List<String> {
        return try {
            context.assets.open(LABELS_FILE).bufferedReader().readLines()
                .map { it.trim() }.filter { it.isNotEmpty() }
        } catch (_: Exception) {
            listOf("1000", "2000", "5000", "10000", "20000", "50000", "100000", "bukan_uang")
        }
    }

    private fun loadModelFile(context: Context): ByteBuffer {
        val fd = context.assets.openFd(MODEL_FILE)
        val stream = FileInputStream(fd.fileDescriptor)
        val channel = stream.channel
        return channel.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength)
    }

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
            val bitmap = image.toBitmap()
            val luminance = averageLuminance(bitmap)

            // Model tidak termuat: jatuh kembali ke OCR saja supaya
            // fitur tetap jalan (dengan batas lama: butuh angka terbaca).
            val model = interpreter
            if (model == null) {
                runOcrOnly(mediaImage, image.imageInfo.rotationDegrees, luminance, image)
                return
            }

            val (topAmount, topConf, topIsMoney) = classify(bitmap)
            val noteVisible = topIsMoney

            when {
                // Yakin: OCR diam-diam memeriksa sebagai VETO — bila
                // OCR membaca jelas nominal lain, jangan ucapkan
                // (lebih aman belum terbaca daripada salah nominal).
                // Bila OCR tidak membaca apa-apa, model tetap dipakai.
                topAmount != null && topConf >= CONFIRM_THRESHOLD -> {
                    val candidate = topAmount
                    val input = InputImage.fromMediaImage(
                        mediaImage, image.imageInfo.rotationDegrees
                    )
                    recognizer.process(input)
                        .addOnSuccessListener { visionText ->
                            val ocrAmount = findDenomination(visionText.text)
                            val amount = when {
                                // Model bilang 100000 (Soekarno-Hatta)
                                // tapi angka yang tercetak 75000.
                                candidate == 100000 && ocrAmount == 75000 ->
                                    stabilize(75000)
                                // OCR membaca jelas nominal lain:
                                // veto, jangan ucapkan.
                                ocrAmount != null && ocrAmount != candidate -> {
                                    lastCandidate = null
                                    null
                                }
                                else -> stabilize(candidate)
                            }
                            emit(amount, luminance, noteVisible)
                        }
                        .addOnFailureListener {
                            // OCR gagal: model tetap dipakai.
                            emit(stabilize(candidate), luminance, noteVisible)
                        }
                        .addOnCompleteListener {
                            isProcessing = false
                            image.close()
                        }
                }
                // Ragu tapi ada kandidat: OCR diam-diam memeriksa.
                topAmount != null && topConf >= OCR_CHECK_THRESHOLD -> {
                    val candidate = topAmount
                    val input = InputImage.fromMediaImage(
                        mediaImage, image.imageInfo.rotationDegrees
                    )
                    recognizer.process(input)
                        .addOnSuccessListener { visionText ->
                            val ocrAmount = findDenomination(visionText.text)
                            val amount = when {
                                // OCR setuju dengan model.
                                ocrAmount != null && ocrAmount == candidate ->
                                    stabilize(candidate)
                                // Model bilang 100000 (Soekarno-Hatta)
                                // tapi angka yang tercetak 75000.
                                candidate == 100000 && ocrAmount == 75000 ->
                                    stabilize(75000)
                                else -> null
                            }
                            emit(amount, luminance, noteVisible)
                        }
                        .addOnFailureListener {
                            lastCandidate = null
                            emit(null, luminance, noteVisible)
                        }
                        .addOnCompleteListener {
                            isProcessing = false
                            image.close()
                        }
                }
                // Tidak ada uang / terlalu ragu: belum terbaca.
                else -> {
                    lastCandidate = null
                    emit(null, luminance, noteVisible)
                    isProcessing = false
                    image.close()
                }
            }
        } catch (_: Exception) {
            isProcessing = false
            lastCandidate = null
            image.close()
        }
    }

    /** Nominal hanya diakui bila SAMA pada 2 frame berurutan. */
    private fun stabilize(candidate: Int): Int? {
        return if (candidate == lastCandidate) {
            lastCandidate = null
            candidate
        } else {
            lastCandidate = candidate
            null
        }
    }

    private fun emit(amount: Int?, luminance: Float, noteVisible: Boolean) {
        if (amount != null) {
            val name = SPOKEN_NAMES[amount] ?: amount.toString()
            onResult(MoneyResult(amount, "Uang $name rupiah.", "", true, luminance))
        } else {
            onResult(MoneyResult(null, "", NOT_READ, noteVisible, luminance))
        }
    }

    /**
     * Klasifikasi satu frame dengan model TFLite.
     * Mengembalikan (nominal teratas, keyakinan, apakah itu uang).
     * Label "bukan_uang" berarti bukan uang -> nominal null.
     * Input 0-255 (uint8 untuk model int8, float untuk model float16);
     * output didekuantisasi bila uint8, langsung probabilitas bila float.
     */
    private fun classify(bitmap: Bitmap): Triple<Int?, Float, Boolean> {
        val model = interpreter ?: return Triple(null, 0f, false)
        val small = Bitmap.createScaledBitmap(bitmap, INPUT_SIZE, INPUT_SIZE, true)
        val pixels = IntArray(INPUT_SIZE * INPUT_SIZE)
        small.getPixels(pixels, 0, INPUT_SIZE, 0, 0, INPUT_SIZE, INPUT_SIZE)
        val probs = FloatArray(labels.size)
        if (modelInputIsFloat) {
            val input = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 3 * 4)
                .order(ByteOrder.nativeOrder())
            val floatInput = input.asFloatBuffer()
            for (p in pixels) {
                floatInput.put(((p shr 16) and 0xFF).toFloat())
                floatInput.put(((p shr 8) and 0xFF).toFloat())
                floatInput.put((p and 0xFF).toFloat())
            }
            val output = Array(1) { FloatArray(labels.size) }
            input.rewind()
            model.run(input, output)
            for (i in labels.indices) probs[i] = output[0][i]
        } else {
            val input = ByteBuffer.allocateDirect(INPUT_SIZE * INPUT_SIZE * 3)
                .order(ByteOrder.nativeOrder())
            for (p in pixels) {
                input.put(((p shr 16) and 0xFF).toByte())
                input.put(((p shr 8) and 0xFF).toByte())
                input.put((p and 0xFF).toByte())
            }
            val output = Array(1) { ByteArray(labels.size) }
            input.rewind()
            model.run(input, output)
            for (i in labels.indices) {
                probs[i] = (output[0][i].toInt() and 0xFF) / 256f
            }
        }
        var bestIdx = -1
        var bestProb = 0f
        for (i in labels.indices) {
            if (probs[i] > bestProb) {
                bestProb = probs[i]
                bestIdx = i
            }
        }
        if (bestIdx < 0) return Triple(null, 0f, false)
        val label = labels[bestIdx]
        if (label == "bukan_uang") return Triple(null, bestProb, false)
        val amount = label.toIntOrNull() ?: return Triple(null, bestProb, false)
        return Triple(amount, bestProb, true)
    }

    /** Rata-rata luminance frame (0..1) untuk flash otomatis. */
    private fun averageLuminance(bitmap: Bitmap): Float {
        return try {
            val small = Bitmap.createScaledBitmap(bitmap, 32, 32, true)
            val pixels = IntArray(32 * 32)
            small.getPixels(pixels, 0, 32, 0, 0, 32, 32)
            var sum = 0.0
            for (p in pixels) {
                val r = (p shr 16) and 0xFF
                val g = (p shr 8) and 0xFF
                val b = p and 0xFF
                sum += 0.299 * r + 0.587 * g + 0.114 * b
            }
            (sum / pixels.size / 255.0).toFloat()
        } catch (_: Exception) {
            0.5f
        }
    }

    /** Cadangan bila model tidak termuat: OCR saja seperti versi lama. */
    private fun runOcrOnly(
        mediaImage: android.media.Image,
        rotation: Int,
        luminance: Float,
        image: ImageProxy
    ) {
        val input = InputImage.fromMediaImage(mediaImage, rotation)
        recognizer.process(input)
            .addOnSuccessListener { visionText ->
                val amount = findDenomination(visionText.text)
                emit(if (amount != null) stabilize(amount) else null, luminance, amount != null)
            }
            .addOnFailureListener {
                lastCandidate = null
                emit(null, luminance, false)
            }
            .addOnCompleteListener {
                isProcessing = false
                image.close()
            }
    }

    /**
     * Cari nominal dari ANGKA yang terbaca ("100.000", "100 000",
     * "Rp100000" dst. dibersihkan lalu dicocokkan persis).
     * Tulisan angka hanya penguat: bila tulisan menyebut nominal lain
     * dari angka yang terbaca, frame ini dianggap belum terbaca,
     * karena salah satu dari keduanya pasti salah baca.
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
            interpreter?.close()
        } catch (_: Exception) {
            // abaikan
        }
        try {
            recognizer.close()
        } catch (_: Exception) {
            // abaikan
        }
    }
}
