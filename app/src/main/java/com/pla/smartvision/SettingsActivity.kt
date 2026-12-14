package com.pla.smartvision

import android.os.Bundle
import android.widget.ArrayAdapter
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.textfield.MaterialAutoCompleteTextView

class SettingsActivity : AppCompatActivity() {

    private lateinit var settingsManager: SettingsManager

    private lateinit var cameraDropdown: MaterialAutoCompleteTextView
    private lateinit var flashDropdown: MaterialAutoCompleteTextView
    private lateinit var autoCaptureDropdown: MaterialAutoCompleteTextView
    private lateinit var formatDropdown: MaterialAutoCompleteTextView
    private lateinit var sizeDropdown: MaterialAutoCompleteTextView
    private lateinit var captureModeDropdown: MaterialAutoCompleteTextView
    private lateinit var autoEditDropdown: MaterialAutoCompleteTextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        settingsManager = SettingsManager(this)
        cameraDropdown = findViewById(R.id.cameraDropdown)
        flashDropdown = findViewById(R.id.flashDropdown)
        autoCaptureDropdown = findViewById(R.id.autoCaptureDropdown)
        formatDropdown = findViewById(R.id.formatDropdown)
        sizeDropdown = findViewById(R.id.sizeDropdown)
        captureModeDropdown = findViewById(R.id.captureModeDropdown)
        autoEditDropdown = findViewById(R.id.autoEditDropdown)

        setupCameraDropdown()
        setupFlashDropdown()
        setupAutoCaptureDropdown()
        setupFormatDropdown()
        setupSizeDropdown()
        setupCaptureModeDropdown()
        setupAutoEditDropdown()
    }

    private fun setupCameraDropdown() {
        val keys = arrayOf(
            SettingsManager.CAMERA_BACK,
            SettingsManager.CAMERA_FRONT,
            SettingsManager.CAMERA_BOTH
        )
        val labels = arrayOf(
            getString(R.string.camera_back),
            getString(R.string.camera_front),
            getString(R.string.camera_both)
        )
        cameraDropdown.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        )
        val idx = keys.indexOf(settingsManager.cameraSetting).coerceAtLeast(0)
        cameraDropdown.setText(labels[idx], false)
        cameraDropdown.setOnItemClickListener { _, _, pos, _ ->
            settingsManager.cameraSetting = keys[pos]
        }
    }

    private fun setupFlashDropdown() {
        val keys = arrayOf(
            SettingsManager.FLASH_OFF,
            SettingsManager.FLASH_ON,
            SettingsManager.FLASH_AUTO
        )
        val labels = arrayOf(
            getString(R.string.flash_off),
            getString(R.string.flash_on),
            getString(R.string.flash_auto)
        )
        flashDropdown.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        )
        val idx = keys.indexOf(settingsManager.flashMode).coerceAtLeast(0)
        flashDropdown.setText(labels[idx], false)
        flashDropdown.setOnItemClickListener { _, _, pos, _ ->
            settingsManager.flashMode = keys[pos]
        }
    }

    private fun setupAutoCaptureDropdown() {
        val labels = arrayOf(
            getString(R.string.autocapture_off),
            getString(R.string.autocapture_on)
        )
        autoCaptureDropdown.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        )
        autoCaptureDropdown.setText(
            labels[if (settingsManager.autoCaptureFace) 1 else 0], false
        )
        autoCaptureDropdown.setOnItemClickListener { _, _, pos, _ ->
            settingsManager.autoCaptureFace = (pos == 1)
        }
    }

    private fun setupFormatDropdown() {
        val keys = arrayOf(
            SettingsManager.FORMAT_JPG,
            SettingsManager.FORMAT_PNG,
            SettingsManager.FORMAT_WEBP
        )
        val labels = arrayOf(
            getString(R.string.format_jpg),
            getString(R.string.format_png),
            getString(R.string.format_webp)
        )
        formatDropdown.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        )
        val idx = keys.indexOf(settingsManager.imageFormat).coerceAtLeast(0)
        formatDropdown.setText(labels[idx], false)
        formatDropdown.setOnItemClickListener { _, _, pos, _ ->
            settingsManager.imageFormat = keys[pos]
        }
    }

    private fun setupSizeDropdown() {
        val options = SettingsManager.IMAGE_SIZE_OPTIONS
        val labels = options.map { "$it × $it px" }.toTypedArray()
        sizeDropdown.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        )
        val idx = options.indexOf(settingsManager.imageSize)
            .let { if (it >= 0) it else options.indexOf(SettingsManager.DEFAULT_IMAGE_SIZE) }
        sizeDropdown.setText(labels[idx], false)
        sizeDropdown.setOnItemClickListener { _, _, pos, _ ->
            settingsManager.imageSize = options[pos]
        }
    }

    private fun setupCaptureModeDropdown() {
        val keys = arrayOf(
            SettingsManager.CAPTURE_ONCE,
            SettingsManager.CAPTURE_REPEAT
        )
        val labels = arrayOf(
            getString(R.string.capture_mode_once),
            getString(R.string.capture_mode_repeat)
        )
        captureModeDropdown.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        )
        val idx = keys.indexOf(settingsManager.faceCaptureMode).coerceAtLeast(0)
        captureModeDropdown.setText(labels[idx], false)
        captureModeDropdown.setOnItemClickListener { _, _, pos, _ ->
            settingsManager.faceCaptureMode = keys[pos]
        }
    }

    private fun setupAutoEditDropdown() {
        val labels = arrayOf(
            getString(R.string.autoedit_off),
            getString(R.string.autoedit_on)
        )
        autoEditDropdown.setAdapter(
            ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)
        )
        autoEditDropdown.setText(
            labels[if (settingsManager.autoEditPhoto) 1 else 0], false
        )
        autoEditDropdown.setOnItemClickListener { _, _, pos, _ ->
            settingsManager.autoEditPhoto = (pos == 1)
        }
    }
}