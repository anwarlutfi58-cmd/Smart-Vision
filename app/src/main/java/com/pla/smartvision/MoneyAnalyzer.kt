package com.pla.smartvision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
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
import kotlin.math.exp

/**
 * Cek Uang profesional: mengenali uang dari GAMBAR yang tercetak di
 * uang itu (terutama potret pahlawannya) — bukan dari angka yang harus
 * dibidik, bukan dari warna. Pengguna tunanetra cukup mengarahkan
 * kamera ke uangnya di mana saja di frame, tegak atau terbalik.
 *
 * Cara kerja, on-device tanpa internet, tiap ~1 detik satu frame:
 *
 * 1) MODEL TFLITE (penentu utama): MobileNetV2 yang dilatih ana
 *    sendiri pada foto-foto uang rupiah asli — 8 kelas: 1000, 2000,
 *    5000, 10000, 20000, 50000, 100000, dan "bukan_uang". Frame
 *    di-LETTERBOX ke persegi panjang 320x160 (rasio uang 2,25:1
 *    dipertahankan, padding abu-abu), sama persis dengan pelatihan,
 *    lalu diklasifikasi dua kali (asli + putar 180 derajat) dan
 *    logitnya dirata-rata, supaya uang terbalik tetap dikenali.
 *    Logit diubah jadi keyakinan dengan TEMPERATURE SCALING
 *    (kalibrasi, T dicari di set validasi) supaya angka keyakinan
 *    jujur. Nominal hanya diucapkan bila keyakinan terkalibrasi
 *    melewati ambang DAN selisih keyakinan tertinggi-kedua (margin)
 *    cukup DAN nominal yang sama terprediksi pada 2 frame berurutan.
 *    Pasangan yang mudah tertukar Rp50.000/Rp2.000 memakai ambang
 *    dan margin lebih ketat.
 *
 * 2) OCR ANGKA (pemeriksa diam-diam, bukan yang harus dibidik):
 *    bila model ragu, angka OCR dipakai diam-diam untuk
 *    mengonfirmasi: hanya bila OCR membaca nominal yang SAMA dengan
 *    prediksi model, nominal itu diakui. Bila model YAKIN, OCR
 *    dipakai sebagai VETO diam-diam: bila OCR membaca jelas nominal
 *    yang BERBEDA, prediksi model tidak diucapkan (aplikasi berkata
 *    belum terbaca) — karena uang yang salah dibacakan lebih
 *    berbahaya daripada tidak terbaca. OCR tidak pernah berdiri
 *    sendiri dan tidak pernah meminta pengguna mencari angka.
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

        // Kanvas letterbox, sama persis dengan pelatihan.
        private const val INPUT_W = 320
        private const val INPUT_H = 160
        private const val PAD_GRAY = 114

        // Kalibrasi keyakinan (temperature scaling), dicari di set
        // validasi saat model dilatih. Lihat README.md.
        private const val TEMPERATURE = 0.5f

        // Aturan bicara: ambang keyakinan terkalibrasi + margin
        // top1-top2, lebih ketat untuk pasangan Rp50.000/Rp2.000.
        private const val CONFIRM_THRESHOLD = 0.75f
        private const val CONFIRM_THRESHOLD_HARD = 0.85f
        private const val MARGIN_MIN = 0.15f
        private const val MARGIN_MIN_HARD_PAIR = 0.25f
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

    // Model bisa int8 (tensor uint8/int8) atau float16 (tensor
    // float32); kode menyesuaikan input/output dengan jenis tensornya.
    // Keluaran model adalah LOGIT (tanpa softmax); softmax dengan
    // temperature dilakukan di sini.
    private val modelInputIsFloat: Boolean = try {
        interpreter?.getInputTensor(0)?.dataType() ==
            org.tensorflow.lite.DataType.FLOAT32
    } catch (_: Exception) {
        false
    }
    private val outputScale: Float = try {
        interpreter?.getOutputTensor(0)?.quantizationParams()?.scale ?: 0f
    } catch (_: Exception) {
        0f
    }
    private val outputZeroPoint: Int = try {
        interpreter?.getOutputTensor(0)?.quantizationParams()?.zeroPoint ?: 0
    } catch (_: Exception) {
        0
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

    @androidx.camera.core.ExperimentalGetImage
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

            val hasil = classify(bitmap, image.imageInfo.rotationDegrees)
            val noteVisible = hasil.isMoney
            val candidate = hasil.amount

            when {
                // Yakin menurut aturan bicara: OCR diam-diam memeriksa
                // sebagai VETO — bila OCR membaca jelas nominal lain,
                // jangan ucapkan (lebih aman belum terbaca daripada
                // salah nominal). Bila OCR tidak membaca apa-apa,
                // model tetap dipakai.
                candidate != null && hasil.speakable -> {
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
                candidate != null && hasil.confidence >= OCR_CHECK_THRESHOLD -> {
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

    private class HasilKlasifikasi(
        val amount: Int?,
        val confidence: Float,
        val isMoney: Boolean,
        /** Lolos ambang + margin aturan bicara. */
        val speakable: Boolean
    )

    /**
     * Klasifikasi satu frame: tegakkan orientasi, letterbox 320x160,
     * inferensi asli + putar 180 (logit dirata-rata), softmax dengan
     * temperature, lalu aturan ambang + margin.
     */
    private fun classify(bitmap: Bitmap, rotationDegrees: Int): HasilKlasifikasi {
        val model = interpreter ?: return HasilKlasifikasi(null, 0f, false, false)
        val tegak = tegakkan(bitmap, rotationDegrees)
        val canvas = letterbox(tegak)
        val logits1 = runModel(model, canvas)
        val terbalik = Bitmap.createBitmap(
            canvas, 0, 0, INPUT_W, INPUT_H,
            Matrix().apply { postRotate(180f) }, true
        )
        val logits2 = runModel(model, terbalik)
        val logits = FloatArray(labels.size) { (logits1[it] + logits2[it]) / 2f }
        val probs = softmaxTemperature(logits)

        var bestIdx = -1
        var bestProb = 0f
        var secondIdx = -1
        var secondProb = 0f
        for (i in labels.indices) {
            if (probs[i] > bestProb) {
                secondProb = bestProb
                secondIdx = bestIdx
                bestProb = probs[i]
                bestIdx = i
            } else if (probs[i] > secondProb) {
                secondProb = probs[i]
                secondIdx = i
            }
        }
        if (bestIdx < 0) return HasilKlasifikasi(null, 0f, false, false)
        val label = labels[bestIdx]
        if (label == "bukan_uang") {
            return HasilKlasifikasi(null, bestProb, false, false)
        }
        val amount = label.toIntOrNull()
            ?: return HasilKlasifikasi(null, bestProb, false, false)
        val secondLabel = if (secondIdx >= 0) labels[secondIdx] else ""
        val pasanganSulit =
            (label == "50000" && secondLabel == "2000") ||
                (label == "2000" && secondLabel == "50000")
        val ambang = if (label == "50000" || label == "2000") {
            CONFIRM_THRESHOLD_HARD
        } else {
            CONFIRM_THRESHOLD
        }
        val marginSyarat = if (pasanganSulit) MARGIN_MIN_HARD_PAIR else MARGIN_MIN
        val speakable = bestProb >= ambang && (bestProb - secondProb) >= marginSyarat
        return HasilKlasifikasi(amount, bestProb, true, speakable)
    }

    /** Putar bitmap menjadi tegak; bila potret, putar ke lanskap. */
    private fun tegakkan(bitmap: Bitmap, rotationDegrees: Int): Bitmap {
        var hasil = bitmap
        if (rotationDegrees % 360 != 0) {
            hasil = Bitmap.createBitmap(
                hasil, 0, 0, hasil.width, hasil.height,
                Matrix().apply { postRotate(rotationDegrees.toFloat()) }, true
            )
        }
        if (hasil.height > hasil.width) {
            hasil = Bitmap.createBitmap(
                hasil, 0, 0, hasil.width, hasil.height,
                Matrix().apply { postRotate(90f) }, true
            )
        }
        return hasil
    }

    /** Letterbox ke 320x160 padding abu-abu, sama dengan pelatihan. */
    private fun letterbox(bitmap: Bitmap): Bitmap {
        val scale = minOf(
            INPUT_W.toFloat() / bitmap.width,
            INPUT_H.toFloat() / bitmap.height
        )
        val newW = maxOf(1, Math.round(bitmap.width * scale))
        val newH = maxOf(1, Math.round(bitmap.height * scale))
        val small = Bitmap.createScaledBitmap(bitmap, newW, newH, true)
        val canvasBmp = Bitmap.createBitmap(INPUT_W, INPUT_H, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBmp)
        canvas.drawRGB(PAD_GRAY, PAD_GRAY, PAD_GRAY)
        canvas.drawBitmap(
            small,
            (INPUT_W - newW) / 2f,
            (INPUT_H - newH) / 2f,
            Paint(Paint.FILTER_BITMAP_FLAG)
        )
        return canvasBmp
    }

    /** Satu inferensi; mengembalikan logit (terdekuantisasi bila int8). */
    private fun runModel(model: Interpreter, canvas: Bitmap): FloatArray {
        val pixels = IntArray(INPUT_W * INPUT_H)
        canvas.getPixels(pixels, 0, INPUT_W, 0, 0, INPUT_W, INPUT_H)
        val logits = FloatArray(labels.size)
        if (modelInputIsFloat) {
            val input = ByteBuffer.allocateDirect(INPUT_W * INPUT_H * 3 * 4)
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
            for (i in labels.indices) logits[i] = output[0][i]
        } else {
            val input = ByteBuffer.allocateDirect(INPUT_W * INPUT_H * 3)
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
                logits[i] = ((output[0][i].toInt()) - outputZeroPoint) * outputScale
            }
        }
        return logits
    }

    /** Softmax dengan temperature scaling (kalibrasi keyakinan). */
    private fun softmaxTemperature(logits: FloatArray): FloatArray {
        val scaled = FloatArray(logits.size) { logits[it] / TEMPERATURE }
        val max = scaled.max()
        var sum = 0f
        val exps = FloatArray(scaled.size)
        for (i in scaled.indices) {
            exps[i] = exp((scaled[i] - max).toDouble()).toFloat()
            sum += exps[i]
        }
        for (i in exps.indices) exps[i] /= sum
        return exps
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
