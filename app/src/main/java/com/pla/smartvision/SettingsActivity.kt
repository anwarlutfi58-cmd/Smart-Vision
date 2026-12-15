package com.pla.smartvision

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import id.pla.design.PlaHairline
import id.pla.design.PlaInfoRow
import id.pla.design.PlaLiveStatus
import id.pla.design.PlaIcons
import id.pla.design.PlaScreen
import id.pla.design.PlaSectionTitle
import id.pla.design.PlaSpacing
import id.pla.design.PlaTheme
import id.pla.design.PlaTopBar

/**
 * Pengaturan PLA Mata Netra, gaya daftar WhatsApp: baris label dan
 * nilai sekarang, ketuk untuk memilih. Teks pendek; penjelasan
 * panjang ada di Bantuan pada layar utama.
 *
 * Nilai yang disimpan persis sama seperti sebelumnya lewat
 * SettingsManager (kunci dan pilihan tidak berubah), jadi
 * pengaturan lama Bos tetap terbaca apa adanya. Satu baris satu
 * perhentian pembaca layar: "Kamera, Belakang".
 */
class SettingsActivity : ComponentActivity() {

    private lateinit var settings: SettingsManager

    /** Naik setiap pilihan berubah supaya nilai baris digambar ulang. */
    private var versi by mutableIntStateOf(0)

    /** Pilihan yang sedang dibuka dialognya, null bila tidak ada. */
    private var pilihanTerbuka by mutableStateOf<Pilihan?>(null)

    /** Pengumuman sopan sesudah pilihan berubah. */
    private var pengumuman by mutableStateOf<String?>(null)

    private class Pilihan(
        val label: String,
        val opsi: List<String>,
        val terpilih: Int,
        val simpan: (Int) -> Unit
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsManager(this)
        setContent {
            PlaTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    PlaScreen(title = "Pengaturan PLA Mata Netra") {
                        LayarPengaturan()
                    }
                    pilihanTerbuka?.let { DialogPilihan(it) }
                }
            }
        }
    }

    @Composable
    private fun LayarPengaturan() {
        // Dibaca supaya layar digambar ulang sesudah pilihan berubah.
        @Suppress("UNUSED_EXPRESSION")
        versi
        Column(modifier = Modifier.fillMaxSize()) {
            PlaTopBar(title = "Pengaturan", onBack = { finish() })
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = PlaSpacing.screenMargin)
            ) {
                PlaLiveStatus(pengumuman)
                PlaSectionTitle("Kamera")
                BarisPengaturan(
                    label = "Kamera",
                    nilai = when (settings.cameraSetting) {
                        SettingsManager.CAMERA_FRONT -> "Depan"
                        SettingsManager.CAMERA_BOTH -> "Keduanya"
                        else -> "Belakang"
                    }
                ) {
                    bukaPilihan(
                        label = "Kamera",
                        opsi = listOf("Belakang", "Depan", "Keduanya"),
                        kunci = listOf(
                            SettingsManager.CAMERA_BACK,
                            SettingsManager.CAMERA_FRONT,
                            SettingsManager.CAMERA_BOTH
                        ),
                        sekarang = settings.cameraSetting
                    ) { settings.cameraSetting = it }
                }
                PlaHairline(insetStart = false)
                BarisPengaturan(
                    label = "Flash",
                    nilai = when (settings.flashMode) {
                        SettingsManager.FLASH_OFF -> "Nonaktif"
                        SettingsManager.FLASH_ON -> "Aktif"
                        else -> "Otomatis"
                    }
                ) {
                    bukaPilihan(
                        label = "Flash",
                        opsi = listOf("Nonaktif", "Aktif", "Otomatis"),
                        kunci = listOf(
                            SettingsManager.FLASH_OFF,
                            SettingsManager.FLASH_ON,
                            SettingsManager.FLASH_AUTO
                        ),
                        sekarang = settings.flashMode
                    ) { settings.flashMode = it }
                }

                PlaSectionTitle("Foto wajah")
                BarisPengaturan(
                    label = "Foto otomatis",
                    nilai = if (settings.autoCaptureFace) "Aktif" else "Nonaktif"
                ) {
                    bukaPilihanBoolean(
                        label = "Foto otomatis",
                        sekarang = settings.autoCaptureFace
                    ) { settings.autoCaptureFace = it }
                }
                PlaHairline(insetStart = false)
                BarisPengaturan(
                    label = "Mode foto",
                    nilai = if (settings.faceCaptureMode == SettingsManager.CAPTURE_REPEAT) {
                        "Berulang"
                    } else {
                        "Sekali per posisi"
                    }
                ) {
                    bukaPilihan(
                        label = "Mode foto",
                        opsi = listOf("Sekali per posisi", "Berulang"),
                        kunci = listOf(
                            SettingsManager.CAPTURE_ONCE,
                            SettingsManager.CAPTURE_REPEAT
                        ),
                        sekarang = settings.faceCaptureMode
                    ) { settings.faceCaptureMode = it }
                }
                PlaHairline(insetStart = false)
                BarisPengaturan(
                    label = "Edit otomatis",
                    nilai = if (settings.autoEditPhoto) "Aktif" else "Nonaktif"
                ) {
                    bukaPilihanBoolean(
                        label = "Edit otomatis",
                        sekarang = settings.autoEditPhoto
                    ) { settings.autoEditPhoto = it }
                }
                PlaHairline(insetStart = false)
                BarisPengaturan(
                    label = "Format foto",
                    nilai = when (settings.imageFormat) {
                        SettingsManager.FORMAT_PNG -> "PNG"
                        SettingsManager.FORMAT_WEBP -> "WEBP"
                        else -> "JPG"
                    }
                ) {
                    bukaPilihan(
                        label = "Format foto",
                        opsi = listOf("JPG", "PNG", "WEBP"),
                        kunci = listOf(
                            SettingsManager.FORMAT_JPG,
                            SettingsManager.FORMAT_PNG,
                            SettingsManager.FORMAT_WEBP
                        ),
                        sekarang = settings.imageFormat
                    ) { settings.imageFormat = it }
                }
                PlaHairline(insetStart = false)
                BarisPengaturan(
                    label = "Ukuran foto",
                    nilai = "${settings.imageSize} piksel"
                ) {
                    val ukuran = SettingsManager.IMAGE_SIZE_OPTIONS.toList()
                    pilihanTerbuka = Pilihan(
                        label = "Ukuran foto",
                        opsi = ukuran.map { "$it piksel" },
                        terpilih = ukuran.indexOf(settings.imageSize)
                            .let {
                                if (it >= 0) it
                                else ukuran.indexOf(SettingsManager.DEFAULT_IMAGE_SIZE)
                            }
                    ) { pos ->
                        settings.imageSize = ukuran[pos]
                        versi++
                        pengumuman = "Ukuran foto: ${ukuran[pos]} piksel"
                    }
                }
                PlaSectionTitle("Tentang")
                PlaInfoRow(
                    label = "Versi",
                    value = VersiAplikasi.nama(this@SettingsActivity)
                )
                Spacer(Modifier.height(PlaSpacing.l))
            }
        }
    }

    private fun bukaPilihan(
        label: String,
        opsi: List<String>,
        kunci: List<String>,
        sekarang: String,
        simpan: (String) -> Unit
    ) {
        pilihanTerbuka = Pilihan(
            label = label,
            opsi = opsi,
            terpilih = kunci.indexOf(sekarang).coerceAtLeast(0)
        ) { pos ->
            simpan(kunci[pos])
            versi++
            pengumuman = "$label: ${opsi[pos]}"
        }
    }

    private fun bukaPilihanBoolean(
        label: String,
        sekarang: Boolean,
        simpan: (Boolean) -> Unit
    ) {
        pilihanTerbuka = Pilihan(
            label = label,
            opsi = listOf("Nonaktif", "Aktif"),
            terpilih = if (sekarang) 1 else 0
        ) { pos ->
            simpan(pos == 1)
            versi++
            pengumuman = "$label: ${if (pos == 1) "Aktif" else "Nonaktif"}"
        }
    }

    /** Baris label-nilai seragam, satu perhentian pembaca layar. */
    @Composable
    private fun BarisPengaturan(label: String, nilai: String, onClick: () -> Unit) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = PlaSpacing.menuRow)
                .semantics(mergeDescendants = true) {
                    contentDescription = label
                    stateDescription = nilai
                    role = Role.Button
                }
                .clickable(onClickLabel = "Pilih $label", onClick = onClick)
                .padding(vertical = PlaSpacing.s),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                label,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                nilai,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(PlaSpacing.s))
            Icon(
                PlaIcons.ChevronRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp)
            )
        }
    }

    /** Dialog pilihan: baris radio besar, ketuk langsung tersimpan. */
    @Composable
    private fun DialogPilihan(pilihan: Pilihan) {
        AlertDialog(
            onDismissRequest = { pilihanTerbuka = null },
            title = { Text(pilihan.label) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 400.dp)) {
                    itemsIndexed(pilihan.opsi) { pos, teks ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = PlaSpacing.button)
                                .semantics(mergeDescendants = true) {
                                    contentDescription = teks
                                    stateDescription =
                                        if (pos == pilihan.terpilih) "terpilih"
                                        else "tidak terpilih"
                                }
                                .selectable(
                                    selected = pos == pilihan.terpilih,
                                    role = Role.RadioButton
                                ) {
                                    pilihan.simpan(pos)
                                    pilihanTerbuka = null
                                }
                                .padding(vertical = PlaSpacing.s),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = pos == pilihan.terpilih,
                                onClick = null
                            )
                            Spacer(Modifier.width(PlaSpacing.s))
                            Text(teks, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { pilihanTerbuka = null }) {
                    Text("Batal")
                }
            }
        )
    }
}
