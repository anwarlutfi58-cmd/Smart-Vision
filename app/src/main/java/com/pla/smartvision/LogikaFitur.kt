package com.pla.smartvision

/** Logika murni yang bisa diuji di JVM tanpa Android. */
object LogikaFitur {
    /** Nama terbanyak dalam jendela; null bila belum ada yang dominan. */
    fun dominanJendela(jendela: List<String>, minimum: Int = 2): String? {
        if (jendela.isEmpty()) return null
        val hitung = jendela.groupingBy { it }.eachCount()
        val terbaik = hitung.maxByOrNull { it.value } ?: return null
        return if (terbaik.value >= minimum) terbaik.key else null
    }

    /** Urutan kamera yang dicoba untuk tiap pilihan Pengaturan. */
    fun urutanKamera(pilihan: String): List<String> = when (pilihan) {
        SettingsManager.CAMERA_FRONT -> listOf("depan")
        SettingsManager.CAMERA_BOTH -> listOf("belakang", "depan")
        else -> listOf("belakang")
    }

    /** Jepit nilai ke rentang yang mungkin terbalik tanpa galat. */
    fun jepitRentang(nilai: Float, a: Float, b: Float): Float =
        nilai.coerceIn(minOf(a, b), maxOf(a, b))
}
