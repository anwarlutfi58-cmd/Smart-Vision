package id.pla.design

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Pemeriksa Standar Akses PLA di CI: pohon semantik tergabung
 * adalah kontrak yang dibaca pembaca layar, jadi mengujinya di
 * sini berarti regresi label, nama panel, pengumuman status, dan
 * persen kemajuan ketahuan sebelum rilis sampai ke Bos.
 * Berjalan sebagai unit test JVM (Robolectric), tanpa emulator.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PlaAksesTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun tampilkanLayarUji() {
        composeRule.setContent {
            PlaTheme {
                PlaScreen(title = "Beranda Uji") {
                    Column {
                        PlaMenuRow(
                            icon = PlaIcons.Help,
                            title = "Bantuan",
                            subtitle = "Cara memakai",
                            extraActions = listOf(
                                CustomAccessibilityAction("Buka Bantuan") { true }
                            )
                        ) { }
                        PlaLiveStatus("Terpasang")
                        PlaProgress(
                            label = "Kemajuan unduhan PLA Store",
                            percent = 42
                        )
                        PlaInfoRow("Versi", "1.0.1")
                        PlaStateRow("Tersambung", true, "Ya", "Belum")
                        PlaCheckRow("Saya paham", checked = true) { }
                        PlaLoading("Memuat daftar aplikasi")
                    }
                }
            }
        }
    }

    @Test
    fun layarPunyaNamaPanelUnik() {
        tampilkanLayarUji()
        composeRule.onNode(
            SemanticsMatcher.expectValue(
                SemanticsProperties.PaneTitle, "Beranda Uji"
            )
        ).assertExists()
    }

    @Test
    fun barisMenuSatuPerhentianBerlabelTindakan() {
        tampilkanLayarUji()
        val baris = composeRule
            .onNode(hasContentDescription("Bantuan, Cara memakai"))
            .assertIsDisplayed()
            .assertHasClickAction()
        val config = baris.fetchSemanticsNode().config
        assertEquals(Role.Button, config[SemanticsProperties.Role])
        assertEquals(
            "Buka Bantuan",
            config[SemanticsActions.OnClick].label
        )
        assertEquals(
            listOf("Buka Bantuan"),
            config[SemanticsActions.CustomActions].map { it.label }
        )
    }

    @Test
    fun statusPentingDiumumkanSopan() {
        tampilkanLayarUji()
        val status = composeRule
            .onNode(hasContentDescription("Terpasang"))
            .assertIsDisplayed()
        assertEquals(
            LiveRegionMode.Polite,
            status.fetchSemanticsNode().config[SemanticsProperties.LiveRegion]
        )
    }

    @Test
    fun kemajuanBisaDitanyaPersennya() {
        tampilkanLayarUji()
        val kemajuan = composeRule
            .onNode(hasContentDescription("Kemajuan unduhan PLA Store"))
            .assertIsDisplayed()
        val config = kemajuan.fetchSemanticsNode().config
        assertEquals(
            "42 persen",
            config[SemanticsProperties.StateDescription]
        )
        val rentang = config[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(42f, rentang.current, 0.001f)
        assertEquals(0f, rentang.range.start, 0.001f)
        assertEquals(100f, rentang.range.endInclusive, 0.001f)
    }

    @Test
    fun keadaanDiterbitkanTerpisahDariLabel() {
        tampilkanLayarUji()
        val versi = composeRule.onNode(hasContentDescription("Versi"))
        assertEquals(
            "1.0.1",
            versi.fetchSemanticsNode().config[
                SemanticsProperties.StateDescription
            ]
        )
        val tersambung = composeRule.onNode(hasContentDescription("Tersambung"))
        assertEquals(
            "Ya",
            tersambung.fetchSemanticsNode().config[
                SemanticsProperties.StateDescription
            ]
        )
        composeRule.onNode(hasContentDescription("Saya paham")).assertIsOn()
        composeRule
            .onNode(hasContentDescription("Memuat daftar aplikasi"))
            .assertIsDisplayed()
    }

    @Test
    fun tidakAdaLabelBerisiKataPeran() {
        tampilkanLayarUji()
        val simpulKlik = composeRule.onAllNodes(hasClickAction())
            .fetchSemanticsNodes()
        assertTrue("harus ada simpul bisa diklik", simpulKlik.isNotEmpty())
        for (simpul in simpulKlik) {
            val label = simpul.config.getOrElse(
                SemanticsProperties.ContentDescription
            ) { emptyList() }.joinToString(" ")
            assertFalse(
                "label tidak boleh menulis kata peran: $label",
                label.contains("tombol", ignoreCase = true)
            )
            assertTrue(
                "simpul bisa diklik wajib berlabel",
                label.isNotBlank()
            )
        }
    }
}
