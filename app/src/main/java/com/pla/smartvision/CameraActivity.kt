package com.pla.smartvision

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.widget.Button
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

class CameraActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_MODE = "mode"
        const val MODE_COLOR = "color"
        const val MODE_FACE = "face"
        const val MODE_MONEY = "money"
        private const val SPEAK_INTERVAL_MS = 3000L
        private const val GUIDANCE_INTERVAL_MS = 4000L
        private const val CAPTURE_INTERVAL_MS = 5000L
        private const val DARK_LUMINANCE = 0.3f
        private const val MOVEMENT_THRESHOLD = 0.18f
        private const val FACE_LOST_RESET_MS = 1500L
        private const val AUTOFOCUS_INTERVAL_MS = 2500L
    }

    private lateinit var previewView: PreviewView
    private lateinit var statusText: TextView
    private lateinit var flashStatusText: TextView
    private lateinit var moneyNoteText: TextView
    private lateinit var saveStatusText: TextView
    private lateinit var speechManager: SpeechManager
    private lateinit var settingsManager: SettingsManager
    private lateinit var cameraExecutor: ExecutorService

    private var mode: String = MODE_COLOR
    private var lastSpeakTime = 0L
    private var lastCaptureTime = 0L
    // Cek Uang: nominal terakhir yang sudah diucapkan, dan
    // panduan terakhir yang sudah diucapkan beserta waktunya.
    private var lastSpokenAmount: Int? = null
    private var lastGuidanceSpoken: String? = null
    private var lastGuidanceSpeakTime = 0L
    private var lastSpokenColor: String? = null
    private var pendingColor: String? = null
    private var pendingColorCount = 0

    private var camera: Camera? = null
    private var faceAnalyzer: FaceAnalyzer? = null
    private var moneyAnalyzer: MoneyAnalyzer? = null

    // Logika "sekali per posisi"
    private var hasCaptured = false
    private var lastCapturedFaceX = -1f
    private var lastCapturedFaceY = -1f
    private var faceLostTime = 0L

    // Autofokus pintar
    private lateinit var focusHandler: Handler
    private val focusRunnable = object : Runnable {
        override fun run() {
            triggerCenterFocus()
            focusHandler.postDelayed(this, AUTOFOCUS_INTERVAL_MS)
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startCamera()
        } else {
            val msg = getString(R.string.camera_permission_required)
            statusText.text = msg
            speechManager.speak(msg)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_camera)

        previewView = findViewById(R.id.previewView)
        statusText = findViewById(R.id.statusText)
        flashStatusText = findViewById(R.id.flashStatusText)
        moneyNoteText = findViewById(R.id.moneyNoteText)
        saveStatusText = findViewById(R.id.saveStatusText)
        speechManager = SpeechManager(this)
        settingsManager = SettingsManager(this)
        cameraExecutor = Executors.newSingleThreadExecutor()
        focusHandler = Handler(Looper.getMainLooper())

        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_COLOR
        // Nama panel layar kamera (Standar Akses PLA): pembaca
        // layar mengumumkan mode yang dibuka.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.decorView.accessibilityPaneTitle = when (mode) {
                MODE_COLOR -> "Deteksi Warna"
                MODE_FACE -> "Deteksi Wajah"
                else -> "Cek Uang"
            }
        }
        statusText.text = when (mode) {
            MODE_COLOR -> getString(R.string.mode_color)
            MODE_FACE -> getString(R.string.mode_face)
            else -> getString(R.string.mode_money)
        }
        // Batas jujur mode Cek Uang, satu baris pendek di layar.
        moneyNoteText.visibility =
            if (mode == MODE_MONEY) View.VISIBLE else View.GONE

        updateFlashIndicator()
        findViewById<Button>(R.id.btnBack).setOnClickListener { finish() }

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun updateFlashIndicator() {
        val resId = when (settingsManager.flashMode) {
            SettingsManager.FLASH_ON -> R.string.flash_indicator_on
            SettingsManager.FLASH_OFF -> R.string.flash_indicator_off
            else -> R.string.flash_indicator_auto
        }
        flashStatusText.setText(resId)
    }

    private fun startCamera() {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener({
            try {
                val provider = providerFuture.get()

                val preview = Preview.Builder().build().also {
                    it.setSurfaceProvider(previewView.surfaceProvider)
                }

                val analysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                when (mode) {
                    MODE_COLOR -> {
                        analysis.setAnalyzer(cameraExecutor, ColorAnalyzer { result ->
                            handleColorResult(result)
                        })
                    }
                    MODE_FACE -> {
                        val fa = FaceAnalyzer { result -> handleFaceResult(result) }
                        faceAnalyzer = fa
                        analysis.setAnalyzer(cameraExecutor, fa)
                    }
                    else -> {
                        val ma = MoneyAnalyzer(this) { result -> handleMoneyResult(result) }
                        moneyAnalyzer = ma
                        analysis.setAnalyzer(cameraExecutor, ma)
                    }
                }

                provider.unbindAll()

                val selectors: List<CameraSelector> =
                    when (settingsManager.cameraSetting) {
                        SettingsManager.CAMERA_FRONT -> listOf(
                            CameraSelector.DEFAULT_FRONT_CAMERA,
                            CameraSelector.DEFAULT_BACK_CAMERA
                        )
                        SettingsManager.CAMERA_BACK -> listOf(
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            CameraSelector.DEFAULT_FRONT_CAMERA
                        )
                        else -> listOf(
                            CameraSelector.DEFAULT_BACK_CAMERA,
                            CameraSelector.DEFAULT_FRONT_CAMERA
                        )
                    }

                var bound = false
                for (selector in selectors) {
                    try {
                        camera = provider.bindToLifecycle(
                            this, selector, preview, analysis
                        )
                        bound = true
                        break
                    } catch (_: Exception) {
                        // coba selector berikutnya
                    }
                }

                if (!bound) {
                    statusText.text = "Kamera tidak tersedia di perangkat ini"
                    return@addListener
                }

                applyFlashMode()
                startAutofocusLoop()
            } catch (e: Exception) {
                statusText.text = "Gagal membuka kamera: ${e.message}"
            }
        }, ContextCompat.getMainExecutor(this))
    }

    // ================= Autofokus pintar =================

    private fun startAutofocusLoop() {
        focusHandler.removeCallbacks(focusRunnable)
        focusHandler.postDelayed(focusRunnable, 400L)
    }

    private fun triggerCenterFocus() {
        val cam = camera ?: return
        try {
            val w = previewView.width
            val h = previewView.height
            if (w <= 0 || h <= 0) return
            val factory = previewView.meteringPointFactory
            val point = factory.createPoint(w / 2f, h / 2f)
            val action = FocusMeteringAction.Builder(point, FocusMeteringAction.FLAG_AF)
                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                .build()
            cam.cameraControl.startFocusAndMetering(action)
        } catch (_: Exception) {
            // abaikan
        }
    }

    private fun triggerFocusOnFace(centerX: Float, centerY: Float) {
        val cam = camera ?: return
        if (centerX < 0f || centerY < 0f) return
        try {
            val w = previewView.width
            val h = previewView.height
            if (w <= 0 || h <= 0) return
            val factory = previewView.meteringPointFactory
            val point = factory.createPoint(w * centerX, h * centerY)
            val action = FocusMeteringAction.Builder(
                point,
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
            ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
            cam.cameraControl.startFocusAndMetering(action)
        } catch (_: Exception) {
            // abaikan
        }
    }

    // ================= Flash =================

    private fun applyFlashMode() {
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit()) return
        when (settingsManager.flashMode) {
            SettingsManager.FLASH_ON -> cam.cameraControl.enableTorch(true)
            SettingsManager.FLASH_OFF -> cam.cameraControl.enableTorch(false)
            else -> cam.cameraControl.enableTorch(false)
        }
    }

    private fun updateTorchForBrightness(luminance: Float) {
        if (settingsManager.flashMode != SettingsManager.FLASH_AUTO) return
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit()) return
        runOnUiThread {
            cam.cameraControl.enableTorch(luminance < DARK_LUMINANCE)
        }
    }

    // ================= Hasil analisis =================

    private fun handleColorResult(result: ColorAnalyzer.ColorResult) {
        // Teks di layar selalu diperbarui; suara hanya bila warna
        // berubah dan nama yang sama bertahan 2 laporan berurutan.
        // Warna yang tidak berubah tidak diucapkan berulang.
        runOnUiThread { statusText.text = "Warna ${result.name} (${result.hex})" }
        updateTorchForBrightness(result.luminance)
        val name = result.name
        if (name == lastSpokenColor) {
            pendingColor = null
            pendingColorCount = 0
            return
        }
        if (name == pendingColor) {
            pendingColorCount++
        } else {
            pendingColor = name
            pendingColorCount = 1
        }
        if (pendingColorCount >= 2) {
            lastSpokenColor = name
            pendingColor = null
            pendingColorCount = 0
            speechManager.speak("Warna ${name.lowercase()}.")
        }
    }

    private fun handleMoneyResult(result: MoneyAnalyzer.MoneyResult) {
        val now = System.currentTimeMillis()
        updateTorchForBrightness(result.luminance)
        if (result.amount != null) {
            // Nominal terkonfirmasi model gambar: ucapkan hanya bila
            // BERUBAH (atau pertama kali), supaya nominal yang sama
            // tidak diulang-ulang selama uang dipegang.
            val msg = result.spoken
            runOnUiThread { statusText.text = msg }
            if (result.amount != lastSpokenAmount) {
                lastSpokenAmount = result.amount
                lastGuidanceSpoken = null
                speechManager.speak(msg)
            }
            return
        }
        // Belum terkonfirmasi: tampilkan "belum terbaca" di layar
        // selalu; ucapkan bila panduannya BERUBAH (dan sudah lewat
        // 4 detik), atau bila panduan yang sama sudah lewat 5 detik
        // sejak terakhir diucapkan — supaya pengguna yang tidak
        // mendengar tetap diingatkan sesekali, tapi tidak berisik.
        val guide = result.guidance
        runOnUiThread { statusText.text = guide }
        val timeSince = now - lastGuidanceSpeakTime
        if (guide.isNotEmpty() && timeSince >= GUIDANCE_INTERVAL_MS &&
            (guide != lastGuidanceSpoken || timeSince >= 5000)
        ) {
            lastGuidanceSpoken = guide
            lastGuidanceSpeakTime = now
            speechManager.speak(guide)
        }
        // Uang hilang dari frame: reset supaya nominal bisa
        // diucapkan lagi saat uang kembali terlihat.
        if (!result.noteVisible) {
            lastSpokenAmount = null
        }
    }

    private fun handleFaceResult(result: FaceAnalyzer.FaceResult) {
        val msg = buildFaceMessage(result)
        runOnUiThread { statusText.text = msg }
        speakThrottled(msg)
        updateTorchForBrightness(result.luminance)

        // Fokus tambahan saat wajah terdeteksi
        if (result.count > 0) {
            triggerFocusOnFace(result.faceCenterX, result.faceCenterY)
        }

        if (!settingsManager.autoCaptureFace) return

        when (settingsManager.faceCaptureMode) {
            SettingsManager.CAPTURE_ONCE -> handleSmartCapture(result)
            else -> handleRepeatCapture(result)
        }
    }

    private fun handleSmartCapture(result: FaceAnalyzer.FaceResult) {
        // 1) Simpan bitmap bila datang dari permintaan sebelumnya
        if (result.faceBitmap != null) {
            saveFacePhoto(result.faceBitmap, result.rotationDegrees, result.faceBox)
            lastCapturedFaceX = result.faceCenterX
            lastCapturedFaceY = result.faceCenterY
            hasCaptured = true
            faceLostTime = 0L
            return
        }

        // 2) Tidak ada wajah → reset setelah wajah hilang >1,5 detik
        if (result.count == 0) {
            if (hasCaptured) {
                val now = System.currentTimeMillis()
                if (faceLostTime == 0L) {
                    faceLostTime = now
                } else if (now - faceLostTime > FACE_LOST_RESET_MS) {
                    hasCaptured = false
                    faceLostTime = 0L
                }
            }
            return
        }

        // 3) Ada wajah
        faceLostTime = 0L

        if (!hasCaptured) {
            faceAnalyzer?.captureNextFrame = true
        } else if (result.faceCenterX >= 0f && result.faceCenterY >= 0f) {
            val dx = result.faceCenterX - lastCapturedFaceX
            val dy = result.faceCenterY - lastCapturedFaceY
            val dist = sqrt(dx * dx + dy * dy)
            if (dist > MOVEMENT_THRESHOLD) {
                hasCaptured = false
                faceAnalyzer?.captureNextFrame = true
            }
        }
    }

    private fun handleRepeatCapture(result: FaceAnalyzer.FaceResult) {
        if (result.faceBitmap != null) {
            saveFacePhoto(result.faceBitmap, result.rotationDegrees, result.faceBox)
            return
        }
        if (result.count == 0) return
        val now = System.currentTimeMillis()
        if (now - lastCaptureTime >= CAPTURE_INTERVAL_MS) {
            lastCaptureTime = now
            faceAnalyzer?.captureNextFrame = true
        }
    }

    private fun buildFaceMessage(result: FaceAnalyzer.FaceResult): String {
        if (result.count == 0) return "Tidak ada wajah"
        val sb = StringBuilder()
        sb.append("${result.count} wajah terdeteksi")
        if (result.smiling) sb.append(", tersenyum")
        if (!result.eyesOpen) sb.append(", mata tertutup")
        return sb.toString()
    }

    // ================= Penyimpanan foto =================

    private fun saveFacePhoto(bitmap: Bitmap, rotationDegrees: Int, faceBox: RectF?) {
        try {
            // Edit otomatis oleh aplikasi sendiri (tegakkan, potong
            // berpusat wajah, terang/warna dirapikan) supaya foto
            // yang tersimpan siap langsung dibagikan. Bila edit
            // gagal, simpan foto aslinya.
            val prepared = if (settingsManager.autoEditPhoto) {
                try {
                    PhotoEditor.edit(bitmap, rotationDegrees, faceBox)
                } catch (_: Exception) {
                    bitmap
                }
            } else {
                bitmap
            }
            val scaled = scaleBitmapToMax(prepared, settingsManager.imageSize)

            val ext: String
            val mimeType: String
            val compressFormat: Bitmap.CompressFormat
            val quality: Int
            when (settingsManager.imageFormat) {
                SettingsManager.FORMAT_PNG -> {
                    ext = "png"
                    mimeType = "image/png"
                    compressFormat = Bitmap.CompressFormat.PNG
                    quality = 100
                }
                SettingsManager.FORMAT_WEBP -> {
                    ext = "webp"
                    mimeType = "image/webp"
                    compressFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSY
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                    quality = 90
                }
                else -> {
                    ext = "jpg"
                    mimeType = "image/jpeg"
                    compressFormat = Bitmap.CompressFormat.JPEG
                    quality = 90
                }
            }

            val fileName = "face_${System.currentTimeMillis()}.$ext"
            val savedName = saveBitmapToPublicPictures(
                scaled, fileName, mimeType, compressFormat, quality
            ) ?: throw IllegalStateException("gagal menyimpan foto")

            runOnUiThread {
                statusText.text = getString(R.string.face_captured) + " — " + savedName
                // Hasil simpan foto sebagai live region sopan
                // (Standar Akses PLA): pembaca layar Bos
                // mengumumkannya dan teksnya bisa difokus ulang.
                saveStatusText.text =
                    "Foto tersimpan di Pictures/PLA Mata Netra, $savedName"
            }
            speechManager.speak(getString(R.string.face_captured))
        } catch (_: Exception) {
            runOnUiThread {
                statusText.text = getString(R.string.face_capture_failed)
                saveStatusText.text = getString(R.string.face_capture_failed)
            }
            speechManager.speak(getString(R.string.face_capture_failed))
        }
    }

    /**
     * Menyimpan foto ke folder publik Pictures/PLA Mata Netra
     * supaya langsung muncul di Galeri dan tidak hilang walau
     * aplikasi dihapus. Android 10 ke atas memakai MediaStore
     * (RELATIVE_PATH + IS_PENDING); Android 9 ke bawah memakai
     * folder publik lama. Tidak lagi memakai getExternalFilesDir,
     * yang menyimpan di dalam folder Android.
     * Mengembalikan nama berkas bila berhasil, null bila gagal.
     */
    private fun saveBitmapToPublicPictures(
        bitmap: Bitmap,
        fileName: String,
        mimeType: String,
        format: Bitmap.CompressFormat,
        quality: Int
    ): String? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PLA Mata Netra")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values
            ) ?: return null
            try {
                val stream = contentResolver.openOutputStream(uri)
                if (stream == null) {
                    contentResolver.delete(uri, null, null)
                    return null
                }
                val ok = stream.use { bitmap.compress(format, quality, it) }
                if (!ok) {
                    contentResolver.delete(uri, null, null)
                    return null
                }
                val done = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                contentResolver.update(uri, done, null, null)
                return fileName
            } catch (_: Exception) {
                try {
                    contentResolver.delete(uri, null, null)
                } catch (_: Exception) {
                    // abaikan
                }
                return null
            }
        }
        @Suppress("DEPRECATION")
        val dir = File(
            Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_PICTURES
            ),
            "PLA Mata Netra"
        )
        if (!dir.exists() && !dir.mkdirs()) return null
        val file = File(dir, fileName)
        return try {
            FileOutputStream(file).use { bitmap.compress(format, quality, it) }
            fileName
        } catch (_: Exception) {
            null
        }
    }

    private fun scaleBitmapToMax(source: Bitmap, maxSide: Int): Bitmap {
        val w = source.width
        val h = source.height
        if (w <= maxSide && h <= maxSide) return source
        val scale = maxSide.toFloat() / maxOf(w, h)
        val newW = (w * scale).toInt().coerceAtLeast(1)
        val newH = (h * scale).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, newW, newH, true)
    }

    // ================= Utilitas =================

    @Synchronized
    private fun speakThrottled(text: String) {
        val now = System.currentTimeMillis()
        if (now - lastSpeakTime < SPEAK_INTERVAL_MS) return
        lastSpeakTime = now
        speechManager.speak(text)
    }

    override fun onDestroy() {
        super.onDestroy()
        focusHandler.removeCallbacks(focusRunnable)
        cameraExecutor.shutdown()
        moneyAnalyzer?.close()
        speechManager.shutdown()
    }
}