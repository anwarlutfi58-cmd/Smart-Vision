package id.pla.design

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Shapes
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Sistem desain PLA bersama.
 *
 * Satu-satunya tempat keputusan desain tinggal: token warna Material
 * Design 3 (terang dan gelap dari warna benih hijau PLA yang sama),
 * skala huruf baku, bentuk, jarak kelipatan 8dp, ikon garis buatan
 * sendiri, dan komponen baris daftar / tombol / banner yang dipakai
 * semua layar. Layar hanya menyusun komponen ini; tidak ada warna
 * mentah dan tidak ada ukuran karangan di kode layar.
 *
 * Standar Bos rasa: sekelas WhatsApp/Facebook/TikTok/Telegram —
 * menu rapi, teks pendek — dirancang dari tangan tunanetra: satu
 * baris daftar satu perhentian pembaca layar, target sentuh besar,
 * makna tidak pernah hanya dari warna.
 *
 * Standar Akses PLA (belajar topik 4): setiap layar dibungkus
 * [PlaScreen] dengan nama panel unik supaya pindah layar
 * terdengar; hasil penting diumumkan sopan lewat
 * [PlaLiveStatus], bukan Toast; kemajuan bisa ditanya persennya
 * lewat [PlaProgress] tanpa mengoceh; keadaan kaya diterbitkan
 * sebagai stateDescription, label tetap pendek dan tidak
 * menulis kata peran. Semantik benar = terbaca pembaca layar
 * mana pun: CSR, TalkBack, dan PLA Pembaca Layar kelak.
 */

// ---------------------------------------------------------------------
// Token jarak (kelipatan 8dp, 4dp hanya penyesuaian kecil di komponen)
// ---------------------------------------------------------------------

object PlaSpacing {
    val xs = 4.dp
    val s = 8.dp
    val m = 16.dp
    val l = 24.dp
    val xl = 32.dp
    /** Margin kiri-kanan layar, sama di semua layar. */
    val screenMargin = 16.dp
    /** Target sentuh minimum. */
    val touchMin = 48.dp
    /** Tinggi baris menu utama PLA. */
    val menuRow = 64.dp
    /** Tinggi tombol utama. */
    val button = 56.dp
}

// ---------------------------------------------------------------------
// Token warna: peran Material Design 3, bukan warna mentah di layar
// ---------------------------------------------------------------------

private val PlaLightColors = lightColorScheme(
    primary = Color(0xFF2E7D32),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFCDECCB),
    onPrimaryContainer = Color(0xFF0B3D14),
    secondary = Color(0xFF4C6350),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD0E8D2),
    onSecondaryContainer = Color(0xFF0A2012),
    tertiary = Color(0xFF3E6373),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFC2E8F7),
    onTertiaryContainer = Color(0xFF001F29),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF7FAF5),
    onBackground = Color(0xFF191D18),
    surface = Color(0xFFF7FAF5),
    onSurface = Color(0xFF191D18),
    surfaceVariant = Color(0xFFDEE5DA),
    onSurfaceVariant = Color(0xFF42493F),
    outline = Color(0xFF72796E),
    outlineVariant = Color(0xFFC2C9BE),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F5EE),
    surfaceContainer = Color(0xFFEBF0E8),
    surfaceContainerHigh = Color(0xFFE5EBE1),
    surfaceContainerHighest = Color(0xFFDFE6DB),
    inverseSurface = Color(0xFF2D322C),
    inverseOnSurface = Color(0xFFEFF2EB),
    inversePrimary = Color(0xFF8FD694)
)

private val PlaDarkColors = darkColorScheme(
    primary = Color(0xFF8FD694),
    onPrimary = Color(0xFF06390F),
    primaryContainer = Color(0xFF14551F),
    onPrimaryContainer = Color(0xFFB9F0B4),
    secondary = Color(0xFFB1CCB4),
    onSecondary = Color(0xFF1E3524),
    secondaryContainer = Color(0xFF354D39),
    onSecondaryContainer = Color(0xFFD0E8D2),
    tertiary = Color(0xFFA6CBD9),
    onTertiary = Color(0xFF0B3542),
    tertiaryContainer = Color(0xFF234B5A),
    onTertiaryContainer = Color(0xFFC2E8F7),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF101410),
    onBackground = Color(0xFFE0E4DC),
    surface = Color(0xFF101410),
    onSurface = Color(0xFFE0E4DC),
    surfaceVariant = Color(0xFF42493F),
    onSurfaceVariant = Color(0xFFC2C9BE),
    outline = Color(0xFF8C9388),
    outlineVariant = Color(0xFF42493F),
    surfaceContainerLowest = Color(0xFF0B0F0B),
    surfaceContainerLow = Color(0xFF191D18),
    surfaceContainer = Color(0xFF1D211C),
    surfaceContainerHigh = Color(0xFF272B26),
    surfaceContainerHighest = Color(0xFF323631),
    inverseSurface = Color(0xFFE0E4DC),
    inverseOnSurface = Color(0xFF2D322C),
    inversePrimary = Color(0xFF2E7D32)
)

/** Warna keadaan hati-hati (kuning), berpasangan dan lulus kontras. */
object PlaWarning {
    @Composable
    fun container(): Color =
        if (isSystemInDarkTheme()) Color(0xFF5C4300) else Color(0xFFFDEBC8)

    @Composable
    fun onContainer(): Color =
        if (isSystemInDarkTheme()) Color(0xFFFFE1A8) else Color(0xFF5C3D00)
}

// ---------------------------------------------------------------------
// Skala huruf baku Material Design 3 (peran, bukan ukuran karangan)
// ---------------------------------------------------------------------

private val PlaTypography = Typography(
    titleLarge = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Medium),
    titleMedium = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium),
    titleSmall = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 24.sp),
    bodyMedium = TextStyle(fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
)

private val PlaShapes = Shapes(
    extraSmall = RoundedCornerShape(4.dp),
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

/** Tema PLA: terang dan gelap mengikuti sistem, token yang sama. */
@Composable
fun PlaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) PlaDarkColors else PlaLightColors,
        typography = PlaTypography,
        shapes = PlaShapes,
        content = content
    )
}

// ---------------------------------------------------------------------
// Ikon garis buatan sendiri (satu set, satu gaya, tanpa emoji)
// ---------------------------------------------------------------------

private fun plaIcon(name: String, block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathFillType = PathFillType.NonZero
        ) { block() }
    }.build()

private fun PathBuilder.circle(cx: Float, cy: Float, r: Float) {
    moveTo(cx - r, cy)
    arcTo(r, r, 0f, true, true, cx + r, cy)
    arcTo(r, r, 0f, true, true, cx - r, cy)
    close()
}

object PlaIcons {
    /** Berkas APK dengan panah turun. */
    val FileApk: ImageVector = plaIcon("FileApk") {
        moveTo(6f, 3f); lineTo(14f, 3f); lineTo(18f, 7f); lineTo(18f, 21f)
        lineTo(6f, 21f); close()
        moveTo(14f, 3f); lineTo(14f, 7f); lineTo(18f, 7f)
        moveTo(12f, 11f); lineTo(12f, 16f)
        moveTo(9.5f, 13.5f); lineTo(12f, 16f); lineTo(14.5f, 13.5f)
    }

    /** Jam riwayat. */
    val History: ImageVector = plaIcon("History") {
        circle(12f, 12f, 8.5f)
        moveTo(12f, 7.5f); lineTo(12f, 12f); lineTo(15.5f, 14f)
    }

    /** Kisi aplikasi. */
    val Apps: ImageVector = plaIcon("Apps") {
        moveTo(4f, 4f); lineTo(10f, 4f); lineTo(10f, 10f); lineTo(4f, 10f); close()
        moveTo(14f, 4f); lineTo(20f, 4f); lineTo(20f, 10f); lineTo(14f, 10f); close()
        moveTo(4f, 14f); lineTo(10f, 14f); lineTo(10f, 20f); lineTo(4f, 20f); close()
        moveTo(14f, 14f); lineTo(20f, 14f); lineTo(20f, 20f); lineTo(14f, 20f); close()
    }

    /** Colokan sambungan. */
    val Plug: ImageVector = plaIcon("Plug") {
        moveTo(9f, 3f); lineTo(9f, 8f)
        moveTo(15f, 3f); lineTo(15f, 8f)
        moveTo(6f, 8f); lineTo(18f, 8f); lineTo(18f, 12f)
        curveTo(18f, 15.5f, 15.5f, 17f, 12f, 17f)
        curveTo(8.5f, 17f, 6f, 15.5f, 6f, 12f)
        close()
        moveTo(12f, 17f); lineTo(12f, 21f)
    }

    /** Kotak arsip. */
    val Archive: ImageVector = plaIcon("Archive") {
        moveTo(3f, 7f); lineTo(21f, 7f); lineTo(19.5f, 20f); lineTo(4.5f, 20f); close()
        moveTo(3f, 7f); lineTo(5f, 3.5f); lineTo(19f, 3.5f); lineTo(21f, 7f)
        moveTo(9.5f, 12f); lineTo(14.5f, 12f)
    }

    /** Tanda tanya bantuan (lingkaran + titik). */
    val Help: ImageVector = plaIcon("Help") {
        circle(12f, 12f, 8.5f)
        moveTo(9.5f, 9.5f)
        curveTo(9.5f, 7.8f, 10.6f, 7f, 12f, 7f)
        curveTo(13.4f, 7f, 14.5f, 7.9f, 14.5f, 9.3f)
        curveTo(14.5f, 11f, 12f, 11.2f, 12f, 13.5f)
        moveTo(12f, 16.8f); lineTo(12f, 17f)
    }

    /** Perisai perlindungan dengan centang. */
    val Shield: ImageVector = plaIcon("Shield") {
        moveTo(12f, 3f); lineTo(19f, 5.5f); lineTo(19f, 11f)
        curveTo(19f, 16.5f, 16f, 19.5f, 12f, 21f)
        curveTo(8f, 19.5f, 5f, 16.5f, 5f, 11f)
        lineTo(5f, 5.5f); close()
        moveTo(9f, 11.5f); lineTo(11.2f, 13.7f); lineTo(15f, 9.8f)
    }

    val Check: ImageVector = plaIcon("Check") {
        moveTo(5f, 12.5f); lineTo(10f, 17.5f); lineTo(19f, 7f)
    }

    val Close: ImageVector = plaIcon("Close") {
        moveTo(6f, 6f); lineTo(18f, 18f)
        moveTo(18f, 6f); lineTo(6f, 18f)
    }

    /** Segitiga peringatan. */
    val Warning: ImageVector = plaIcon("Warning") {
        moveTo(12f, 4f); lineTo(21f, 20f); lineTo(3f, 20f); close()
        moveTo(12f, 10f); lineTo(12f, 14.5f)
        moveTo(12f, 17.2f); lineTo(12f, 17.4f)
    }

    val ChevronRight: ImageVector = plaIcon("ChevronRight") {
        moveTo(9f, 5f); lineTo(16f, 12f); lineTo(9f, 19f)
    }

    val ArrowBack: ImageVector = plaIcon("ArrowBack") {
        moveTo(20f, 12f); lineTo(5f, 12f)
        moveTo(11f, 6f); lineTo(5f, 12f); lineTo(11f, 18f)
    }

    val Refresh: ImageVector = plaIcon("Refresh") {
        moveTo(20f, 12f)
        arcTo(8f, 8f, 0f, true, true, 4f, 12f)
        arcTo(8f, 8f, 0f, true, true, 20f, 12f)
        moveTo(20f, 5f); lineTo(20f, 10f); lineTo(15f, 10f)
    }

    val Trash: ImageVector = plaIcon("Trash") {
        moveTo(4f, 7f); lineTo(20f, 7f)
        moveTo(9f, 7f); lineTo(9.5f, 4f); lineTo(14.5f, 4f); lineTo(15f, 7f)
        moveTo(6f, 7f); lineTo(7f, 20f); lineTo(17f, 20f); lineTo(18f, 7f)
        moveTo(10f, 11f); lineTo(10.3f, 16f)
        moveTo(14f, 11f); lineTo(13.7f, 16f)
    }

    val Search: ImageVector = plaIcon("Search") {
        circle(11f, 11f, 6.5f)
        moveTo(16f, 16f); lineTo(20.5f, 20.5f)
    }

    /** Panah pasang ke baki. */
    val Install: ImageVector = plaIcon("Install") {
        moveTo(12f, 4f); lineTo(12f, 14f)
        moveTo(7.5f, 10f); lineTo(12f, 14.5f); lineTo(16.5f, 10f)
        moveTo(4f, 18f); lineTo(4f, 20f); lineTo(20f, 20f); lineTo(20f, 18f)
    }

    /** Buka aplikasi (panah keluar kotak). */
    val Open: ImageVector = plaIcon("Open") {
        moveTo(14f, 4f); lineTo(20f, 4f); lineTo(20f, 10f)
        moveTo(20f, 4f); lineTo(11f, 13f)
        moveTo(19f, 14f); lineTo(19f, 20f); lineTo(5f, 20f); lineTo(5f, 6f); lineTo(10f, 6f)
    }

    /** Kunci izin. */
    val Key: ImageVector = plaIcon("Key") {
        circle(8f, 15f, 4.5f)
        moveTo(11.2f, 11.8f); lineTo(20f, 3f)
        moveTo(16.5f, 6.5f); lineTo(19f, 9f)
        moveTo(13.8f, 9.2f); lineTo(16f, 11.4f)
    }

    /** Tas belanja toko. */
    val Store: ImageVector = plaIcon("Store") {
        moveTo(5f, 8f); lineTo(19f, 8f); lineTo(18f, 20f); lineTo(6f, 20f); close()
        moveTo(9f, 10f); lineTo(9f, 6f)
        curveTo(9f, 4.3f, 10.3f, 3f, 12f, 3f)
        curveTo(13.7f, 3f, 15f, 4.3f, 15f, 6f)
        lineTo(15f, 10f)
    }

    /** Putuskan sambungan (rantai putus). */
    val Unlink: ImageVector = plaIcon("Unlink") {
        moveTo(10f, 14f); lineTo(7.5f, 16.5f)
        curveTo(5.5f, 18.5f, 5.5f, 20f, 7f, 21f)
        moveTo(14f, 10f); lineTo(16.5f, 7.5f)
        curveTo(18.5f, 5.5f, 20f, 5.5f, 21f, 7f)
        moveTo(4f, 12f); lineTo(8f, 12f)
        moveTo(16f, 12f); lineTo(20f, 12f)
    }

    /** Uang kertas dengan lingkaran di tengah. */
    val Money: ImageVector = plaIcon("Money") {
        moveTo(3f, 7f); lineTo(21f, 7f); lineTo(21f, 17f); lineTo(3f, 17f); close()
        circle(12f, 12f, 3f)
        moveTo(6f, 10f); lineTo(6f, 10.2f)
        moveTo(18f, 13.8f); lineTo(18f, 14f)
    }

    /** Tetes warna. */
    val ColorDrop: ImageVector = plaIcon("ColorDrop") {
        moveTo(12f, 3.5f)
        curveTo(12f, 3.5f, 6f, 10.5f, 6f, 14.5f)
        curveTo(6f, 18f, 8.7f, 20.5f, 12f, 20.5f)
        curveTo(15.3f, 20.5f, 18f, 18f, 18f, 14.5f)
        curveTo(18f, 10.5f, 12f, 3.5f, 12f, 3.5f)
        close()
    }

    /** Wajah: lingkaran, dua mata, senyum. */
    val Face: ImageVector = plaIcon("Face") {
        circle(12f, 12f, 8.5f)
        moveTo(9f, 10f); lineTo(9f, 10.2f)
        moveTo(15f, 10f); lineTo(15f, 10.2f)
        moveTo(8.5f, 14.5f)
        curveTo(10f, 16.3f, 14f, 16.3f, 15.5f, 14.5f)
    }

    /** Roda gigi pengaturan. */
    val Settings: ImageVector = plaIcon("Settings") {
        circle(12f, 12f, 3.2f)
        moveTo(12f, 3f); lineTo(12f, 6f)
        moveTo(12f, 18f); lineTo(12f, 21f)
        moveTo(3f, 12f); lineTo(6f, 12f)
        moveTo(18f, 12f); lineTo(21f, 12f)
        moveTo(5.6f, 5.6f); lineTo(7.7f, 7.7f)
        moveTo(16.3f, 16.3f); lineTo(18.4f, 18.4f)
        moveTo(18.4f, 5.6f); lineTo(16.3f, 7.7f)
        moveTo(7.7f, 16.3f); lineTo(5.6f, 18.4f)
    }
}

// ---------------------------------------------------------------------
// Komponen bersama
// ---------------------------------------------------------------------

/**
 * Pembungkus layar Standar Akses PLA: nama panel unik per layar
 * (paneTitle) supaya pembaca layar mengumumkan layar baru saat
 * berpindah, misalnya "Beranda PLA Store" atau "Hasil
 * pemeriksaan". Isi layar tidak digabung semantiknya; setiap baris
 * tetap perhentian sendiri. Panggil dengan key(namaLayar) di titik
 * pindah layar supaya panel baru benar-benar node baru.
 */
@Composable
fun PlaScreen(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    Box(
        modifier = modifier
            .fillMaxSize()
            .semantics { paneTitle = title }
    ) {
        content()
    }
}

/**
 * Status penting yang diumumkan sopan (live region polite):
 * hasil pasang, gagal, selesai, terhubung. Menggantikan Toast
 * untuk hasil penting karena Toast bisa terlewat pembaca layar
 * dan tidak bisa difokus ulang; status ini tinggal di layar dan
 * bisa dibaca lagi. Hanya perubahan status penting yang masuk
 * sini — persen berjalan tidak, itu tempatnya [PlaProgress].
 * Teks kosong tidak menampilkan apa-apa.
 */
@Composable
fun PlaLiveStatus(
    text: String?,
    modifier: Modifier = Modifier,
    isError: Boolean = false
) {
    if (text.isNullOrBlank()) return
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) MaterialTheme.colorScheme.error
        else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                liveRegion = LiveRegionMode.Polite
                contentDescription = text
            }
            .padding(vertical = PlaSpacing.s)
    )
}

/**
 * Keadaan memuat berlabel: pemutar plus kata apa yang dimuat,
 * satu perhentian pembaca layar. Pemutar tanpa label tidak
 * memberi tahu pengguna apa pun.
 */
@Composable
fun PlaLoading(label: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = PlaSpacing.touchMin)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = "sedang berjalan"
            }
            .padding(vertical = PlaSpacing.s),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(modifier = Modifier.size(24.dp))
        Spacer(Modifier.width(PlaSpacing.m))
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Kemajuan yang bisa ditanya: persen diterbitkan sebagai
 * stateDescription dan rangeInfo, jadi pengguna memfokus
 * kemajuan ini kapan ia mau tahu "sudah berapa persen", tanpa
 * aplikasi mengoceh tiap persen berubah. Pengumuman hanya pada
 * tonggak dan hasil akhir, lewat [PlaLiveStatus]. Persen null
 * berarti kemajuan tidak terukur.
 */
@Composable
fun PlaProgress(
    label: String,
    percent: Int?,
    modifier: Modifier = Modifier
) {
    val persen = percent?.coerceIn(0, 100)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = PlaSpacing.touchMin)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = if (persen != null) {
                    "$persen persen"
                } else {
                    "sedang berjalan"
                }
                if (persen != null) {
                    progressBarRangeInfo =
                        ProgressBarRangeInfo(persen.toFloat(), 0f..100f)
                }
            }
            .padding(vertical = PlaSpacing.s),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (persen != null) {
            LinearProgressIndicator(
                progress = { persen / 100f },
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(PlaSpacing.m))
            Text(
                "$persen%",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            LinearProgressIndicator(modifier = Modifier.weight(1f))
        }
    }
}

/** Bilah atas: judul pendek, tombol kembali bila perlu, maks 2 aksi. */
@Composable
fun PlaTopBar(
    title: String,
    onBack: (() -> Unit)? = null,
    actionIcon: ImageVector? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    secondActionIcon: ImageVector? = null,
    secondActionLabel: String? = null,
    onSecondAction: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = PlaSpacing.s),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack, modifier = Modifier.size(PlaSpacing.touchMin)) {
                Icon(PlaIcons.ArrowBack, contentDescription = "Kembali")
            }
        } else {
            Spacer(Modifier.width(PlaSpacing.s))
        }
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .semantics { heading() }
        )
        if (actionIcon != null && onAction != null) {
            IconButton(onClick = onAction, modifier = Modifier.size(PlaSpacing.touchMin)) {
                Icon(actionIcon, contentDescription = actionLabel)
            }
        }
        if (secondActionIcon != null && onSecondAction != null) {
            IconButton(
                onClick = onSecondAction,
                modifier = Modifier.size(PlaSpacing.touchMin)
            ) {
                Icon(secondActionIcon, contentDescription = secondActionLabel)
            }
        }
    }
}

/** Judul kelompok: heading untuk pembaca layar, teks pendek. */
@Composable
fun PlaSectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .padding(top = PlaSpacing.l, bottom = PlaSpacing.s)
            .semantics { heading() }
    )
}

/** Garis rambut pemisah, mulai dari teks (seperti daftar WhatsApp). */
@Composable
fun PlaHairline(insetStart: Boolean = true) {
    HorizontalDivider(
        modifier = Modifier.padding(start = if (insetStart) 72.dp else 0.dp),
        thickness = 1.dp,
        color = MaterialTheme.colorScheme.outlineVariant
    )
}

/**
 * Baris daftar seragam PLA: ikon dalam lingkaran kiri, judul satu
 * baris, keterangan satu baris pudar bila menambah informasi, panah
 * kanan. Satu baris = satu perhentian pembaca layar dengan
 * pengumuman utuh pendek. Tinggi minimum 64dp.
 */
@Composable
fun PlaMenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClickLabel: String? = null,
    stateText: String? = null,
    extraActions: List<CustomAccessibilityAction> = emptyList(),
    onClick: () -> Unit
) {
    val description = if (subtitle.isNullOrBlank()) title else "$title, $subtitle"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PlaSpacing.menuRow)
            .semantics(mergeDescendants = true) {
                contentDescription = description
                role = Role.Button
                if (!stateText.isNullOrBlank()) {
                    stateDescription = stateText
                }
                if (extraActions.isNotEmpty()) {
                    customActions = extraActions
                }
            }
            .clickable(
                onClickLabel = onClickLabel ?: "Buka $title",
                onClick = onClick
            )
            .padding(horizontal = PlaSpacing.xs, vertical = PlaSpacing.s),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.size(22.dp)
            )
        }
        Spacer(Modifier.width(PlaSpacing.m))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Icon(
            PlaIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
}

/**
 * Baris informasi label-nilai: label pudar di atas, nilai di bawah.
 * Satu perhentian pembaca layar, pengumuman "label, nilai".
 */
@Composable
fun PlaInfoRow(label: String, value: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PlaSpacing.touchMin)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = value
            }
            .padding(vertical = PlaSpacing.s)
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Baris keadaan: ikon centang/silang + label + nilai keadaan kata. */
@Composable
fun PlaStateRow(label: String, ok: Boolean, okText: String, notOkText: String) {
    val value = if (ok) okText else notOkText
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PlaSpacing.touchMin)
            .semantics(mergeDescendants = true) {
                contentDescription = label
                stateDescription = value
            }
            .padding(vertical = PlaSpacing.s),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            if (ok) PlaIcons.Check else PlaIcons.Close,
            contentDescription = null,
            tint = if (ok) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.error,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(PlaSpacing.m))
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/**
 * Banner status HIJAU/MERAH Bos rasa, dengan kata selalu menyertai
 * warna: HIJAU = lolos, siap; MERAH = bermasalah, perbaiki dulu.
 * Kuning = hati-hati. Judul pendek, pesan satu baris pendek.
 */
enum class PlaStatus { HIJAU, KUNING, MERAH }

@Composable
fun PlaStatusBanner(
    status: PlaStatus,
    title: String,
    message: String,
    announce: Boolean = false
) {
    val container: Color
    val onContainer: Color
    val icon: ImageVector
    val word: String
    when (status) {
        PlaStatus.HIJAU -> {
            container = MaterialTheme.colorScheme.primaryContainer
            onContainer = MaterialTheme.colorScheme.onPrimaryContainer
            icon = PlaIcons.Check
            word = "HIJAU"
        }
        PlaStatus.KUNING -> {
            container = PlaWarning.container()
            onContainer = PlaWarning.onContainer()
            icon = PlaIcons.Warning
            word = "KUNING"
        }
        PlaStatus.MERAH -> {
            container = MaterialTheme.colorScheme.errorContainer
            onContainer = MaterialTheme.colorScheme.onErrorContainer
            icon = PlaIcons.Warning
            word = "MERAH"
        }
    }
    Surface(
        color = container,
        contentColor = onContainer,
        shape = MaterialTheme.shapes.large,
        modifier = Modifier
            .fillMaxWidth()
            .semantics(mergeDescendants = true) {
                contentDescription = "$word, $title. $message"
                if (announce) {
                    liveRegion = LiveRegionMode.Polite
                }
            }
    ) {
        Row(
            modifier = Modifier.padding(PlaSpacing.m),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(onContainer.copy(alpha = 0.14f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = onContainer, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(PlaSpacing.m))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "$word — $title",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(message, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** Tombol utama pil 56dp, teks kata kerja pendek. */
@Composable
fun PlaPrimaryButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(percent = 50),
        modifier = modifier
            .fillMaxWidth()
            .height(PlaSpacing.button)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(PlaSpacing.s))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** Tombol kedua bergaris 56dp. */
@Composable
fun PlaSecondaryButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: ImageVector? = null,
    modifier: Modifier = Modifier
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(percent = 50),
        modifier = modifier
            .fillMaxWidth()
            .height(PlaSpacing.button)
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(PlaSpacing.s))
        }
        Text(text, style = MaterialTheme.typography.labelLarge)
    }
}

/** Keadaan kosong: satu baris pendek + satu tombol bila perlu. */
@Composable
fun PlaEmptyState(
    text: String,
    buttonText: String? = null,
    onButton: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = PlaSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(PlaSpacing.m)
    ) {
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (buttonText != null && onButton != null) {
            Button(
                onClick = onButton,
                shape = RoundedCornerShape(percent = 50),
                modifier = Modifier.height(PlaSpacing.touchMin),
                colors = ButtonDefaults.buttonColors()
            ) {
                Text(buttonText, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * Baris centang satu kontrol: seluruh baris bisa diketuk, satu
 * perhentian pembaca layar, keadaan diumumkan sebagai keadaan.
 */
@Composable
fun PlaCheckRow(text: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = PlaSpacing.menuRow)
            .toggleable(value = checked, role = Role.Checkbox) { onCheckedChange(it) }
            .semantics(mergeDescendants = true) { contentDescription = text }
            .padding(vertical = PlaSpacing.s),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Spacer(Modifier.width(PlaSpacing.s))
        Text(text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    }
}
