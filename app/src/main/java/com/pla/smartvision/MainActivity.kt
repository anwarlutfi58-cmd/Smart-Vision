package com.pla.smartvision

import android.content.Intent
import android.view.accessibility.AccessibilityManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import id.pla.design.PlaHairline
import id.pla.design.PlaIcons
import id.pla.design.PlaLiveStatus
import id.pla.design.PlaMenuRow
import id.pla.design.PlaScreen
import id.pla.design.PlaSectionTitle
import id.pla.design.PlaSpacing
import id.pla.design.PlaTheme
import id.pla.design.PlaTopBar

/**
 * PLA Mata Netra: asisten visual untuk tunanetra.
 *
 * Layar memakai sistem desain PLA bersama (id.pla.design.PlaDesign,
 * sama persis dengan PLA Installer dan PLA Store): Compose Material
 * 3, token warna terang/gelap mengikuti sistem, baris daftar
 * seragam, ikon garis sendiri, teks pendek. Layar pertama langsung
 * daftar mode, tanpa sambutan; penjelasan panjang di Bantuan.
 *
 * Logika tidak berubah: mode warna, wajah, dan cek uang membuka
 * CameraActivity yang sama, pengaturan membuka SettingsActivity
 * yang sama. Satu baris satu perhentian pembaca layar.
 */
class MainActivity : ComponentActivity() {

    private var bantuanTerbuka by mutableStateOf(false)
    private var pengumumanVersi by mutableStateOf<String?>(null)
    private var speechManager: SpeechManager? = null
    private var ketukTerakhir = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        bantuanTerbuka = savedInstanceState?.getBoolean("bantuan", false) ?: false
        // Versi diumumkan pendek sekali saat aplikasi dibuka
        // dingin, supaya Bos selalu tahu versi yang terpasang.
        // Bila pembaca layar aktif, pengumuman lewat live region
        // agar tidak ada dua suara bertabrakan. Bila tidak,
        // suara aplikasi yang mengucapkan.
        if (savedInstanceState == null && !versiSudahDiumumkan) {
            versiSudahDiumumkan = true
            val teks = VersiAplikasi.pengumuman(this)
            val akses = getSystemService(AccessibilityManager::class.java)
            if (akses?.isEnabled == true) {
                pengumumanVersi = teks
            } else {
                speechManager = SpeechManager(this).also { it.speak(teks) }
            }
        }
        setContent {
            PlaTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    // Nama panel unik per layar (Standar Akses
                    // PLA): pindah layar terdengar di pembaca
                    // layar mana pun.
                    if (bantuanTerbuka) {
                        BackHandler { bantuanTerbuka = false }
                        key("Bantuan PLA Mata Netra") {
                            PlaScreen(title = "Bantuan PLA Mata Netra") {
                                LayarBantuan { bantuanTerbuka = false }
                            }
                        }
                    } else {
                        key("Beranda PLA Mata Netra") {
                            PlaScreen(title = "Beranda PLA Mata Netra") {
                                LayarBeranda()
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("bantuan", bantuanTerbuka)
    }

    override fun onDestroy() {
        speechManager?.shutdown()
        super.onDestroy()
    }

    private fun bolehKetuk(): Boolean {
        val kini = System.currentTimeMillis()
        if (kini - ketukTerakhir < 700L) return false
        ketukTerakhir = kini
        return true
    }

    private fun bukaKamera(mode: String) {
        if (!bolehKetuk()) return
        startActivity(
            Intent(this, CameraActivity::class.java)
                .putExtra(CameraActivity.EXTRA_MODE, mode)
        )
    }

    @Composable
    private fun LayarBeranda() {
        Column(modifier = Modifier.fillMaxSize()) {
            PlaTopBar(title = "PLA Mata Netra")
            // Diisi sesudah komposisi pertama supaya live region
            // sopan benar-benar mengumumkan versi sekali.
            var versiTampil by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(pengumumanVersi) {
                if (pengumumanVersi != null) versiTampil = pengumumanVersi
            }
            PlaLiveStatus(versiTampil)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = PlaSpacing.screenMargin)
            ) {
                PlaMenuRow(
                    icon = PlaIcons.ColorDrop,
                    title = "Deteksi Warna",
                    subtitle = "Nama warna diucapkan",
                    onClickLabel = "Buka Deteksi Warna"
                ) { bukaKamera(CameraActivity.MODE_COLOR) }
                PlaHairline()
                PlaMenuRow(
                    icon = PlaIcons.Face,
                    title = "Deteksi Wajah",
                    subtitle = "Jumlah wajah, foto otomatis",
                    onClickLabel = "Buka Deteksi Wajah"
                ) { bukaKamera(CameraActivity.MODE_FACE) }
                PlaHairline()
                PlaMenuRow(
                    icon = PlaIcons.Money,
                    title = "Cek Uang",
                    subtitle = "Nominal uang diucapkan",
                    onClickLabel = "Buka Cek Uang"
                ) { bukaKamera(CameraActivity.MODE_MONEY) }

                PlaSectionTitle("Lainnya")
                PlaMenuRow(
                    icon = PlaIcons.Settings,
                    title = "Pengaturan",
                    subtitle = "Kamera, flash, foto"
                ) {
                    if (bolehKetuk()) {
                        startActivity(
                            Intent(this@MainActivity, SettingsActivity::class.java)
                        )
                    }
                }
                PlaHairline()
                PlaMenuRow(
                    icon = PlaIcons.Help,
                    title = "Bantuan",
                    subtitle = "Cara memakai aplikasi"
                ) { bantuanTerbuka = true }
                Spacer(Modifier.height(PlaSpacing.l))
            }
        }
    }

    /** Penjelasan panjang tinggal di Bantuan, bukan di layar kerja. */
    @Composable
    private fun LayarBantuan(onBack: () -> Unit) {
        Column(modifier = Modifier.fillMaxSize()) {
            PlaTopBar(title = "Bantuan", onBack = onBack)
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = PlaSpacing.screenMargin)
            ) {
                BagianBantuan(
                    "Deteksi Warna",
                    "Arahkan kamera ke benda. Nama warnanya diucapkan, " +
                        "termasuk muda atau tuanya. Warna yang sama " +
                        "tidak diulang-ulang. Ketuk layar untuk " +
                        "mendengar warna terakhir lagi."
                )
                BagianBantuan(
                    "Deteksi Wajah",
                    "Arahkan kamera ke wajah. Jumlah wajah diucapkan. " +
                        "Senyum dan mata tertutup belum dinilai. " +
                        "Foto otomatis bawaan nonaktif. Bila Foto " +
                        "Otomatis diaktifkan di Pengaturan, foto " +
                        "wajah disimpan sendiri ke folder " +
                        "Pictures/PLA Mata Netra dan langsung muncul " +
                        "di Galeri."
                )
                BagianBantuan(
                    "Cek Uang",
                    "Arahkan kamera ke uang kertas rupiah, di mana " +
                        "saja di layar. Aplikasi mengenali gambar yang " +
                        "tercetak pada uang itu lalu membacakan " +
                        "nominalnya. Tidak perlu mencari angka dan " +
                        "tidak perlu menebak warna. Bila belum yakin, " +
                        "aplikasi berkata belum terbaca, tidak " +
                        "mengarang nominal. Fitur ini mengenali " +
                        "gambar pada uang, bukan memeriksa keaslian " +
                        "uang. Butuh cahaya cukup; uang lusuh atau " +
                        "terlipat bisa tidak terbaca."
                )
                BagianBantuan(
                    "Edit Otomatis Foto",
                    "Foto wajah otomatis dirapikan oleh aplikasi " +
                        "sebelum disimpan: ditegakkan, dipotong " +
                        "berpusat pada wajah, diterangkan, dan " +
                        "warnanya dirapikan, supaya siap langsung " +
                        "dibagikan. Bisa dimatikan di Pengaturan " +
                        "bila ingin foto asli yang tetap tegak."
                )
                BagianBantuan(
                    "Pengaturan kamera",
                    "Kamera belakang hanya memakai kamera belakang. " +
                        "Kamera depan hanya memakai kamera depan. " +
                        "Keduanya mencoba belakang dulu, lalu depan " +
                        "bila belakang tidak bisa dipakai. Kamera " +
                        "yang terpasang diumumkan. Ketuk penanda " +
                        "flash untuk mengganti flash. Flash otomatis " +
                        "menyala saat gelap dan mati saat terang."
                )
                BagianBantuan(
                    "Pengaturan foto",
                    "Format JPG hemat ruang, PNG paling besar, " +
                        "WEBP paling hemat. Ukuran foto adalah batas " +
                        "sisi terpanjang, 1200 sampai 2560 piksel; " +
                        "foto tidak diperbesar melebihi gambar kamera. " +
                        "Mode foto sekali " +
                        "per posisi mengambil satu foto, lalu " +
                        "memotret lagi hanya bila wajah berpindah " +
                        "atau hilang lalu muncul lagi. Mode " +
                        "berulang memotret tiap sekitar 5 detik " +
                        "selama wajah terdeteksi."
                )
                BagianBantuan(
                    "Versi",
                    VersiAplikasi.pengumuman(this@MainActivity) +
                        ". Versi juga ada di Pengaturan, bagian Tentang."
                )
                Spacer(Modifier.height(PlaSpacing.l))
            }
        }
    }

    @Composable
    private fun BagianBantuan(judul: String, isi: String) {
        PlaSectionTitle(judul)
        Text(isi, style = MaterialTheme.typography.bodyLarge)
    }
}


private var versiSudahDiumumkan = false
