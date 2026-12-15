package com.pla.smartvision

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Titik ternormalisasi [0,1] pada gambar tegak. */
data class PlaPoint(val x: Float, val y: Float)

/**
 * Satu wajah hasil deteksi PLA.
 *
 * Kotak dan titik kunci ternormalisasi [0,1] pada gambar yang
 * sudah tegak (rotasi kamera diterapkan), sama seperti kontrak
 * kotak lama yang dipakai PhotoEditor. [keypoints] berisi enam
 * titik BlazeFace: mata kanan, mata kiri, ujung hidung, mulut,
 * tragion kanan, tragion kiri (dari sudut pandang pengamat).
 * Titik-titik ini hanya posisi kasar; mereka TIDAK cukup untuk
 * menyimpulkan senyum atau mata terbuka/tertutup, jadi aplikasi
 * tidak mengklaim dua hal itu.
 */
data class PlaFaceDetection(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val score: Float,
    val keypoints: List<PlaPoint> = emptyList()
) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val centerX: Float get() = (left + right) / 2f
    val centerY: Float get() = (top + bottom) / 2f
    val area: Float get() = max(0f, width) * max(0f, height)
}

/**
 * Matematika deteksi wajah PLA, murni tanpa Android supaya bisa
 * diuji unit di JVM: anchor SSD BlazeFace, decode regresor,
 * sigmoid, NMS berbobot, letterbox, dan pemetaan rotasi.
 *
 * Modelnya BlazeFace short-range (MediaPipe/Google, Apache-2.0,
 * lihat assets/NOTICE-blaze-face.txt). Semua pra/pasca-proses di
 * sini tulisan sendiri: model hanya memberi 896 tebakan mentah
 * per anchor; mengubahnya jadi kotak wajah adalah kerja kode ini.
 */
object PlaFaceMath {

    const val INPUT_SIZE = 128
    const val ANCHOR_COUNT = 896
    const val VALUES_PER_ANCHOR = 16
    const val KEYPOINT_COUNT = 6

    /**
     * Ambang skor bawaan. Diukur pada subset validasi WIDER FACE
     * (tools/ukur_wajah_blazeface.py, hasil di
     * tools/hasil-ukur-wajah.md): ambang ini dipilih dari sapuan
     * ambang supaya wajah dekat kamera tertangkap tanpa banyak
     * wajah palsu. Skor adalah sigmoid logit model, bukan
     * peluang terkalibrasi; jangan dibacakan sebagai persen.
     */
    const val DEFAULT_SCORE_THRESHOLD = 0.5f

    /**
     * Ambang untuk pemindaian ubin (lihat [tiles]): lebih tinggi
     * dari ambang gambar utuh. Terukur pada subset WIDER FACE
     * yang sama, gabungan gambar utuh 0,5 + ubin 0,7 menaikkan
     * wajah terdeteksi jauh (terutama wajah kelompok yang lebih
     * kecil) sambil menurunkan wajah palsu dan mempertahankan
     * foto diri satu wajah tepat satu. Rincian angka di
     * tools/hasil-ukur-wajah.md.
     */
    const val TILE_SCORE_THRESHOLD = 0.7f

    /** Ambang IoU NMS berbobot, sama dengan bawaan MediaPipe. */
    const val NMS_IOU_THRESHOLD = 0.3f

    data class Anchor(val x: Float, val y: Float)

    /**
     * 896 anchor SSD BlazeFace short-range: peta fitur 16x16
     * (stride 8) dengan 2 anchor per sel, lalu peta 8x8
     * (stride 16) dengan 6 anchor per sel. Ukuran anchor tetap
     * (fixed_anchor_size), jadi yang membedakan anchor dalam satu
     * sel hanyalah slot keluarannya; pusatnya sama. Urutan:
     * baris (y) terluar, kolom (x), lalu varian anchor — urutan
     * ini harus sama persis dengan urutan keluaran model.
     */
    fun anchors(): List<Anchor> {
        val result = ArrayList<Anchor>(ANCHOR_COUNT)
        // Stride 8: peta 16x16, 2 anchor per sel = 512.
        for (y in 0 until 16) {
            for (x in 0 until 16) {
                repeat(2) {
                    result.add(Anchor((x + 0.5f) / 16f, (y + 0.5f) / 16f))
                }
            }
        }
        // Stride 16: peta 8x8, 6 anchor per sel = 384.
        for (y in 0 until 8) {
            for (x in 0 until 8) {
                repeat(6) {
                    result.add(Anchor((x + 0.5f) / 8f, (y + 0.5f) / 8f))
                }
            }
        }
        return result
    }

    private val ANCHORS: List<Anchor> = anchors()

    /** Sigmoid stabil; logit dijepit seperti MediaPipe (±100). */
    fun sigmoid(logit: Float): Float {
        val x = logit.coerceIn(-100f, 100f)
        return if (x >= 0f) {
            1f / (1f + exp(-x))
        } else {
            val e = exp(x)
            e / (1f + e)
        }
    }

    /**
     * Decode tebakan mentah menjadi kandidat kotak dalam
     * koordinat ternormalisasi kanvas letterbox 128x128, sebelum
     * NMS. Per anchor model memberi 16 nilai:
     * [dx, dy, lebar, tinggi, lalu 6 titik kunci (x,y)], semuanya
     * dalam satuan piksel masukan 128 relatif terhadap pusat
     * anchor (ukuran anchor tetap 1, jadi tidak ada perkalian
     * skala anchor). Skor adalah logit; sigmoid diterapkan di
     * sini dan kandidat di bawah [scoreThreshold] dibuang.
     */
    fun decodeCandidates(
        regressors: FloatArray,
        scoreLogits: FloatArray,
        scoreThreshold: Float = DEFAULT_SCORE_THRESHOLD
    ): List<PlaFaceDetection> {
        require(regressors.size == ANCHOR_COUNT * VALUES_PER_ANCHOR) {
            "regressors harus ${ANCHOR_COUNT * VALUES_PER_ANCHOR} nilai"
        }
        require(scoreLogits.size == ANCHOR_COUNT) {
            "scoreLogits harus $ANCHOR_COUNT nilai"
        }
        val out = ArrayList<PlaFaceDetection>()
        for (i in 0 until ANCHOR_COUNT) {
            val score = sigmoid(scoreLogits[i])
            if (score < scoreThreshold) continue
            val base = i * VALUES_PER_ANCHOR
            val anchor = ANCHORS[i]
            val cx = regressors[base] / INPUT_SIZE + anchor.x
            val cy = regressors[base + 1] / INPUT_SIZE + anchor.y
            val w = regressors[base + 2] / INPUT_SIZE
            val h = regressors[base + 3] / INPUT_SIZE
            if (!cx.isFinite() || !cy.isFinite() ||
                !w.isFinite() || !h.isFinite() || w <= 0f || h <= 0f
            ) {
                continue
            }
            val keypoints = ArrayList<PlaPoint>(KEYPOINT_COUNT)
            for (k in 0 until KEYPOINT_COUNT) {
                val kx = regressors[base + 4 + k * 2] / INPUT_SIZE + anchor.x
                val ky = regressors[base + 5 + k * 2] / INPUT_SIZE + anchor.y
                keypoints.add(PlaPoint(kx, ky))
            }
            out.add(
                PlaFaceDetection(
                    left = cx - w / 2f,
                    top = cy - h / 2f,
                    right = cx + w / 2f,
                    bottom = cy + h / 2f,
                    score = score,
                    keypoints = keypoints
                )
            )
        }
        return out
    }

    /** Intersection over Union dua kotak. */
    fun iou(a: PlaFaceDetection, b: PlaFaceDetection): Float {
        val left = max(a.left, b.left)
        val top = max(a.top, b.top)
        val right = min(a.right, b.right)
        val bottom = min(a.bottom, b.bottom)
        val inter = max(0f, right - left) * max(0f, bottom - top)
        val union = a.area + b.area - inter
        return if (union <= 0f) 0f else inter / union
    }

    /**
     * NMS berbobot ala MediaPipe: kandidat diurutkan skor
     * menurun; kotak terkuat menjadi benih kelompok, semua kotak
     * yang IoU-nya dengan benih melewati [iouThreshold] dilebur
     * menjadi rata-rata berbobot skor (kotak dan titik kunci),
     * dan skor kelompok adalah skor benih. Kotak yang tidak
     * tumpang tindih dengan benih diproses sebagai kelompok
     * berikutnya. Hasil terurut skor menurun.
     */
    fun weightedNms(
        candidates: List<PlaFaceDetection>,
        iouThreshold: Float = NMS_IOU_THRESHOLD
    ): List<PlaFaceDetection> {
        val remaining = candidates.sortedByDescending { it.score }.toMutableList()
        val result = ArrayList<PlaFaceDetection>()
        while (remaining.isNotEmpty()) {
            val seed = remaining.removeAt(0)
            val group = ArrayList<PlaFaceDetection>()
            group.add(seed)
            val iterator = remaining.iterator()
            while (iterator.hasNext()) {
                val other = iterator.next()
                if (iou(seed, other) > iouThreshold) {
                    group.add(other)
                    iterator.remove()
                }
            }
            if (group.size == 1) {
                result.add(seed)
                continue
            }
            var totalScore = 0f
            var left = 0f
            var top = 0f
            var right = 0f
            var bottom = 0f
            val keypointCount = seed.keypoints.size
            val kx = FloatArray(keypointCount)
            val ky = FloatArray(keypointCount)
            for (det in group) {
                totalScore += det.score
                left += det.left * det.score
                top += det.top * det.score
                right += det.right * det.score
                bottom += det.bottom * det.score
                if (det.keypoints.size == keypointCount) {
                    for (k in 0 until keypointCount) {
                        kx[k] += det.keypoints[k].x * det.score
                        ky[k] += det.keypoints[k].y * det.score
                    }
                }
            }
            if (totalScore <= 0f) {
                result.add(seed)
                continue
            }
            result.add(
                PlaFaceDetection(
                    left = left / totalScore,
                    top = top / totalScore,
                    right = right / totalScore,
                    bottom = bottom / totalScore,
                    score = seed.score,
                    keypoints = (0 until keypointCount).map { k ->
                        PlaPoint(kx[k] / totalScore, ky[k] / totalScore)
                    }
                )
            )
        }
        return result
    }

    /** Decode + NMS berbobot; hasil dalam koordinat letterbox. */
    fun decode(
        regressors: FloatArray,
        scoreLogits: FloatArray,
        scoreThreshold: Float = DEFAULT_SCORE_THRESHOLD
    ): List<PlaFaceDetection> =
        weightedNms(decodeCandidates(regressors, scoreLogits, scoreThreshold))

    /**
     * Transformasi letterbox: gambar tegak [sourceWidth]x
     * [sourceHeight] diperkecil utuh (tanpa distorsi) ke dalam
     * kanvas persegi [INPUT_SIZE], sisa ruang adalah padding
     * simetris kiri-kanan atau atas-bawah.
     */
    data class Letterbox(
        val sourceWidth: Int,
        val sourceHeight: Int,
        val scaledWidth: Int,
        val scaledHeight: Int,
        val padX: Float,
        val padY: Float
    ) {
        /** x ternormalisasi letterbox -> x ternormalisasi gambar tegak. */
        fun mapXFromLetterbox(x: Float): Float =
            (x * INPUT_SIZE - padX) / scaledWidth

        /** y ternormalisasi letterbox -> y ternormalisasi gambar tegak. */
        fun mapYFromLetterbox(y: Float): Float =
            (y * INPUT_SIZE - padY) / scaledHeight

        /** x ternormalisasi gambar tegak -> x ternormalisasi letterbox. */
        fun mapXToLetterbox(x: Float): Float =
            (x * scaledWidth + padX) / INPUT_SIZE

        /** y ternormalisasi gambar tegak -> y ternormalisasi letterbox. */
        fun mapYToLetterbox(y: Float): Float =
            (y * scaledHeight + padY) / INPUT_SIZE

        /**
         * Pindahkan deteksi dari koordinat letterbox ke gambar
         * tegak, dijepit [0,1]. Null bila kotak habis terjepit
         * (misalnya seluruhnya di padding).
         */
        fun mapDetection(det: PlaFaceDetection): PlaFaceDetection? {
            val left = mapXFromLetterbox(det.left).coerceIn(0f, 1f)
            val top = mapYFromLetterbox(det.top).coerceIn(0f, 1f)
            val right = mapXFromLetterbox(det.right).coerceIn(0f, 1f)
            val bottom = mapYFromLetterbox(det.bottom).coerceIn(0f, 1f)
            if (right - left <= 0f || bottom - top <= 0f) return null
            return PlaFaceDetection(
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                score = det.score,
                keypoints = det.keypoints.map { p ->
                    PlaPoint(
                        mapXFromLetterbox(p.x).coerceIn(0f, 1f),
                        mapYFromLetterbox(p.y).coerceIn(0f, 1f)
                    )
                }
            )
        }
    }

    fun letterbox(sourceWidth: Int, sourceHeight: Int): Letterbox {
        require(sourceWidth > 0 && sourceHeight > 0) {
            "ukuran sumber harus positif"
        }
        val scale = min(
            INPUT_SIZE.toFloat() / sourceWidth,
            INPUT_SIZE.toFloat() / sourceHeight
        )
        val scaledWidth = (sourceWidth * scale).roundToInt()
            .coerceIn(1, INPUT_SIZE)
        val scaledHeight = (sourceHeight * scale).roundToInt()
            .coerceIn(1, INPUT_SIZE)
        return Letterbox(
            sourceWidth = sourceWidth,
            sourceHeight = sourceHeight,
            scaledWidth = scaledWidth,
            scaledHeight = scaledHeight,
            padX = (INPUT_SIZE - scaledWidth) / 2f,
            padY = (INPUT_SIZE - scaledHeight) / 2f
        )
    }

    /**
     * Ubin pemindaian wajah kecil: empat potongan 62,5% x 62,5%
     * gambar tegak yang tumpang tindih, dalam fraksi [0,1].
     * BlazeFace short-range dirancang untuk wajah dekat; wajah
     * kelompok yang lebih jauh menjadi 1,6 kali lebih besar di
     * dalam ubin sehingga ikut terdeteksi. Hasil ubin dilebur
     * dengan hasil gambar utuh oleh NMS berbobot yang sama.
     */
    data class Tile(
        val left: Float,
        val top: Float,
        val width: Float,
        val height: Float
    )

    fun tiles(): List<Tile> {
        val size = 0.625f
        val offset = 0.375f
        return listOf(
            Tile(0f, 0f, size, size),
            Tile(offset, 0f, size, size),
            Tile(0f, offset, size, size),
            Tile(offset, offset, size, size)
        )
    }

    /** Deteksi ternormalisasi di dalam ubin -> gambar tegak utuh. */
    fun mapTileDetection(det: PlaFaceDetection, tile: Tile): PlaFaceDetection? {
        val left = (tile.left + det.left * tile.width).coerceIn(0f, 1f)
        val top = (tile.top + det.top * tile.height).coerceIn(0f, 1f)
        val right = (tile.left + det.right * tile.width).coerceIn(0f, 1f)
        val bottom = (tile.top + det.bottom * tile.height).coerceIn(0f, 1f)
        if (right - left <= 0f || bottom - top <= 0f) return null
        return PlaFaceDetection(
            left = left,
            top = top,
            right = right,
            bottom = bottom,
            score = det.score,
            keypoints = det.keypoints.map { p ->
                PlaPoint(
                    (tile.left + p.x * tile.width).coerceIn(0f, 1f),
                    (tile.top + p.y * tile.height).coerceIn(0f, 1f)
                )
            }
        )
    }

    /** Normalisasi rotasi kamera ke 0/90/180/270. */
    fun normalizeRotation(rotationDegrees: Int): Int =
        ((rotationDegrees % 360) + 360) % 360

    /** Ukuran gambar sesudah ditegakkan dengan [rotationDegrees]. */
    fun uprightSize(width: Int, height: Int, rotationDegrees: Int): Pair<Int, Int> {
        val deg = normalizeRotation(rotationDegrees)
        return if (deg == 90 || deg == 270) Pair(height, width) else Pair(width, height)
    }

    /**
     * Titik ternormalisasi pada frame mentah -> titik pada gambar
     * tegak. [rotationDegrees] adalah putaran searah jarum jam
     * yang harus diterapkan ke frame mentah supaya tegak, persis
     * arti ImageInfo.rotationDegrees CameraX.
     */
    fun rotatePointNormalized(
        x: Float,
        y: Float,
        rotationDegrees: Int
    ): PlaPoint = when (normalizeRotation(rotationDegrees)) {
        90 -> PlaPoint(1f - y, x)
        180 -> PlaPoint(1f - x, 1f - y)
        270 -> PlaPoint(y, 1f - x)
        else -> PlaPoint(x, y)
    }

    /** Kotak ternormalisasi frame mentah -> kotak gambar tegak. */
    fun rotateBoxNormalized(
        box: PlaFaceDetection,
        rotationDegrees: Int
    ): PlaFaceDetection {
        val a = rotatePointNormalized(box.left, box.top, rotationDegrees)
        val b = rotatePointNormalized(box.right, box.bottom, rotationDegrees)
        return PlaFaceDetection(
            left = min(a.x, b.x),
            top = min(a.y, b.y),
            right = max(a.x, b.x),
            bottom = max(a.y, b.y),
            score = box.score,
            keypoints = box.keypoints.map {
                rotatePointNormalized(it.x, it.y, rotationDegrees)
            }
        )
    }
}

/**
 * Detektor wajah PLA di HP: BlazeFace short-range tertanam di
 * assets, dijalankan TensorFlow Lite yang sama dengan model uang,
 * tanpa internet dan tanpa ML Kit. Pra/pasca-proses (tegakkan,
 * letterbox 128x128, normalisasi [-1,1], decode 896 anchor,
 * sigmoid, NMS berbobot) semuanya kode sendiri di [PlaFaceMath]
 * dan kelas ini.
 *
 * Atribusi model: BlazeFace short-range oleh MediaPipe/Google,
 * lisensi Apache-2.0; berkas tidak diubah. Rincian dan sidik
 * SHA-256 di assets/NOTICE-blaze-face.txt.
 *
 * Batas jujur: model dirancang untuk wajah dekat kamera
 * (kurang dari ±2 meter, sisi kotak minimal ±20% gambar),
 * miring/angguk dalam ±45 derajat. Pemindaian empat ubin
 * membantu wajah kelompok yang lebih kecil, tetapi wajah jauh
 * sangat kecil, tertutup berat, atau profil ekstrem tetap bisa
 * tidak terdeteksi, jadi jumlah wajah kelompok jauh bisa kurang
 * dari sebenarnya. Model tidak menilai senyum atau mata
 * terbuka; aplikasi tidak mengklaimnya.
 */
class PlaFaceDetector(context: Context) : Closeable {

    companion object {
        private const val MODEL_FILE = "blaze_face_short_range.tflite"

        // Warna padding letterbox. Abu-abu netral yang sama
        // dengan letterbox Cek Uang; pilihan ini ikut diukur di
        // tools/ukur_wajah_blazeface.py.
        private const val PAD_GRAY = 114
    }

    private val interpreter: Interpreter?
    private val regressorOutputIndex: Int
    private val scoreOutputIndex: Int

    private val inputBuffer: ByteBuffer = ByteBuffer.allocateDirect(
        PlaFaceMath.INPUT_SIZE * PlaFaceMath.INPUT_SIZE * 3 * 4
    ).order(ByteOrder.nativeOrder())
    private val regressorTensor =
        Array(1) { Array(PlaFaceMath.ANCHOR_COUNT) { FloatArray(PlaFaceMath.VALUES_PER_ANCHOR) } }
    private val scoreTensor =
        Array(1) { Array(PlaFaceMath.ANCHOR_COUNT) { FloatArray(1) } }
    private val regressorsFlat =
        FloatArray(PlaFaceMath.ANCHOR_COUNT * PlaFaceMath.VALUES_PER_ANCHOR)
    private val scoresFlat = FloatArray(PlaFaceMath.ANCHOR_COUNT)
    private val pixels = IntArray(PlaFaceMath.INPUT_SIZE * PlaFaceMath.INPUT_SIZE)
    private val canvasBitmap = Bitmap.createBitmap(
        PlaFaceMath.INPUT_SIZE, PlaFaceMath.INPUT_SIZE, Bitmap.Config.ARGB_8888
    )
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    init {
        var loaded: Interpreter? = null
        var regIndex = -1
        var scoreIndex = -1
        try {
            val options = Interpreter.Options().setNumThreads(2)
            val candidate = Interpreter(loadModelFile(context), options)
            // Kenali keluaran dari bentuknya, bukan urutannya:
            // regresor [1,896,16], skor [1,896,1].
            for (i in 0 until candidate.outputTensorCount) {
                val shape = candidate.getOutputTensor(i).shape()
                if (shape.size == 3 && shape[1] == PlaFaceMath.ANCHOR_COUNT) {
                    when (shape[2]) {
                        PlaFaceMath.VALUES_PER_ANCHOR -> regIndex = i
                        1 -> scoreIndex = i
                    }
                }
            }
            val inputShape = candidate.getInputTensor(0).shape()
            val inputOk = inputShape.size == 4 &&
                inputShape[1] == PlaFaceMath.INPUT_SIZE &&
                inputShape[2] == PlaFaceMath.INPUT_SIZE &&
                inputShape[3] == 3
            if (inputOk && regIndex >= 0 && scoreIndex >= 0) {
                loaded = candidate
            } else {
                candidate.close()
            }
        } catch (_: Exception) {
            loaded = null
        }
        interpreter = loaded
        regressorOutputIndex = regIndex
        scoreOutputIndex = scoreIndex
    }

    private fun loadModelFile(context: Context): ByteBuffer {
        val fd = context.assets.openFd(MODEL_FILE)
        val stream = FileInputStream(fd.fileDescriptor)
        val channel = stream.channel
        return channel.map(
            FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength
        )
    }

    /** True bila model termuat dan bentuk tensornya sesuai. */
    val isReady: Boolean get() = interpreter != null

    /**
     * Deteksi wajah pada [source] frame mentah kamera.
     * [rotationDegrees] putaran searah jarum jam supaya frame
     * tegak (ImageInfo.rotationDegrees). Hasil kotak/titik kunci
     * ternormalisasi [0,1] pada gambar tegak, terurut skor
     * menurun. Daftar kosong bila tidak ada wajah atau model
     * tidak termuat.
     */
    @Synchronized
    fun detect(
        source: Bitmap,
        rotationDegrees: Int,
        scoreThreshold: Float = PlaFaceMath.DEFAULT_SCORE_THRESHOLD
    ): List<PlaFaceDetection> {
        if (interpreter == null) return emptyList()
        val upright = rotateUpright(source, rotationDegrees)
        try {
            val all = ArrayList<PlaFaceDetection>()
            // Gambar utuh: wajah dekat, kasus foto diri.
            all.addAll(runModel(upright, scoreThreshold))
            // Empat ubin tumpang tindih pada ambang lebih tinggi:
            // wajah kelompok yang lebih kecil jadi lebih besar di
            // dalam ubin. Kotak ubin dipetakan kembali ke gambar
            // tegak, lalu semuanya dilebur NMS berbobot.
            val tileThreshold = maxOf(
                PlaFaceMath.TILE_SCORE_THRESHOLD, scoreThreshold
            )
            for (tile in PlaFaceMath.tiles()) {
                val x = (tile.left * upright.width).roundToInt()
                    .coerceIn(0, upright.width - 1)
                val y = (tile.top * upright.height).roundToInt()
                    .coerceIn(0, upright.height - 1)
                val w = (tile.width * upright.width).roundToInt()
                    .coerceIn(1, upright.width - x)
                val h = (tile.height * upright.height).roundToInt()
                    .coerceIn(1, upright.height - y)
                val crop = Bitmap.createBitmap(upright, x, y, w, h)
                try {
                    // Fraksi ubin sebenarnya sesudah pembulatan
                    // piksel, supaya pemetaan kembali persis.
                    val actual = PlaFaceMath.Tile(
                        left = x.toFloat() / upright.width,
                        top = y.toFloat() / upright.height,
                        width = w.toFloat() / upright.width,
                        height = h.toFloat() / upright.height
                    )
                    for (det in runModel(crop, tileThreshold)) {
                        PlaFaceMath.mapTileDetection(det, actual)
                            ?.let { all.add(it) }
                    }
                } finally {
                    if (crop !== upright) crop.recycle()
                }
            }
            return PlaFaceMath.weightedNms(all)
        } catch (_: Exception) {
            return emptyList()
        } finally {
            if (upright !== source) upright.recycle()
        }
    }

    /**
     * Satu kali jalan model pada [bitmap] tegak; hasil
     * ternormalisasi pada bitmap itu sendiri.
     */
    private fun runModel(
        bitmap: Bitmap,
        scoreThreshold: Float
    ): List<PlaFaceDetection> {
        val model = interpreter ?: return emptyList()
        val box = PlaFaceMath.letterbox(bitmap.width, bitmap.height)
        fillInput(bitmap, box)
        val outputs = HashMap<Int, Any>()
        outputs[regressorOutputIndex] = regressorTensor
        outputs[scoreOutputIndex] = scoreTensor
        model.runForMultipleInputsOutputs(arrayOf<Any>(inputBuffer), outputs)
        for (i in 0 until PlaFaceMath.ANCHOR_COUNT) {
            System.arraycopy(
                regressorTensor[0][i], 0,
                regressorsFlat, i * PlaFaceMath.VALUES_PER_ANCHOR,
                PlaFaceMath.VALUES_PER_ANCHOR
            )
            scoresFlat[i] = scoreTensor[0][i][0]
        }
        return PlaFaceMath.decode(regressorsFlat, scoresFlat, scoreThreshold)
            .mapNotNull { box.mapDetection(it) }
    }

    private fun rotateUpright(source: Bitmap, rotationDegrees: Int): Bitmap {
        val deg = PlaFaceMath.normalizeRotation(rotationDegrees)
        if (deg == 0) return source
        val matrix = Matrix().apply { postRotate(deg.toFloat()) }
        return Bitmap.createBitmap(
            source, 0, 0, source.width, source.height, matrix, true
        )
    }

    /** Letterbox ke kanvas 128 lalu normalisasi RGB ke [-1,1]. */
    private fun fillInput(upright: Bitmap, box: PlaFaceMath.Letterbox) {
        val canvas = Canvas(canvasBitmap)
        canvas.drawColor(
            android.graphics.Color.rgb(PAD_GRAY, PAD_GRAY, PAD_GRAY)
        )
        val scaled = Bitmap.createScaledBitmap(
            upright, box.scaledWidth, box.scaledHeight, true
        )
        try {
            canvas.drawBitmap(scaled, box.padX, box.padY, paint)
        } finally {
            if (scaled !== upright) scaled.recycle()
        }
        canvasBitmap.getPixels(
            pixels, 0, PlaFaceMath.INPUT_SIZE,
            0, 0, PlaFaceMath.INPUT_SIZE, PlaFaceMath.INPUT_SIZE
        )
        inputBuffer.rewind()
        for (pixel in pixels) {
            inputBuffer.putFloat(((pixel shr 16) and 0xFF) / 127.5f - 1f)
            inputBuffer.putFloat(((pixel shr 8) and 0xFF) / 127.5f - 1f)
            inputBuffer.putFloat((pixel and 0xFF) / 127.5f - 1f)
        }
        inputBuffer.rewind()
    }

    @Synchronized
    override fun close() {
        try {
            interpreter?.close()
        } catch (_: Exception) {
            // abaikan
        }
    }
}
