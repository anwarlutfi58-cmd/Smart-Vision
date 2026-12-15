package com.pla.smartvision

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Size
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
        private const val GUIDANCE_INTERVAL_MS = 4000L
        private const val CAPTURE_INTERVAL_MS = 5000L
        private const val DARK_LUMINANCE = 0.25f
        private const val BRIGHT_LUMINANCE = 0.40f
        private const val MOVEMENT_THRESHOLD = 0.18f
        private const val FACE_LOST_RESET_MS = 1500L
        private const val AUTOFOCUS_INTERVAL_MS = 2500L
    }

    private lateinit var previewView: PreviewView
    private lateinit var statusText: TextView
    private lateinit var flashStatusText: TextView
    private lateinit var moneyNoteText: TextView
    private lateinit var saveStatusText: TextView
    private lateinit var btnRetryCamera: Button
    private lateinit var btnOpenSettings: Button
    private lateinit var speechManager: SpeechManager
    private lateinit var settingsManager: SettingsManager
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var saveExecutor: ExecutorService

    private var mode: String = MODE_COLOR
    private var lastCaptureTime = 0L
    // Cek Uang: nominal terakhir yang sudah diucapkan, dan
    // panduan terakhir yang sudah diucapkan beserta waktunya.
    private var lastSpokenAmount: Int? = null
    private var lastGuidanceSpoken: String? = null
    private var lastGuidanceSpeakTime = 0L
    private var uangTerlihatDiumumkan = false
    private var panduanKe = 0
    private var gelapTerakhirDiumumkan = 0L
    private var frameTanpaKonfirmasi = 0
    private var lastSpokenColor: String? = null
    private val jendelaWarna = ArrayDeque<String>()
    private var hasilTerakhir = ""
    private var kameraTerpasang: String? = null
    private var flashTidakTersediaDiumumkan = false
    private var torchMenyala = false
    private var torchTerakhirBerubah = 0L
    private var hasilPertamaDiterima = false
    private var modeDiumumkan = false
    private var izinPernahDiminta = false
    private var simpanSedangBerjalan = false
    private var permintaanFotoPada = 0L
    private var gagalSimpanBerurutan = 0
    private var pesanWajahTerakhir: String? = null
    private var pesanWajahTerakhirPada = 0L
    @Volatile private var tertutup = false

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
        ActivityResultContracts.RequestMultiplePermissions()
    ) { hasil ->
        izinPernahDiminta = true
        if (hasil[Manifest.permission.CAMERA] == true) {
            sembunyikanTombolGalat()
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                hasil[Manifest.permission.WRITE_EXTERNAL_STORAGE] != true
            ) {
                umumkan(
                    "Kamera siap. Izin simpan foto belum diberikan, " +
                        "foto otomatis belum bisa disimpan.",
                    penting = true
                )
            }
            startCamera()
        } else {
            tampilkanGalatIzin()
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
        btnRetryCamera = findViewById(R.id.btnRetryCamera)
        btnOpenSettings = findViewById(R.id.btnOpenSettings)
        speechManager = SpeechManager(this) {
            runOnUiThread {
                saveStatusText.text =
                    "Suara aplikasi tidak tersedia. Hasil tetap tampil di layar."
                saveStatusText.announceForAccessibility(saveStatusText.text)
            }
        }
        settingsManager = SettingsManager(this)
        cameraExecutor = Executors.newSingleThreadExecutor()
        saveExecutor = Executors.newSingleThreadExecutor()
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
        btnRetryCamera.setOnClickListener {
            sembunyikanTombolGalat()
            mintaIzinAtauMulai()
        }
        btnOpenSettings.setOnClickListener {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", packageName, null)
                )
            )
        }
        flashStatusText.setOnClickListener { gantiFlash() }
        val ulangi = View.OnClickListener {
            if (hasilTerakhir.isNotBlank()) speechManager.speak(hasilTerakhir)
            else speechManager.speak(statusText.text.toString())
        }
        previewView.setOnClickListener(ulangi)
        statusText.setOnClickListener(ulangi)

        mintaIzinAtauMulai()
    }

    private fun mintaIzinAtauMulai() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            sembunyikanTombolGalat()
            startCamera()
        } else {
            val izin = mutableListOf(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                izin.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
            permissionLauncher.launch(izin.toTypedArray())
        }
    }

    override fun onResume() {
        super.onResume()
        // Bos mungkin baru memberi izin lewat Pengaturan Android.
        if (!tertutup && camera == null &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED && izinPernahDiminta
        ) {
            sembunyikanTombolGalat()
            startCamera()
        }
        if (camera != null) startAutofocusLoop()
    }

    override fun onPause() {
        focusHandler.removeCallbacks(focusRunnable)
        super.onPause()
    }

    private fun sembunyikanTombolGalat() {
        btnRetryCamera.visibility = View.GONE
        btnOpenSettings.visibility = View.GONE
    }

    private fun umumkan(pesan: String, penting: Boolean = false) {
        hasilTerakhir = pesan
        runOnUiThread {
            statusText.text = pesan
            saveStatusText.text = pesan
        }
        if (penting) speechManager.speakImportant(pesan)
        else speechManager.speak(pesan)
    }

    private fun tampilkanGalatIzin() {
        val permanen = izinPernahDiminta &&
            !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
        val pesan = if (permanen) {
            "Izin kamera ditolak. Buka pengaturan aplikasi, lalu izinkan kamera."
        } else {
            getString(R.string.camera_permission_required)
        }
        runOnUiThread {
            statusText.text = pesan
            saveStatusText.text = pesan
            btnRetryCamera.text = "Izinkan kamera"
            btnRetryCamera.visibility = View.VISIBLE
            btnOpenSettings.visibility = View.VISIBLE
        }
        speechManager.speakImportant(pesan)
    }

    private fun tampilkanGalatKamera(pesan: String) {
        runOnUiThread {
            statusText.text = pesan
            saveStatusText.text = pesan
            btnRetryCamera.text = "Coba lagi"
            btnRetryCamera.visibility = View.VISIBLE
            btnOpenSettings.visibility = View.GONE
        }
        speechManager.speakImportant(pesan)
    }

    private fun gantiFlash() {
        settingsManager.flashMode = when (settingsManager.flashMode) {
            SettingsManager.FLASH_OFF -> SettingsManager.FLASH_ON
            SettingsManager.FLASH_ON -> SettingsManager.FLASH_AUTO
            else -> SettingsManager.FLASH_OFF
        }
        updateFlashIndicator()
        applyFlashMode()
        val nama = when (settingsManager.flashMode) {
            SettingsManager.FLASH_ON -> "Flash aktif"
            SettingsManager.FLASH_OFF -> "Flash nonaktif"
            else -> "Flash otomatis"
        }
        speechManager.speak(nama)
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
            if (tertutup || isDestroyed) return@addListener
            try {
                val provider = providerFuture.get()
                // Pilihan kamera sesuai namanya: Belakang hanya
                // belakang, Depan hanya depan, Keduanya belakang
                // lalu depan. Tidak ada ganti kamera diam-diam.
                val pilihan: List<Pair<CameraSelector, String>> =
                    when (settingsManager.cameraSetting) {
                        SettingsManager.CAMERA_FRONT -> listOf(
                            CameraSelector.DEFAULT_FRONT_CAMERA to "Kamera depan"
                        )
                        SettingsManager.CAMERA_BOTH -> listOf(
                            CameraSelector.DEFAULT_BACK_CAMERA to "Kamera belakang",
                            CameraSelector.DEFAULT_FRONT_CAMERA to "Kamera depan"
                        )
                        else -> listOf(
                            CameraSelector.DEFAULT_BACK_CAMERA to "Kamera belakang"
                        )
                    }

                var bound = false
                for ((selector, namaKamera) in pilihan) {
                    try {
                        // Use case dibuat ulang tiap percobaan;
                        // yang gagal bind sebagian tidak dipakai lagi.
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        val analysis = ImageAnalysis.Builder()
                            .setBackpressureStrategy(
                                ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
                            )
                            .setTargetResolution(
                                if (mode == MODE_FACE) Size(1600, 1200)
                                else Size(1280, 720)
                            )
                            .build()
                        when (mode) {
                            MODE_COLOR -> analysis.setAnalyzer(
                                cameraExecutor,
                                ColorAnalyzer(
                                    onResult = { handleColorResult(it) },
                                    onError = {
                                        umumkan(
                                            "Deteksi warna gagal membaca kamera. " +
                                                "Kembali lalu masuk lagi.",
                                            penting = true
                                        )
                                    }
                                )
                            )
                            MODE_FACE -> {
                                val fa = FaceAnalyzer(
                                    this,
                                    onResult = { handleFaceResult(it) },
                                    onError = {
                                        umumkan(
                                            "Deteksi wajah gagal. " +
                                                "Kembali lalu masuk lagi.",
                                            penting = true
                                        )
                                    }
                                )
                                faceAnalyzer?.close()
                                faceAnalyzer = fa
                                analysis.setAnalyzer(cameraExecutor, fa)
                            }
                            else -> {
                                val ma = MoneyAnalyzer(
                                    this,
                                    onResult = { handleMoneyResult(it) },
                                    onError = {
                                        umumkan(
                                            "Pengenal uang gagal. " +
                                                "Kembali lalu masuk lagi.",
                                            penting = true
                                        )
                                    }
                                )
                                moneyAnalyzer?.close()
                                moneyAnalyzer = ma
                                analysis.setAnalyzer(cameraExecutor, ma)
                            }
                        }
                        provider.unbindAll()
                        camera = provider.bindToLifecycle(
                            this, selector, preview, analysis
                        )
                        kameraTerpasang = namaKamera
                        bound = true
                        break
                    } catch (_: Exception) {
                        camera = null
                    }
                }

                if (!bound) {
                    tampilkanGalatKamera(
                        "Kamera yang dipilih tidak tersedia. " +
                            "Ubah pilihan kamera di Pengaturan atau coba lagi."
                    )
                    return@addListener
                }

                sembunyikanTombolGalat()
                applyFlashMode()
                startAutofocusLoop()
                if (!modeDiumumkan) {
                    modeDiumumkan = true
                    val petunjuk = when (mode) {
                        MODE_COLOR -> "Deteksi Warna. Arahkan kamera ke benda."
                        MODE_FACE -> {
                            val foto = if (settingsManager.autoCaptureFace) {
                                "Foto otomatis aktif."
                            } else {
                                "Foto otomatis nonaktif."
                            }
                            "Deteksi Wajah. $foto"
                        }
                        else -> "Cek Uang. Arahkan kamera ke uangnya."
                    }
                    umumkan("$petunjuk ${kameraTerpasang ?: ""}".trim())
                }
                // Penjaga diam: kamera terpasang tetapi tidak ada
                // hasil analisis sama sekali.
                focusHandler.postDelayed({
                    if (!tertutup && camera != null && !hasilPertamaDiterima) {
                        umumkan(
                            "Kamera belum memberi gambar. " +
                                "Kembali lalu masuk lagi.",
                            penting = true
                        )
                    }
                }, 6000L)
            } catch (_: Exception) {
                tampilkanGalatKamera(
                    "Gagal membuka kamera. Ketuk Coba lagi."
                )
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
        if (!cam.cameraInfo.hasFlashUnit()) {
            if (settingsManager.flashMode != SettingsManager.FLASH_OFF &&
                !flashTidakTersediaDiumumkan
            ) {
                flashTidakTersediaDiumumkan = true
                runOnUiThread { flashStatusText.text = "Flash tidak tersedia" }
                speechManager.speak("Flash tidak tersedia di kamera ini.")
            }
            return
        }
        updateFlashIndicator()
        val nyala = settingsManager.flashMode == SettingsManager.FLASH_ON
        torchMenyala = nyala
        torchTerakhirBerubah = System.currentTimeMillis()
        cam.cameraControl.enableTorch(nyala)
    }

    private fun updateTorchForBrightness(luminance: Float) {
        if (settingsManager.flashMode != SettingsManager.FLASH_AUTO) return
        val cam = camera ?: return
        if (!cam.cameraInfo.hasFlashUnit()) return
        // Histeresis + tahan minimum supaya flash tidak berkedip.
        val now = System.currentTimeMillis()
        if (now - torchTerakhirBerubah < 3000L) return
        val target = when {
            luminance < DARK_LUMINANCE -> true
            luminance > BRIGHT_LUMINANCE -> false
            else -> torchMenyala
        }
        if (target == torchMenyala) return
        torchMenyala = target
        torchTerakhirBerubah = now
        runOnUiThread { cam.cameraControl.enableTorch(target) }
    }

    // ================= Hasil analisis =================

    private fun handleColorResult(result: ColorAnalyzer.ColorResult) {
        hasilPertamaDiterima = true
        runOnUiThread { statusText.text = "Warna ${result.name} (${result.hex})" }
        updateTorchForBrightness(result.luminance)
        // Jendela 3 laporan: nama terbanyak diucapkan. Warna di
        // tepi dua benda tidak lagi diam karena berosilasi.
        synchronized(jendelaWarna) {
            jendelaWarna.addLast(result.name)
            while (jendelaWarna.size > 3) jendelaWarna.removeFirst()
            val dominan = LogikaFitur.dominanJendela(jendelaWarna.toList())
                ?: return
            if (dominan != lastSpokenColor) {
                lastSpokenColor = dominan
                hasilTerakhir = "Warna ${dominan.lowercase()}."
                speechManager.speak(hasilTerakhir)
            }
        }
    }

    private fun handleMoneyResult(result: MoneyAnalyzer.MoneyResult) {
        hasilPertamaDiterima = true
        val now = System.currentTimeMillis()
        updateTorchForBrightness(result.luminance)
        if (result.amount != null) {
            frameTanpaKonfirmasi = 0
            uangTerlihatDiumumkan = true
            val msg = result.spoken
            runOnUiThread { statusText.text = msg }
            hasilTerakhir = msg
            if (result.amount != lastSpokenAmount) {
                lastSpokenAmount = result.amount
                lastGuidanceSpoken = null
                // Nominal memotong panduan yang sedang bicara.
                speechManager.speak(msg)
            }
            return
        }
        frameTanpaKonfirmasi++
        // Nominal sama boleh diucapkan lagi sesudah uang diganti:
        // beberapa frame tanpa konfirmasi mereset ingatan ucap.
        if (!result.noteVisible || frameTanpaKonfirmasi >= 10) {
            lastSpokenAmount = null
            if (!result.noteVisible) uangTerlihatDiumumkan = false
        }
        // Uang mulai terlihat: satu umpan balik singkat supaya Bos
        // tahu kamera sudah mengarah benar dan aplikasi berusaha.
        if (result.terlihatBelumTerbaca && !uangTerlihatDiumumkan) {
            uangTerlihatDiumumkan = true
            lastGuidanceSpeakTime = now
            speechManager.speak("Uang terlihat, tahan sebentar.")
            runOnUiThread { statusText.text = "Uang terlihat, tahan sebentar." }
            return
        }
        val panduan = when {
            result.luminance < 0.18f ->
                "Gelap, tambah cahaya atau nyalakan flash."
            result.terlihatBelumTerbaca -> listOf(
                "Belum terbaca, tahan uangnya.",
                "Belum terbaca, dekatkan uangnya.",
                "Belum terbaca, luruskan uangnya."
            )[panduanKe % 3]
            else -> "Belum terbaca, arahkan kamera ke uangnya."
        }
        runOnUiThread { statusText.text = panduan }
        hasilTerakhir = panduan
        val jeda = if (result.luminance < 0.18f) 8000L else GUIDANCE_INTERVAL_MS
        if (now - lastGuidanceSpeakTime >= jeda) {
            lastGuidanceSpoken = panduan
            lastGuidanceSpeakTime = now
            panduanKe++
            if (result.luminance < 0.18f) gelapTerakhirDiumumkan = now
            speechManager.speak(panduan)
        }
    }

    private fun handleFaceResult(result: FaceAnalyzer.FaceResult) {
        hasilPertamaDiterima = true
        val msg = buildFaceMessage(result)
        runOnUiThread { statusText.text = msg }
        hasilTerakhir = msg
        val now = System.currentTimeMillis()
        // Ucapkan bila berubah; pengingat jarang bila tetap sama.
        if (msg != pesanWajahTerakhir ||
            now - pesanWajahTerakhirPada >= 15000L
        ) {
            pesanWajahTerakhir = msg
            pesanWajahTerakhirPada = now
            speechManager.speak(msg)
        }
        updateTorchForBrightness(result.luminance)
        if (result.count > 0) {
            val cx = if (kameraTerpasang == "Kamera depan") {
                1f - result.faceCenterX
            } else {
                result.faceCenterX
            }
            triggerFocusOnFace(cx.coerceIn(0f, 1f), result.faceCenterY.coerceIn(0f, 1f))
        }
        if (!settingsManager.autoCaptureFace) return
        when (settingsManager.faceCaptureMode) {
            SettingsManager.CAPTURE_ONCE -> handleSmartCapture(result)
            else -> handleRepeatCapture(result)
        }
    }

    private fun mintaFoto() {
        if (simpanSedangBerjalan) return
        permintaanFotoPada = System.currentTimeMillis()
        faceAnalyzer?.captureNextFrame = true
    }

    private fun permintaanFotoKedaluwarsa() {
        if (permintaanFotoPada > 0 &&
            System.currentTimeMillis() - permintaanFotoPada > 2000L
        ) {
            faceAnalyzer?.captureNextFrame = false
            permintaanFotoPada = 0L
        }
    }

    private fun handleSmartCapture(result: FaceAnalyzer.FaceResult) {
        permintaanFotoKedaluwarsa()
        if (result.faceBitmap != null) {
            permintaanFotoPada = 0L
            val berhasil = saveFacePhoto(
                result.faceBitmap, result.rotationDegrees, result.faceBox
            )
            if (berhasil) {
                lastCapturedFaceX = result.faceCenterX
                lastCapturedFaceY = result.faceCenterY
                hasCaptured = true
                faceLostTime = 0L
            } else {
                // Gagal simpan dicoba lagi pada posisi yang sama,
                // terbatas supaya tidak berputar selamanya.
                hasCaptured = gagalSimpanBerurutan >= 3
            }
            return
        }
        if (result.count == 0) {
            faceAnalyzer?.captureNextFrame = false
            permintaanFotoPada = 0L
            if (hasCaptured) {
                val now = System.currentTimeMillis()
                if (faceLostTime == 0L) {
                    faceLostTime = now
                } else if (now - faceLostTime > FACE_LOST_RESET_MS) {
                    hasCaptured = false
                    faceLostTime = 0L
                    gagalSimpanBerurutan = 0
                }
            }
            return
        }
        faceLostTime = 0L
        if (!hasCaptured) {
            mintaFoto()
        } else if (result.faceCenterX >= 0f && result.faceCenterY >= 0f) {
            val dx = result.faceCenterX - lastCapturedFaceX
            val dy = result.faceCenterY - lastCapturedFaceY
            if (sqrt(dx * dx + dy * dy) > MOVEMENT_THRESHOLD) {
                hasCaptured = false
                gagalSimpanBerurutan = 0
                mintaFoto()
            }
        }
    }

    private fun handleRepeatCapture(result: FaceAnalyzer.FaceResult) {
        permintaanFotoKedaluwarsa()
        if (result.faceBitmap != null) {
            permintaanFotoPada = 0L
            if (saveFacePhoto(
                    result.faceBitmap, result.rotationDegrees, result.faceBox
                )
            ) {
                lastCaptureTime = System.currentTimeMillis()
            }
            return
        }
        if (result.count == 0) {
            faceAnalyzer?.captureNextFrame = false
            permintaanFotoPada = 0L
            return
        }
        if (System.currentTimeMillis() - lastCaptureTime >= CAPTURE_INTERVAL_MS) {
            mintaFoto()
        }
    }

    private fun buildFaceMessage(result: FaceAnalyzer.FaceResult): String {
        // Hanya jumlah wajah: detektor PLA tidak menilai senyum
        // atau mata tertutup, jadi tidak diucapkan.
        if (result.count == 0) return "Tidak ada wajah"
        return "${result.count} wajah terdeteksi"
    }

    // ================= Penyimpanan foto =================

    /**
     * Menjadwalkan edit+simpan di latar. Mengembalikan true bila
     * pekerjaan diterima; hasil akhir diumumkan dari latar.
     * Untuk logika sekali-per-posisi, penerimaan berarti posisi
     * ini sudah ditangani; kegagalan diumumkan dan penghitung
     * gagal menahan percobaan berputar.
     */
    private fun saveFacePhoto(
        bitmap: Bitmap,
        rotationDegrees: Int,
        faceBox: RectF?
    ): Boolean {
        if (simpanSedangBerjalan) return false
        simpanSedangBerjalan = true
        saveExecutor.execute {
            var berhasil = false
            try {
                berhasil = simpanFotoDiLatar(bitmap, rotationDegrees, faceBox)
            } catch (_: OutOfMemoryError) {
                try {
                    val kecil = scaleBitmapToMax(bitmap, 1280)
                    berhasil = simpanFotoDiLatar(kecil, rotationDegrees, faceBox)
                } catch (_: Throwable) {
                    berhasil = false
                }
            } catch (_: Throwable) {
                berhasil = false
            } finally {
                simpanSedangBerjalan = false
                if (berhasil) {
                    gagalSimpanBerurutan = 0
                } else {
                    gagalSimpanBerurutan++
                    if (gagalSimpanBerurutan < 3) hasCaptured = false
                    if (!tertutup) {
                        runOnUiThread {
                            statusText.text = getString(R.string.face_capture_failed)
                            saveStatusText.text =
                                getString(R.string.face_capture_failed)
                        }
                        speechManager.speakImportant(
                            getString(R.string.face_capture_failed)
                        )
                    }
                }
            }
        }
        return true
    }

    private fun simpanFotoDiLatar(
        bitmap: Bitmap,
        rotationDegrees: Int,
        faceBox: RectF?
    ): Boolean {
        // Foto selalu tegak, edit aktif atau tidak, edit berhasil
        // atau gagal.
        val tegak = PhotoEditor.rotateUpright(bitmap, rotationDegrees)
        var editGagal = false
        val prepared = if (settingsManager.autoEditPhoto) {
            try {
                PhotoEditor.edit(bitmap, rotationDegrees, faceBox)
            } catch (_: Throwable) {
                editGagal = true
                tegak
            }
        } else {
            tegak
        }
        val scaled = scaleBitmapToMax(prepared, settingsManager.imageSize)
        val ext: String
        val mimeType: String
        val compressFormat: Bitmap.CompressFormat
        val quality: Int
        when (settingsManager.imageFormat) {
            SettingsManager.FORMAT_PNG -> {
                ext = "png"; mimeType = "image/png"
                compressFormat = Bitmap.CompressFormat.PNG; quality = 100
            }
            SettingsManager.FORMAT_WEBP -> {
                ext = "webp"; mimeType = "image/webp"
                compressFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION") Bitmap.CompressFormat.WEBP
                }
                quality = 90
            }
            else -> {
                ext = "jpg"; mimeType = "image/jpeg"
                compressFormat = Bitmap.CompressFormat.JPEG; quality = 90
            }
        }
        val fileName = "face_${System.currentTimeMillis()}.$ext"
        val savedName = saveBitmapToPublicPictures(
            scaled, fileName, mimeType, compressFormat, quality
        ) ?: return false
        if (!tertutup) {
            val pesan = if (editGagal) {
                "Foto tegak tersimpan. Edit otomatis gagal."
            } else {
                getString(R.string.face_captured)
            }
            hasilTerakhir = pesan
            runOnUiThread {
                statusText.text = "$pesan — $savedName"
                saveStatusText.text =
                    "Foto tersimpan di Pictures/PLA Mata Netra, $savedName"
            }
            speechManager.speakImportant(pesan)
            pesanWajahTerakhirPada = System.currentTimeMillis()
        }
        return true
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
                if (contentResolver.update(uri, done, null, null) <= 0) {
                    contentResolver.delete(uri, null, null)
                    return null
                }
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
            val ok = FileOutputStream(file).use {
                bitmap.compress(format, quality, it)
            }
            if (ok && file.length() > 0) fileName else {
                file.delete()
                null
            }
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

    override fun onDestroy() {
        tertutup = true
        focusHandler.removeCallbacks(focusRunnable)
        faceAnalyzer?.close()
        moneyAnalyzer?.close()
        cameraExecutor.shutdown()
        saveExecutor.shutdown()
        speechManager.shutdown()
        super.onDestroy()
    }
}