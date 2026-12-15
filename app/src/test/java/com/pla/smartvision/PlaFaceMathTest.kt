package com.pla.smartvision

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Uji logika murni detektor wajah PLA: anchor SSD, decode,
 * sigmoid, NMS berbobot, letterbox, dan rotasi. Tanpa Android,
 * tanpa model, tanpa emulator.
 */
class PlaFaceMathTest {

    private val eps = 0.0001f

    @Test
    fun anchorJumlahDanUrutanBenar() {
        val anchors = PlaFaceMath.anchors()
        assertEquals(896, anchors.size)
        // Stride 8, peta 16x16, 2 per sel: sel pertama dua kali,
        // lalu sel berikutnya.
        assertEquals(0.5f / 16f, anchors[0].x, eps)
        assertEquals(0.5f / 16f, anchors[0].y, eps)
        assertEquals(anchors[0], anchors[1])
        assertEquals(1.5f / 16f, anchors[2].x, eps)
        assertEquals(0.5f / 16f, anchors[2].y, eps)
        // Baris kedua peta 16x16 mulai sesudah 16 sel x 2 anchor.
        assertEquals(0.5f / 16f, anchors[32].x, eps)
        assertEquals(1.5f / 16f, anchors[32].y, eps)
        // Stride 16, peta 8x8, 6 per sel, mulai indeks 512.
        assertEquals(0.5f / 8f, anchors[512].x, eps)
        assertEquals(0.5f / 8f, anchors[512].y, eps)
        assertEquals(anchors[512], anchors[517])
        assertEquals(1.5f / 8f, anchors[518].x, eps)
        assertEquals(7.5f / 8f, anchors[895].x, eps)
        assertEquals(7.5f / 8f, anchors[895].y, eps)
    }

    @Test
    fun sigmoidBenarDanStabil() {
        assertEquals(0.5f, PlaFaceMath.sigmoid(0f), eps)
        assertEquals(0.880797f, PlaFaceMath.sigmoid(2f), 0.00001f)
        assertEquals(0.119203f, PlaFaceMath.sigmoid(-2f), 0.00001f)
        assertTrue(PlaFaceMath.sigmoid(1000f) > 0.999999f)
        assertTrue(PlaFaceMath.sigmoid(-1000f) < 0.000001f)
    }

    @Test
    fun decodeKotakDanTitikKunciBenar() {
        val regressors = FloatArray(896 * 16)
        val logits = FloatArray(896) { -10f }
        // Anchor 512 berpusat (0,0625; 0,0625). Geser pusat ke
        // (0,5; 0,5): dx = dy = 0,4375 x 128 = 56. Lebar dan
        // tinggi 0,5: 64. Kotak harus 0,25..0,75 kedua sumbu.
        val base = 512 * 16
        regressors[base] = 56f
        regressors[base + 1] = 56f
        regressors[base + 2] = 64f
        regressors[base + 3] = 64f
        // Titik kunci pertama ke (0,5; 0,4125).
        regressors[base + 4] = 56f
        regressors[base + 5] = 44.8f
        logits[512] = 2f

        val hasil = PlaFaceMath.decode(regressors, logits)
        assertEquals(1, hasil.size)
        val det = hasil[0]
        assertEquals(0.25f, det.left, eps)
        assertEquals(0.25f, det.top, eps)
        assertEquals(0.75f, det.right, eps)
        assertEquals(0.75f, det.bottom, eps)
        assertEquals(0.880797f, det.score, 0.00001f)
        assertEquals(6, det.keypoints.size)
        assertEquals(0.5f, det.keypoints[0].x, eps)
        assertEquals(0.4125f, det.keypoints[0].y, eps)
        // Titik kunci lain tanpa geseran tetap di pusat anchor.
        assertEquals(0.0625f, det.keypoints[1].x, eps)
        assertEquals(0.0625f, det.keypoints[1].y, eps)
    }

    @Test
    fun decodeMembuangSkorRendahDanUkuranRusak() {
        val regressors = FloatArray(896 * 16)
        val logits = FloatArray(896) { -10f }
        // Skor tinggi tapi lebar nol: harus dibuang.
        logits[0] = 5f
        regressors[2] = 0f
        regressors[3] = 64f
        // Ukuran wajar tapi skor di bawah ambang 0,5: dibuang.
        val base = 512 * 16
        regressors[base + 2] = 64f
        regressors[base + 3] = 64f
        logits[512] = -0.1f
        assertTrue(PlaFaceMath.decode(regressors, logits).isEmpty())
        // Ambang lebih rendah meloloskan yang kedua.
        val hasil = PlaFaceMath.decode(regressors, logits, 0.4f)
        assertEquals(1, hasil.size)
    }

    @Test
    fun iouBenar() {
        val a = PlaFaceDetection(0f, 0f, 0.5f, 0.5f, 0.9f)
        val b = PlaFaceDetection(0.25f, 0f, 0.75f, 0.5f, 0.8f)
        // Irisan 0,25x0,5=0,125; gabungan 0,25+0,25-0,125=0,375.
        assertEquals(0.125f / 0.375f, PlaFaceMath.iou(a, b), eps)
        assertEquals(1f, PlaFaceMath.iou(a, a), eps)
        val jauh = PlaFaceDetection(0.6f, 0.6f, 0.9f, 0.9f, 0.7f)
        assertEquals(0f, PlaFaceMath.iou(a, jauh), eps)
    }

    @Test
    fun nmsBerbobotMeleburDanMempertahankanYangJauh() {
        val kuat = PlaFaceDetection(
            0.20f, 0.20f, 0.60f, 0.60f, 0.9f,
            listOf(PlaPoint(0.40f, 0.40f))
        )
        val lemah = PlaFaceDetection(
            0.30f, 0.20f, 0.70f, 0.60f, 0.6f,
            listOf(PlaPoint(0.50f, 0.40f))
        )
        val jauh = PlaFaceDetection(0.75f, 0.75f, 0.95f, 0.95f, 0.7f)
        val hasil = PlaFaceMath.weightedNms(listOf(lemah, jauh, kuat))
        assertEquals(2, hasil.size)
        // Kelompok pertama: rata-rata berbobot 0,9 dan 0,6,
        // skor kelompok = skor terkuat.
        val gabungan = hasil[0]
        assertEquals(0.9f, gabungan.score, eps)
        assertEquals((0.20f * 0.9f + 0.30f * 0.6f) / 1.5f, gabungan.left, eps)
        assertEquals((0.60f * 0.9f + 0.70f * 0.6f) / 1.5f, gabungan.right, eps)
        assertEquals(0.20f, gabungan.top, eps)
        assertEquals(
            (0.40f * 0.9f + 0.50f * 0.6f) / 1.5f,
            gabungan.keypoints[0].x, eps
        )
        assertEquals(jauh, hasil[1])
    }

    @Test
    fun letterboxPotretDanLanskapBenar() {
        // Potret 480x640: skala 0,2, isi 96x128, padding x 16.
        val potret = PlaFaceMath.letterbox(480, 640)
        assertEquals(96, potret.scaledWidth)
        assertEquals(128, potret.scaledHeight)
        assertEquals(16f, potret.padX, eps)
        assertEquals(0f, potret.padY, eps)
        assertEquals(0f, potret.mapXFromLetterbox(16f / 128f), eps)
        assertEquals(1f, potret.mapXFromLetterbox(112f / 128f), eps)
        assertEquals(0.5f, potret.mapXFromLetterbox(0.5f), eps)
        assertEquals(0.25f, potret.mapYFromLetterbox(0.25f), eps)

        // Lanskap 640x480: isi 128x96, padding y 16.
        val lanskap = PlaFaceMath.letterbox(640, 480)
        assertEquals(128, lanskap.scaledWidth)
        assertEquals(96, lanskap.scaledHeight)
        assertEquals(0f, lanskap.padX, eps)
        assertEquals(16f, lanskap.padY, eps)
        assertEquals(0f, lanskap.mapYFromLetterbox(16f / 128f), eps)
        assertEquals(1f, lanskap.mapYFromLetterbox(112f / 128f), eps)

        // Persegi: tanpa padding.
        val persegi = PlaFaceMath.letterbox(500, 500)
        assertEquals(128, persegi.scaledWidth)
        assertEquals(0f, persegi.padX, eps)
        assertEquals(0f, persegi.padY, eps)

        // Bolak-balik harus kembali ke titik semula.
        for (v in listOf(0f, 0.13f, 0.5f, 0.87f, 1f)) {
            assertEquals(v, potret.mapXFromLetterbox(potret.mapXToLetterbox(v)), eps)
            assertEquals(v, potret.mapYFromLetterbox(potret.mapYToLetterbox(v)), eps)
            assertEquals(v, lanskap.mapXFromLetterbox(lanskap.mapXToLetterbox(v)), eps)
            assertEquals(v, lanskap.mapYFromLetterbox(lanskap.mapYToLetterbox(v)), eps)
        }
    }

    @Test
    fun letterboxMemetakanDanMenjepitKotak() {
        val potret = PlaFaceMath.letterbox(480, 640)
        // Kotak di tengah letterbox selebar separuh kanvas:
        // x 0,25..0,75 pada kanvas = piksel 32..96, dikurangi
        // padding 16 lalu dibagi 96 -> 0,1667..0,8333.
        val det = PlaFaceDetection(
            0.25f, 0.25f, 0.75f, 0.75f, 0.9f,
            listOf(PlaPoint(0.5f, 0.5f))
        )
        val mapped = potret.mapDetection(det)!!
        assertEquals(16f / 96f, mapped.left, eps)
        assertEquals(80f / 96f, mapped.right, eps)
        assertEquals(0.25f, mapped.top, eps)
        assertEquals(0.75f, mapped.bottom, eps)
        assertEquals(0.5f, mapped.keypoints[0].x, eps)
        assertEquals(0.5f, mapped.keypoints[0].y, eps)

        // Kotak seluruhnya di padding kiri: habis, jadi null.
        val diPadding = PlaFaceDetection(0f, 0.25f, 0.1f, 0.75f, 0.9f)
        assertNull(potret.mapDetection(diPadding))
    }

    @Test
    fun ubinDanPemetaannyaBenar() {
        val tiles = PlaFaceMath.tiles()
        assertEquals(4, tiles.size)
        assertEquals(PlaFaceMath.Tile(0f, 0f, 0.625f, 0.625f), tiles[0])
        assertEquals(PlaFaceMath.Tile(0.375f, 0.375f, 0.625f, 0.625f), tiles[3])
        // Seluruh gambar tertutup ubin: ujung terjauh mencapai 1.
        for (tile in tiles) {
            assertTrue(tile.left + tile.width <= 1f + eps)
            assertTrue(tile.top + tile.height <= 1f + eps)
        }
        // Kotak tengah ubin kanan-bawah: 0,375 + 0,25x0,625
        // sampai 0,375 + 0,75x0,625.
        val det = PlaFaceDetection(
            0.25f, 0.25f, 0.75f, 0.75f, 0.8f,
            listOf(PlaPoint(0.5f, 0.5f))
        )
        val mapped = PlaFaceMath.mapTileDetection(det, tiles[3])!!
        assertEquals(0.53125f, mapped.left, eps)
        assertEquals(0.53125f, mapped.top, eps)
        assertEquals(0.84375f, mapped.right, eps)
        assertEquals(0.84375f, mapped.bottom, eps)
        assertEquals(0.6875f, mapped.keypoints[0].x, eps)
        assertEquals(0.6875f, mapped.keypoints[0].y, eps)
        assertEquals(0.8f, mapped.score, eps)
    }

    @Test
    fun rotasiTitikKotakDanUkuranBenar() {
        // Titik mentah (0,25; 0,75) untuk tiap rotasi tegak.
        assertEquals(
            PlaPoint(0.25f, 0.75f),
            PlaFaceMath.rotatePointNormalized(0.25f, 0.75f, 0)
        )
        assertEquals(
            PlaPoint(0.25f, 0.25f),
            PlaFaceMath.rotatePointNormalized(0.25f, 0.75f, 90)
        )
        assertEquals(
            PlaPoint(0.75f, 0.25f),
            PlaFaceMath.rotatePointNormalized(0.25f, 0.75f, 180)
        )
        assertEquals(
            PlaPoint(0.75f, 0.75f),
            PlaFaceMath.rotatePointNormalized(0.25f, 0.75f, 270)
        )
        // Rotasi di luar rentang dinormalisasi.
        assertEquals(
            PlaFaceMath.rotatePointNormalized(0.25f, 0.75f, 90),
            PlaFaceMath.rotatePointNormalized(0.25f, 0.75f, 450)
        )
        assertEquals(
            PlaFaceMath.rotatePointNormalized(0.25f, 0.75f, 270),
            PlaFaceMath.rotatePointNormalized(0.25f, 0.75f, -90)
        )

        val kotak = PlaFaceDetection(0.1f, 0.2f, 0.4f, 0.6f, 0.9f)
        val putar90 = PlaFaceMath.rotateBoxNormalized(kotak, 90)
        assertEquals(0.4f, putar90.left, eps)
        assertEquals(0.1f, putar90.top, eps)
        assertEquals(0.8f, putar90.right, eps)
        assertEquals(0.4f, putar90.bottom, eps)
        val putar180 = PlaFaceMath.rotateBoxNormalized(kotak, 180)
        assertEquals(0.6f, putar180.left, eps)
        assertEquals(0.4f, putar180.top, eps)
        assertEquals(0.9f, putar180.right, eps)
        assertEquals(0.8f, putar180.bottom, eps)
        val putar270 = PlaFaceMath.rotateBoxNormalized(kotak, 270)
        assertEquals(0.2f, putar270.left, eps)
        assertEquals(0.6f, putar270.top, eps)
        assertEquals(0.6f, putar270.right, eps)
        assertEquals(0.9f, putar270.bottom, eps)

        assertEquals(Pair(640, 480), PlaFaceMath.uprightSize(640, 480, 0))
        assertEquals(Pair(480, 640), PlaFaceMath.uprightSize(640, 480, 90))
        assertEquals(Pair(640, 480), PlaFaceMath.uprightSize(640, 480, 180))
        assertEquals(Pair(480, 640), PlaFaceMath.uprightSize(640, 480, 270))
    }
}
