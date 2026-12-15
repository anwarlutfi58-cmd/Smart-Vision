package com.pla.smartvision

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pelurusan kontur uang buatan PLA sendiri, Kotlin murni tanpa
 * OpenCV dan tanpa Google. Langkahnya sama dengan skrip ukur
 * rektifikasi.py yang membuktikan pandangan kedua ini menaikkan
 * bingkai kamera realistis dari 24/56 menjadi 39/56 benar dan
 * Rp20.000 dari 3/8 menjadi 7/8:
 *
 * kecilkan sisi terpanjang ke 320, grayscale, box blur 3x3 dua
 * kali, gradien, ambang maks(28, persentil 93), convex hull titik
 * tepi, quad luas maksimum dari paling banyak 48 titik hull,
 * validasi luas/rasio/sudut/dukungan tepi, lalu warp bilinear
 * 640x284. Gagal validasi berarti null dan pemanggil memakai
 * letterbox polos sebagai cadangan aman.
 */
object PlaRektifikasi {

    private data class Titik(val x: Float, val y: Float)

    /** Bitmap uang yang diluruskan, atau null bila kontur tidak meyakinkan. */
    fun luruskan(sumber: Bitmap): Bitmap? {
        val quad = cariQuad(sumber) ?: return null
        return warp(sumber, quad, 640, 284)
    }

    private fun cariQuad(sumber: Bitmap): Array<Titik>? {
        val skala = 320f / max(sumber.width, sumber.height)
        val kecil = if (skala < 1f) {
            Bitmap.createScaledBitmap(
                sumber,
                max(8, (sumber.width * skala).roundToInt()),
                max(8, (sumber.height * skala).roundToInt()),
                true
            )
        } else {
            sumber
        }
        val w = kecil.width
        val h = kecil.height
        val piksel = IntArray(w * h)
        kecil.getPixels(piksel, 0, w, 0, 0, w, h)
        var abu = FloatArray(w * h) { i ->
            val p = piksel[i]
            (((p shr 16) and 0xFF) + ((p shr 8) and 0xFF) + (p and 0xFF)) / 3f
        }
        abu = blur3(blur3(abu, w, h), w, h)
        val mag = FloatArray(w * h)
        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val gx = abu[y * w + x + 1] - abu[y * w + x - 1]
                val gy = abu[(y + 1) * w + x] - abu[(y - 1) * w + x]
                mag[y * w + x] = hypot(gx, gy)
            }
        }
        val terurut = mag.copyOf().also { it.sort() }
        val persentil93 = terurut[((terurut.size - 1) * 0.93f).roundToInt()]
        val ambang = max(28f, persentil93)
        val titikTepi = ArrayList<Titik>()
        for (y in 0 until h) {
            for (x in 0 until w) {
                if (mag[y * w + x] >= ambang) titikTepi.add(Titik(x.toFloat(), y.toFloat()))
            }
        }
        if (titikTepi.size < 80) return null
        var hull = convexHull(titikTepi)
        if (hull.size < 4) return null
        if (hull.size > 48) {
            hull = List(48) { i ->
                hull[(i * (hull.size - 1) / 47f).roundToInt()]
            }
        }
        var terbaik: Array<Titik>? = null
        var luasTerbaik = -1f
        val n = hull.size
        for (i in 0 until n) for (j in i + 1 until n) {
            for (k in j + 1 until n) for (l in k + 1 until n) {
                val q = arrayOf(hull[i], hull[j], hull[k], hull[l])
                val luas = luasPoligon(q)
                if (luas > luasTerbaik) {
                    luasTerbaik = luas
                    terbaik = q
                }
            }
        }
        var q = terbaik ?: return null
        q = urutkanQuad(q)
        val luas = luasPoligon(q)
        val frac = luas / (w * h).toFloat()
        val sisi = FloatArray(4) { i ->
            val a = q[i]
            val b = q[(i + 1) % 4]
            hypot(b.x - a.x, b.y - a.y)
        }
        val rasio = max(sisi[0], sisi[2]) / max(1f, min(sisi[1], sisi[3]))
        val sudut = FloatArray(4) { i ->
            val p = q[i]
            val a = q[(i + 3) % 4]
            val b = q[(i + 1) % 4]
            val v1x = a.x - p.x; val v1y = a.y - p.y
            val v2x = b.x - p.x; val v2y = b.y - p.y
            val penyebut = max(1e-6f, hypot(v1x, v1y) * hypot(v2x, v2y))
            val cos = ((v1x * v2x + v1y * v2y) / penyebut).coerceIn(-1f, 1f)
            Math.toDegrees(acos(cos.toDouble())).toFloat()
        }
        val dukungan = dukunganTepi(q, mag, w, h, ambang * 0.7f)
        if (frac !in 0.12f..0.985f) return null
        if (rasio !in 1.25f..3.4f) return null
        if (sudut.min() < 55f || sudut.max() > 125f) return null
        if (dukungan < 0.30f) return null
        return if (skala < 1f) {
            Array(4) { i -> Titik(q[i].x / skala, q[i].y / skala) }
        } else {
            q
        }
    }

    private fun blur3(g: FloatArray, w: Int, h: Int): FloatArray {
        val out = FloatArray(g.size)
        for (y in 0 until h) {
            for (x in 0 until w) {
                var jumlah = 0f
                for (dy in -1..1) {
                    val yy = (y + dy).coerceIn(0, h - 1)
                    for (dx in -1..1) {
                        val xx = (x + dx).coerceIn(0, w - 1)
                        jumlah += g[yy * w + xx]
                    }
                }
                out[y * w + x] = jumlah / 9f
            }
        }
        return out
    }

    private fun convexHull(titik: List<Titik>): List<Titik> {
        val p = titik.distinct().sortedWith(compareBy({ it.x }, { it.y }))
        if (p.size < 4) return p
        fun silang(o: Titik, a: Titik, b: Titik): Float =
            (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x)
        val bawah = ArrayList<Titik>()
        for (t in p) {
            while (bawah.size >= 2 &&
                silang(bawah[bawah.size - 2], bawah.last(), t) <= 0f
            ) bawah.removeAt(bawah.size - 1)
            bawah.add(t)
        }
        val atas = ArrayList<Titik>()
        for (t in p.asReversed()) {
            while (atas.size >= 2 &&
                silang(atas[atas.size - 2], atas.last(), t) <= 0f
            ) atas.removeAt(atas.size - 1)
            atas.add(t)
        }
        return bawah.dropLast(1) + atas.dropLast(1)
    }

    private fun luasPoligon(q: Array<Titik>): Float {
        var jumlah = 0f
        for (i in q.indices) {
            val a = q[i]
            val b = q[(i + 1) % q.size]
            jumlah += a.x * b.y - b.x * a.y
        }
        return abs(jumlah) / 2f
    }

    private fun urutkanQuad(q: Array<Titik>): Array<Titik> {
        val cx = q.sumOf { it.x.toDouble() }.toFloat() / 4f
        val cy = q.sumOf { it.y.toDouble() }.toFloat() / 4f
        val urut = q.sortedBy { atan2(it.y - cy, it.x - cx) }.toTypedArray()
        var mulai = 0
        for (i in urut.indices) {
            if (urut[i].x + urut[i].y < urut[mulai].x + urut[mulai].y) mulai = i
        }
        var hasil = Array(4) { i -> urut[(mulai + i) % 4] }
        if (hasil[1].x < hasil[3].x) {
            hasil = arrayOf(hasil[0], hasil[3], hasil[2], hasil[1])
        }
        return hasil
    }

    private fun dukunganTepi(
        q: Array<Titik>,
        mag: FloatArray,
        w: Int,
        h: Int,
        ambang: Float
    ): Float {
        var kuat = 0
        var total = 0
        for (i in 0 until 4) {
            val a = q[i]
            val b = q[(i + 1) % 4]
            val langkah = max(8, hypot(b.x - a.x, b.y - a.y).roundToInt())
            for (t in 0..langkah) {
                val f = t.toFloat() / langkah
                val xi = (a.x * (1 - f) + b.x * f).roundToInt()
                val yi = (a.y * (1 - f) + b.y * f).roundToInt()
                total++
                var ada = false
                for (yy in max(0, yi - 1)..min(h - 1, yi + 1)) {
                    for (xx in max(0, xi - 1)..min(w - 1, xi + 1)) {
                        if (mag[yy * w + xx] >= ambang) ada = true
                    }
                }
                if (ada) kuat++
            }
        }
        return kuat.toFloat() / max(1, total)
    }

    private fun warp(sumber: Bitmap, q: Array<Titik>, outW: Int, outH: Int): Bitmap {
        val w = sumber.width
        val h = sumber.height
        val piksel = IntArray(w * h)
        sumber.getPixels(piksel, 0, w, 0, 0, w, h)
        val out = IntArray(outW * outH)
        val tl = q[0]; val tr = q[1]; val br = q[2]; val bl = q[3]
        for (y in 0 until outH) {
            val v = if (outH == 1) 0f else y.toFloat() / (outH - 1)
            for (x in 0 until outW) {
                val u = if (outW == 1) 0f else x.toFloat() / (outW - 1)
                val atasX = tl.x * (1 - u) + tr.x * u
                val atasY = tl.y * (1 - u) + tr.y * u
                val bawahX = bl.x * (1 - u) + br.x * u
                val bawahY = bl.y * (1 - u) + br.y * u
                val sx = (atasX * (1 - v) + bawahX * v)
                    .coerceIn(0f, max(0f, w - 1.001f))
                val sy = (atasY * (1 - v) + bawahY * v)
                    .coerceIn(0f, max(0f, h - 1.001f))
                val x0 = sx.toInt()
                val y0 = sy.toInt()
                val fx = sx - x0
                val fy = sy - y0
                val x1 = min(w - 1, x0 + 1)
                val y1 = min(h - 1, y0 + 1)
                out[y * outW + x] = campur(
                    piksel[y0 * w + x0], piksel[y0 * w + x1],
                    piksel[y1 * w + x0], piksel[y1 * w + x1], fx, fy
                )
            }
        }
        val hasil = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        hasil.setPixels(out, 0, outW, 0, 0, outW, outH)
        return hasil
    }

    private fun campur(p00: Int, p10: Int, p01: Int, p11: Int, fx: Float, fy: Float): Int {
        fun kanal(geser: Int): Int {
            val a = (p00 shr geser) and 0xFF
            val b = (p10 shr geser) and 0xFF
            val c = (p01 shr geser) and 0xFF
            val d = (p11 shr geser) and 0xFF
            val nilai = a * (1 - fx) * (1 - fy) + b * fx * (1 - fy) +
                c * (1 - fx) * fy + d * fx * fy
            return nilai.roundToInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (kanal(16) shl 16) or (kanal(8) shl 8) or kanal(0)
    }
}
