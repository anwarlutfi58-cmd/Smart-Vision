package com.pla.smartvision

import android.content.Context

/**
 * Penyimpanan pengaturan aplikasi lewat SharedPreferences.
 */
class SettingsManager(context: Context) {

    companion object {
        const val CAMERA_BACK = "back"
        const val CAMERA_FRONT = "front"
        const val CAMERA_BOTH = "both"

        const val FLASH_OFF = "off"
        const val FLASH_ON = "on"
        const val FLASH_AUTO = "auto"

        const val FORMAT_JPG = "jpg"
        const val FORMAT_PNG = "png"
        const val FORMAT_WEBP = "webp"

        const val CAPTURE_ONCE = "once"
        const val CAPTURE_REPEAT = "repeat"

        const val MIN_IMAGE_SIZE = 1200
        const val MAX_IMAGE_SIZE = 2560
        const val DEFAULT_IMAGE_SIZE = 1600

        val IMAGE_SIZE_OPTIONS = intArrayOf(1200, 1600, 2000, 2400, 2560)

        private const val PREF = "smartvision_settings"
        private const val KEY_CAMERA = "camera"
        private const val KEY_FLASH = "flash"
        private const val KEY_AUTOCAPTURE = "autocapture"
        private const val KEY_FORMAT = "image_format"
        private const val KEY_SIZE = "image_size"
        private const val KEY_CAPTURE_MODE = "capture_mode"
        private const val KEY_AUTO_EDIT = "auto_edit_photo"
    }

    private val prefs = context.applicationContext
        .getSharedPreferences(PREF, Context.MODE_PRIVATE)

    var cameraSetting: String
        get() = when (prefs.getString(KEY_CAMERA, CAMERA_BACK)) {
            CAMERA_FRONT -> CAMERA_FRONT
            CAMERA_BOTH -> CAMERA_BOTH
            else -> CAMERA_BACK
        }
        set(value) {
            val sah = when (value) {
                CAMERA_FRONT, CAMERA_BOTH -> value
                else -> CAMERA_BACK
            }
            prefs.edit().putString(KEY_CAMERA, sah).commit()
        }

    var flashMode: String
        get() = when (prefs.getString(KEY_FLASH, FLASH_AUTO)) {
            FLASH_OFF -> FLASH_OFF
            FLASH_ON -> FLASH_ON
            else -> FLASH_AUTO
        }
        set(value) {
            val sah = when (value) {
                FLASH_OFF, FLASH_ON -> value
                else -> FLASH_AUTO
            }
            prefs.edit().putString(KEY_FLASH, sah).commit()
        }

    var autoCaptureFace: Boolean
        get() = prefs.getBoolean(KEY_AUTOCAPTURE, false)
        set(value) { prefs.edit().putBoolean(KEY_AUTOCAPTURE, value).commit() }

    var imageFormat: String
        get() = when (prefs.getString(KEY_FORMAT, FORMAT_JPG)) {
            FORMAT_PNG -> FORMAT_PNG
            FORMAT_WEBP -> FORMAT_WEBP
            else -> FORMAT_JPG
        }
        set(value) { prefs.edit().putString(KEY_FORMAT, value).commit() }

    var imageSize: Int
        get() = prefs.getInt(KEY_SIZE, DEFAULT_IMAGE_SIZE)
            .coerceIn(MIN_IMAGE_SIZE, MAX_IMAGE_SIZE)
        set(value) {
            prefs.edit()
                .putInt(KEY_SIZE, value.coerceIn(MIN_IMAGE_SIZE, MAX_IMAGE_SIZE))
                .commit()
        }

    var faceCaptureMode: String
        get() = if (prefs.getString(KEY_CAPTURE_MODE, CAPTURE_ONCE) == CAPTURE_REPEAT) {
            CAPTURE_REPEAT
        } else {
            CAPTURE_ONCE
        }
        set(value) { prefs.edit().putString(KEY_CAPTURE_MODE, value).commit() }

    /** Edit otomatis foto wajah oleh aplikasi; bawaan aktif. */
    var autoEditPhoto: Boolean
        get() = prefs.getBoolean(KEY_AUTO_EDIT, true)
        set(value) { prefs.edit().putBoolean(KEY_AUTO_EDIT, value).commit() }
}