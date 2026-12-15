package com.pla.smartvision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.exp

/**
 * Cek Uang PLA: mengenali uang dari GAMBAR/DESAIN yang tercetak
 * pada uang itu, potret dan rancangannya. Bukan membidik angka,
 * bukan menebak warna, dan bukan memeriksa keaslian uang.
 *
 * Dua model buatan sendiri berjalan di HP tanpa internet dan
 * tanpa ML Kit Google:
 *
 * 1. Model utama 8 kelas (1000 sampai 100000 + bukan_uang)
 *    melihat dua pandangan tiap frame: letterbox polos dan hasil
 *    pelurusan kontur uang [PlaRektifikasi], masing-masing tegak
 *    dan putar 180 derajat. Empat logit dirata-rata. Pandangan
 *    kedua terbukti menaikkan bingkai kamera realistis dari
 *    24/56 menjadi 39/56 benar dan Rp20.000 dari 3/8 menjadi 7/8,
 *    tanpa menurunkan set standar.
 * 2. Model pemeriksa 9 kelas hanya berjalan bila kandidat utama
 *    Rp100.000, untuk membedakan Rp75.000 yang gambarnya sama-sama
 *    Soekarno-Hatta. p75000 >= 0,75 berarti ucapkan 75000,
 *    p100000 >= 0,50 berarti tetap 100000, selain itu belum
 *    terbaca. Ini menggantikan koreksi OCR lama.
 *
 * Interval analisis 300 ms. Nominal diucapkan sesudah nominal
 * sama lolos ambang+margin pada 2 frame berurutan, atau segera
 * pada 1 frame hanya bila keyakinan >= 0,995, margin >= 0,90,
 * dan bukan pasangan sulit Rp50.000/Rp2.000. Sesudah nominal
 * terkonfirmasi, frame nominal sama berikutnya tetap melaporkan
 * nominal itu, tidak membantahnya dengan "belum terbaca".
 */
class MoneyAnalyzer(
    context: Context,
    private val onResult: (MoneyResult) -> Unit,
    private val onError: (() -> Unit)? = null
) : ImageAnalysis.Analyzer, Closeable {

    data class MoneyResult(
        val amount: Int?,
        val spoken: String,
        val guidance: String,
        val noteVisible: Boolean,
        val luminance: Float,
        /** Uang tampak tetapi belum lolos aturan ucap. */
        val terlihatBelumTerbaca: Boolean = false
    )

    companion object {
        private const val MODEL_FILE = "rupiah_model.tflite"
        private const val LABELS_FILE = "labels.txt"
        private const val MODEL9_FILE = "rupiah9_model.tflite"
        private const val LABELS9_FILE = "labels9.txt"
        private const val INPUT_W = 320
        private const val INPUT_H = 160
        private const val PAD_GRAY = 114
        private const val TEMPERATURE = 0.5f
        private const val CONFIRM_THRESHOLD = 0.75f
        private const val CONFIRM_THRESHOLD_HARD = 0.85f
        private const val MARGIN_MIN = 0.15f
        private const val MARGIN_MIN_HARD_PAIR = 0.25f
        private const val SEGERA_KEYAKINAN = 0.995f
        private const val SEGERA_MARGIN = 0.90f
        private const val NOT_READ = "Belum terbaca, arahkan kamera ke uangnya."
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

    private val labels = loadLabels(context, LABELS_FILE)
    private val labels9 = loadLabels(context, LABELS9_FILE)
    private val interpreter: Interpreter? = buatInterpreter(context, MODEL_FILE)
    private val interpreter9: Interpreter? = buatInterpreter(context, MODEL9_FILE)
    private val modelSiap: Boolean =
        interpreter != null && labels.size == 8 &&
            interpreter?.getOutputTensor(0)?.shape()?.last() == labels.size

    private var lastAnalyzeTime = 0L
    private val analyzeIntervalMs = 300L
    @Volatile private var closed = false
    private var kandidatTerakhir: Int? = null
    private var terkonfirmasi: Int? = null
    private var gagalBerurutan = 0
    private var galatDiumumkan = false

    private fun loadLabels(context: Context, nama: String): List<String> = try {
        context.assets.open(nama).bufferedReader().readLines()
            .map { it.trim() }.filter { it.isNotEmpty() }
    } catch (_: Exception) {
        emptyList()
    }

    private fun buatInterpreter(context: Context, nama: String): Interpreter? = try {
        val fd = context.assets.openFd(nama)
        val stream = FileInputStream(fd.fileDescriptor)
        val buffer = stream.channel.map(
            FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength
        )
        Interpreter(buffer)
    } catch (_: Exception) {
        null
    }

    override fun analyze(image: ImageProxy) {
        if (closed) {
            image.close()
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastAnalyzeTime < analyzeIntervalMs) {
            image.close()
            return
        }
        lastAnalyzeTime = now
        try {
            val bitmap = image.toBitmap()
            val luminance = averageLuminance(bitmap)
            if (!modelSiap) {
                laporkanGalat()
                emit(null, luminance, false, false)
                return
            }
            val hasil = classify(bitmap, image.imageInfo.rotationDegrees)
            gagalBerurutan = 0
            if (hasil.amount != null && hasil.speakable) {
                val amount = konfirmasi(hasil)
                emit(amount, luminance, true, amount == null)
            } else {
                // Frame tidak mengonfirmasi kandidat yang sama:
                // rantai stabil dan keadaan terkonfirmasi dibersihkan.
                kandidatTerakhir = null
                terkonfirmasi = null
                emit(
                    null,
                    luminance,
                    hasil.isMoney,
                    hasil.isMoney && hasil.confidence >= 0.50f
                )
            }
        } catch (_: Exception) {
            kandidatTerakhir = null
            terkonfirmasi = null
            laporkanGalat()
        } finally {
            image.close()
        }
    }

    private fun laporkanGalat() {
        gagalBerurutan++
        if (gagalBerurutan >= 3 && !galatDiumumkan) {
            galatDiumumkan = true
            onError?.invoke()
        }
    }

    /**
     * Stabil 2 frame cepat, jalur segera sangat ketat, dan sesudah
     * terkonfirmasi nominal sama tetap dilaporkan sebagai nominal.
     */
    private fun konfirmasi(hasil: HasilKlasifikasi): Int? {
        val amount = hasil.amount ?: return null
        if (amount == terkonfirmasi) return amount
        val segera = hasil.confidence >= SEGERA_KEYAKINAN &&
            hasil.margin >= SEGERA_MARGIN &&
            amount != 50000 && amount != 2000
        if (segera || amount == kandidatTerakhir) {
            terkonfirmasi = amount
            kandidatTerakhir = amount
            return amount
        }
        kandidatTerakhir = amount
        terkonfirmasi = null
        return null
    }

    private fun emit(
        amount: Int?,
        luminance: Float,
        noteVisible: Boolean,
        terlihatBelumTerbaca: Boolean
    ) {
        if (closed) return
        if (amount != null) {
            val name = SPOKEN_NAMES[amount] ?: amount.toString()
            onResult(
                MoneyResult(amount, "Uang $name rupiah.", "", true, luminance)
            )
        } else {
            onResult(
                MoneyResult(
                    null, "", NOT_READ, noteVisible, luminance,
                    terlihatBelumTerbaca
                )
            )
        }
    }

    private class HasilKlasifikasi(
        val amount: Int?,
        val confidence: Float,
        val margin: Float,
        val isMoney: Boolean,
        val speakable: Boolean
    )

    private fun classify(bitmap: Bitmap, rotationDegrees: Int): HasilKlasifikasi {
        val model = interpreter ?: return HasilKlasifikasi(null, 0f, 0f, false, false)
        val tegak = tegakkan(bitmap, rotationDegrees)
        val logits = logitDuaPandangan(model, tegak, labels.size)
        val probs = softmaxTemperature(logits)
        val urut = probs.indices.sortedByDescending { probs[it] }
        val bestIdx = urut[0]
        val secondIdx = urut.getOrNull(1) ?: -1
        val bestProb = probs[bestIdx]
        val secondProb = if (secondIdx >= 0) probs[secondIdx] else 0f
        val label = labels[bestIdx]
        if (label == "bukan_uang") {
            return HasilKlasifikasi(null, bestProb, bestProb - secondProb, false, false)
        }
        var amount = label.toIntOrNull()
            ?: return HasilKlasifikasi(null, bestProb, 0f, false, false)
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
        var speakable = bestProb >= ambang &&
            (bestProb - secondProb) >= marginSyarat

        // Pemeriksa Rp75.000 vs Rp100.000 buatan sendiri.
        if (amount == 100000 && speakable) {
            val pemeriksa = interpreter9
            if (pemeriksa != null && labels9.size == 9) {
                val logit9 = logitDuaPandangan(pemeriksa, tegak, labels9.size)
                val prob9 = softmaxTemperature(logit9)
                val p75000 = prob9[labels9.indexOf("75000")]
                val p100000 = prob9[labels9.indexOf("100000")]
                when {
                    p75000 >= 0.75f -> amount = 75000
                    p100000 >= 0.50f -> amount = 100000
                    else -> speakable = false
                }
            }
        }
        return HasilKlasifikasi(
            amount, bestProb, bestProb - secondProb, true, speakable
        )
    }

    /**
     * Rata-rata logit letterbox polos + pelurusan kontur, masing-
     * masing tegak dan putar 180 derajat. Bila kontur tidak
     * meyakinkan, pandangan kedua adalah polos itu sendiri.
     */
    private fun logitDuaPandangan(
        model: Interpreter,
        tegak: Bitmap,
        jumlahKelas: Int
    ): FloatArray {
        val polos = letterbox(tegak)
        val lurus = try {
            PlaRektifikasi.luruskan(tegak)?.let { letterbox(it) }
        } catch (_: Exception) {
            null
        } ?: polos
        val jumlah = FloatArray(jumlahKelas)
        for (kanvas in listOf(polos, lurus)) {
            val a = runModel(model, kanvas, jumlahKelas)
            val terbalik = Bitmap.createBitmap(
                kanvas, 0, 0, INPUT_W, INPUT_H,
                Matrix().apply { postRotate(180f) }, true
            )
            val b = runModel(model, terbalik, jumlahKelas)
            for (i in 0 until jumlahKelas) jumlah[i] += a[i] + b[i]
        }
        for (i in jumlah.indices) jumlah[i] /= 4f
        return jumlah
    }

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

    /**
     * Satu inferensi model float. Input piksel 0..255 mentah adalah
     * kontrak praproses pelatihan kedua model; keluaran logit.
     */
    private fun runModel(
        model: Interpreter,
        canvas: Bitmap,
        jumlahKelas: Int
    ): FloatArray {
        val pixels = IntArray(INPUT_W * INPUT_H)
        canvas.getPixels(pixels, 0, INPUT_W, 0, 0, INPUT_W, INPUT_H)
        val input = ByteBuffer.allocateDirect(INPUT_W * INPUT_H * 3 * 4)
            .order(ByteOrder.nativeOrder())
        val floatInput = input.asFloatBuffer()
        for (p in pixels) {
            floatInput.put(((p shr 16) and 0xFF).toFloat())
            floatInput.put(((p shr 8) and 0xFF).toFloat())
            floatInput.put((p and 0xFF).toFloat())
        }
        val output = Array(1) { FloatArray(jumlahKelas) }
        input.rewind()
        model.run(input, output)
        return output[0]
    }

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

    private fun averageLuminance(bitmap: Bitmap): Float {
        return try {
            val small = Bitmap.createScaledBitmap(bitmap, 32, 32, true)
            val pixels = IntArray(32 * 32)
            small.getPixels(pixels, 0, 32, 0, 0, 32, 32)
            var sum = 0.0
            for (p in pixels) {
                sum += 0.299 * ((p shr 16) and 0xFF) +
                    0.587 * ((p shr 8) and 0xFF) +
                    0.114 * (p and 0xFF)
            }
            (sum / pixels.size / 255.0).toFloat()
        } catch (_: Exception) {
            0.5f
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try { interpreter?.close() } catch (_: Exception) { }
        try { interpreter9?.close() } catch (_: Exception) { }
    }
}
