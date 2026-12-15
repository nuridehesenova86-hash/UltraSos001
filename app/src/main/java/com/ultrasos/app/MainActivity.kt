package com.ultrasos.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private data class ButtonLabels(
        val sos: String,
        val radar: String,
        val test: String,
        val stop: String
    )

    private val languages = listOf("AZ", "TR", "EN", "RU", "AR", "FR", "DE", "ES", "JA", "ZH")

    private val buttonLabelsMap: Map<String, ButtonLabels> = mapOf(
        "AZ" to ButtonLabels("SOS REJİMİ", "RADAR REJİMİ", "TEST REJİMİ", "DAYANDIR"),
        "TR" to ButtonLabels("SOS MODU", "RADAR MODU", "TEST MODU", "DURDUR"),
        "EN" to ButtonLabels("SOS MODE", "RADAR MODE", "TEST MODE", "STOP"),
        "RU" to ButtonLabels("РЕЖИМ SOS", "РЕЖИМ РАДАРА", "ТЕСТ РЕЖИМ", "ОСТАНОВИТЬ"),
        "AR" to ButtonLabels("وضع الطوارئ", "وضع الرادار", "وضع الاختبار", "إيقاف"),
        "FR" to ButtonLabels("MODE SOS", "MODE RADAR", "MODE TEST", "ARRÊTER"),
        "DE" to ButtonLabels("SOS-MODUS", "RADAR-MODUS", "TEST-MODUS", "STOPP"),
        "ES" to ButtonLabels("MODO SOS", "MODO RADAR", "MODO PRUEBA", "DETENER"),
        "JA" to ButtonLabels("SOSモード", "レーダーモード", "テストモード", "停止"),
        "ZH" to ButtonLabels("SOS 模式", "雷达模式", "测试模式", "停止")
    )

    private lateinit var rootLayout: ConstraintLayout
    private lateinit var cardStatus: MaterialCardView
    private lateinit var tvModeTitle: TextView
    private lateinit var tvPrimaryValue: TextView
    private lateinit var tvSubStatus: TextView
    private lateinit var btnSosMode: MaterialButton
    private lateinit var btnRadarMode: MaterialButton
    private lateinit var btnTestMode: MaterialButton
    private lateinit var btnStop: MaterialButton
    private lateinit var spinnerLanguage: Spinner

    private var activeLangCode: String = "en"
    private var isSpinnerInitializing = true

    private val permissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        rootLayout = findViewById(R.id.rootLayout)
        cardStatus = findViewById(R.id.cardStatus)
        tvModeTitle = findViewById(R.id.tvModeTitle)
        tvPrimaryValue = findViewById(R.id.tvPrimaryValue)
        tvSubStatus = findViewById(R.id.tvSubStatus)
        btnSosMode = findViewById(R.id.btnSosMode)
        btnRadarMode = findViewById(R.id.btnRadarMode)
        btnTestMode = findViewById(R.id.btnTestMode)
        btnStop = findViewById(R.id.btnStop)
        spinnerLanguage = findViewById(R.id.spinnerLanguage)

        activeLangCode = resolveInitialLanguage()
        UltraSosService.currentLang = activeLangCode

        setupSpinner()
        setupButtons()
        requestRequiredPermissions()
        requestSpecialSystemPermissions()
        syncFromService()
    }

    private fun resolveInitialLanguage(): String {
        val prefs = getSharedPreferences(UltraSosService.PREFS_NAME, Context.MODE_PRIVATE)
        val saved = UltraSosService.normalizeLang(prefs.getString(UltraSosService.PREF_LANG, null))
        if (saved != null) return saved

        val sysLang = UltraSosService.normalizeLang(Locale.getDefault().language) ?: "en"
        prefs.edit().putString(UltraSosService.PREF_LANG, sysLang).apply()
        return sysLang
    }

    private fun requestSpecialSystemPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!powerManager.isIgnoringBatteryOptimizations(packageName)) {
                try {
                    val batteryIntent = Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(batteryIntent)
                } catch (_: Exception) {
                }
            }

            if (!Settings.System.canWrite(this)) {
                try {
                    val writeSettingsIntent = Intent(
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(writeSettingsIntent)
                } catch (_: Exception) {
                }
            }
        }
    }
        override fun onResume() {
        super.onResume()
        UltraSosService.onStatusChanged = {
            runOnUiThread {
                syncFromService()
            }
        }
        syncFromService()
    }

    override fun onPause() {
        super.onPause()
        UltraSosService.onStatusChanged = null
    }

    private fun setupSpinner() {
        val adapter = object : ArrayAdapter<String>(
            this,
            android.R.layout.simple_spinner_item,
            languages
        ) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getView(position, convertView, parent) as TextView
                view.setTextColor(Color.parseColor("#F8FAFC"))
                return view
            }

            override fun getDropDownView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = super.getDropDownView(position, convertView, parent) as TextView
                view.setTextColor(Color.parseColor("#F8FAFC"))
                view.setBackgroundColor(Color.parseColor("#1E293B"))
                return view
            }
        }
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spinnerLanguage.adapter = adapter

        val initialIndex = languages.indexOf(activeLangCode.uppercase(Locale.US)).coerceAtLeast(0)
        isSpinnerInitializing = true
        spinnerLanguage.setSelection(initialIndex, false)
        updateButtonLabels(languages[initialIndex])

        spinnerLanguage.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (isSpinnerInitializing) {
                    isSpinnerInitializing = false
                    return
                }
                val selectedUpper = languages[position]
                val newLang = selectedUpper.lowercase(Locale.US)
                activeLangCode = newLang

                getSharedPreferences(UltraSosService.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(UltraSosService.PREF_LANG, newLang)
                    .apply()

                UltraSosService.currentLang = newLang
                updateButtonLabels(selectedUpper)
                syncFromService()

                val langIntent = Intent(this@MainActivity, UltraSosService::class.java).apply {
                    action = UltraSosService.ACTION_SET_LANG
                    putExtra(UltraSosService.EXTRA_LANG, newLang)
                }
                try {
                    startService(langIntent)
                } catch (_: Exception) {
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }
        private fun updateButtonLabels(langCodeUpper: String) {
        val labels = buttonLabelsMap[langCodeUpper.uppercase(Locale.US)] ?: buttonLabelsMap["EN"]!!
        btnSosMode.text = labels.sos
        btnRadarMode.text = labels.radar
        btnTestMode.text = labels.test
        btnStop.text = labels.stop
    }

    private fun setupButtons() {
        btnSosMode.setOnClickListener {
            sendServiceAction(UltraSosService.ACTION_START_GUARD, asForeground = true)
        }
        btnRadarMode.setOnClickListener {
            sendServiceAction(UltraSosService.ACTION_START_RADAR, asForeground = true)
        }
        btnTestMode.setOnClickListener {
            sendServiceAction(UltraSosService.ACTION_START_SOS_NOW, asForeground = true)
        }
        btnStop.setOnClickListener {
            sendServiceAction(UltraSosService.ACTION_STOP_ALL, asForeground = false)
        }
    }

    private fun sendServiceAction(action: String, asForeground: Boolean) {
        val intent = Intent(this, UltraSosService::class.java).apply {
            this.action = action
            putExtra(UltraSosService.EXTRA_LANG, activeLangCode)
        }
        if (asForeground && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    private fun requestRequiredPermissions() {
        val needed = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.CAMERA
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionsLauncher.launch(missing.toTypedArray())
        }
    }

    private fun syncFromService() {
        val mode = UltraSosService.currentMode
        tvModeTitle.text = UltraSosService.getLocalizedModeTitle(mode, activeLangCode)
        tvPrimaryValue.text = UltraSosService.livePrimaryText
        tvSubStatus.text = if (mode == "IDLE") {
            UltraSosService.getStrings(activeLangCode).idlePrompt
        } else {
            UltraSosService.liveSubText
        }

        when (mode) {
            
            "SEISMIC_GUARD" -> {
               setScreenBrightness(0.03f)
               rootLayout.setBackgroundColor(Color.parseColor("#000000")) // <-- BURANI DƏYİŞİN
               cardStatus.setCardBackgroundColor(Color.parseColor("#111827")) // <-- VƏ YA BURANI
            }
            
            "SOS_TRANSMIT" -> {
                setScreenBrightness(0.01f)
                rootLayout.setBackgroundColor(Color.parseColor("#000000"))
                cardStatus.setCardBackgroundColor(Color.parseColor("#111827"))
            }
            "RADAR_RECEIVER" -> {
                setScreenBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
                if (UltraSosService.isTargetDetected) {
                    rootLayout.setBackgroundColor(Color.parseColor("#064E3B"))
                    cardStatus.setCardBackgroundColor(Color.parseColor("#065F46"))
                } else {
                    rootLayout.setBackgroundColor(Color.parseColor("#0F172A"))
                    cardStatus.setCardBackgroundColor(Color.parseColor("#1E293B"))
                }
            }
            else -> {
                setScreenBrightness(WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE)
                rootLayout.setBackgroundColor(Color.parseColor("#0F172A"))
                cardStatus.setCardBackgroundColor(Color.parseColor("#1E293B"))
            }
        }
    }

    private fun setScreenBrightness(brightness: Float) {
        val params = window.attributes
        params.screenBrightness = brightness
        window.attributes = params
    }
}
