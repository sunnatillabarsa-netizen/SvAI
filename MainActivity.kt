package com.sv.edgeai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var etApiKey: EditText
    private lateinit var spModel: Spinner
    private lateinit var cbJarvisVoice: CheckBox
    private lateinit var tvOverlayStatus: TextView
    private lateinit var tvAccessStatus: TextView
    private lateinit var btnToggleFloating: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        etApiKey = findViewById(R.id.etApiKey)
        spModel = findViewById(R.id.spModel)
        cbJarvisVoice = findViewById(R.id.cbJarvisVoice)
        tvOverlayStatus = findViewById(R.id.tvOverlayStatus)
        tvAccessStatus = findViewById(R.id.tvAccessStatus)
        btnToggleFloating = findViewById(R.id.btnToggleFloating)

        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, Prefs.MODELS).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spModel.adapter = adapter

        etApiKey.setText(Prefs.getApiKey(this))
        spModel.setSelection(Prefs.MODELS.indexOf(Prefs.getModel(this)).coerceAtLeast(0))
        cbJarvisVoice.isChecked = Prefs.isSpeakEnabled(this)

        findViewById<Button>(R.id.btnSaveKey).setOnClickListener {
            Prefs.setApiKey(this, etApiKey.text.toString().trim())
            Prefs.setModel(this, Prefs.MODELS[spModel.selectedItemPosition])
            Prefs.setSpeakEnabled(this, cbJarvisVoice.isChecked)
            Toast.makeText(this, "Saqlandi!", Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnGrantOverlay).setOnClickListener {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }

        findViewById<Button>(R.id.btnGrantAccess).setOnClickListener {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Toast.makeText(this, "Ro'yxatdan 'Sv Edge AI' ni topib yoqing", Toast.LENGTH_LONG).show()
        }

        findViewById<Button>(R.id.btnUnlockRestricted).setOnClickListener {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            Toast.makeText(this, "⋮ (3 nuqta) -> Cheklangan sozlamalarga ruxsat bering", Toast.LENGTH_LONG).show()
        }

        btnToggleFloating.setOnClickListener {
            if (FloatingAiService.isRunning) {
                stopService(Intent(this, FloatingAiService::class.java))
                btnToggleFloating.postDelayed({ refreshUi() }, 200)
                return@setOnClickListener
            }

            val key = etApiKey.text.toString().trim()
            if (key.isEmpty()) {
                Toast.makeText(this, "Avval Gemini API kalitini kiriting!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            Prefs.setApiKey(this, key)
            Prefs.setModel(this, Prefs.MODELS[spModel.selectedItemPosition])
            Prefs.setSpeakEnabled(this, cbJarvisVoice.isChecked)

            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "Avval ekran ustida ko'rsatish ruxsatini bering!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }

            ContextCompat.startForegroundService(this, Intent(this, FloatingAiService::class.java))
            btnToggleFloating.postDelayed({ refreshUi() }, 250)
        }

        requestPermissionsIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
    }

    private fun refreshUi() {
        val hasOverlay = Settings.canDrawOverlays(this)
        tvOverlayStatus.text = if (hasOverlay) "Ekran ustida ko'rsatish: Yoqiq ✓" else "Ekran ustida ko'rsatish: O'chiq"
        tvOverlayStatus.setTextColor(Color.parseColor(if (hasOverlay) "#34D399" else "#F87171"))

        val hasAccess = ScreenControlService.isConnected()
        tvAccessStatus.text = if (hasAccess) "Ekranni ko'rish va boshqarish: Yoqiq ✓" else "Ekranni ko'rish va boshqarish: O'chiq"
        tvAccessStatus.setTextColor(Color.parseColor(if (hasAccess) "#34D399" else "#F87171"))

        if (FloatingAiService.isRunning) {
            btnToggleFloating.text = "JARVIS Tugmachani O'chirish"
            btnToggleFloating.setBackgroundColor(Color.parseColor("#EF4444"))
        } else {
            btnToggleFloating.text = "JARVIS Tugmachani Yoqish"
            btnToggleFloating.setBackgroundColor(Color.parseColor("#10B981"))
        }
    }

    private fun requestPermissionsIfNeeded() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 1001)
        }
    }
}
