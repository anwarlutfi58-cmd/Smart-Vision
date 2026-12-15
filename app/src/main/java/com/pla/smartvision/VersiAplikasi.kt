package com.pla.smartvision

import android.content.Context
import android.os.Build

/** Versi yang benar-benar terpasang, dibaca dari paket aplikasi. */
object VersiAplikasi {
    fun nama(context: Context): String = try {
        context.packageManager.getPackageInfo(context.packageName, 0)
            .versionName?.takeIf { it.isNotBlank() } ?: "tidak diketahui"
    } catch (_: Exception) {
        "tidak diketahui"
    }

    fun kode(context: Context): Long = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
    } catch (_: Exception) {
        -1L
    }

    fun pengumuman(context: Context): String =
        "PLA Mata Netra versi ${nama(context)}"
}
