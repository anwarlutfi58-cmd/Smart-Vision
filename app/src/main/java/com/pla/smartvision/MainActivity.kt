package com.pla.smartvision

import android.content.Intent
import android.os.Bundle
import android.widget.Button
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        findViewById<Button>(R.id.btnColor).setOnClickListener {
            startActivity(
                Intent(this, CameraActivity::class.java)
                    .putExtra(CameraActivity.EXTRA_MODE, CameraActivity.MODE_COLOR)
            )
        }

        findViewById<Button>(R.id.btnFace).setOnClickListener {
            startActivity(
                Intent(this, CameraActivity::class.java)
                    .putExtra(CameraActivity.EXTRA_MODE, CameraActivity.MODE_FACE)
            )
        }

        findViewById<Button>(R.id.btnMoney).setOnClickListener {
            startActivity(
                Intent(this, CameraActivity::class.java)
                    .putExtra(CameraActivity.EXTRA_MODE, CameraActivity.MODE_MONEY)
            )
        }

        findViewById<Button>(R.id.btnSettings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }
}