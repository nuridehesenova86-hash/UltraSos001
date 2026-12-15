package com.ultrasos.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.KeyEvent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

class UltraSosService : Service(), SensorEventListener {

    companion object {
        const val ACTION_START_GUARD = "com.ultrasos.app.action.START_GUARD"
        const val ACTION_START_SOS_NOW = "com.ultrasos.app.action.START_SOS_NOW"
        const val ACTION_START_RADAR = "com.ultrasos.app.action.START_RADAR"
        const val ACTION_STOP_ALL = "com.ultrasos.app.action.STOP_ALL"
        const val ACTION_SET_LANG = "com.ultrasos.app.action.SET_LANG"

        const val ACTION_STATUS_UPDATE = "com.ultrasos.app.action.STATUS_UPDATE"
        const val EXTRA_LANG = "LANG"
        const val EXTRA_MODE = "MODE"
        const val EXTRA_MODE_TITLE = "MODE_TITLE"
        const val EXTRA_PRIMARY_TEXT = "PRIMARY_TEXT"
        const val EXTRA_SUB_TEXT = "SUB_TEXT"
        const val EXTRA_TARGET_DETECTED = "TARGET_DETECTED"

        const val PREFS_NAME = "ultrasos_prefs"
        const val PREF_LANG = "lang"

        private const val CHANNEL_ID = "ultrasos_foreground_channel"
        private const val NOTIFICATION_ID = 1001

        private val SUPPORTED_LANGS = setOf("az", "tr", "en", "ru", "ar", "fr", "de", "es", "ja", "zh")

        @Volatile
        var currentLang: String = "en"

        @Volatile
        var currentMode: String = "IDLE"

        @Volatile
        var liveModeTitle: String = "Ready"

        @Volatile
        var livePrimaryText: String = "--"

        @Volatile
        var liveSubText: String = "Select an operating mode below"

        @Volatile
        var isTargetDetected: Boolean = false

        var onStatusChanged: (() -> Unit)? = null

        private enum class SubState {
            IDLE_PROMPT,
            GUARD_MONITORING,
            GUARD_SHAKE_COUNT,
            SOS_STARTING,
            SOS_TRANSMITTING,
            SOS_SOUND_WAKE_RESTART,
            SOS_STANDBY_MIC,
            RADAR_MIC_REQUIRED,
            RADAR_SEARCHING,
            RADAR_DETECTED
        }

            data class LangStrings(
            val channelName: String,
            val channelDesc: String,
            val modeIdle: String,
            val modeGuard: String,
            val modeSos: String,
            val modeRadar: String,
            val idlePrompt: String,
            val guardMonitoring: String,
            val guardShakeCount: (Int) -> String,
            val sosStarting: String,
            val sosTransmitting: String,
            val sosSoundWakeRestart: String,
            val sosStandbyMic: String,
            val radarMicRequired: String,
            val radarSearching: String,
            val radarDetected: String
        )

        private val TRANSLATIONS: Map<String, LangStrings> = mapOf(
            "az" to LangStrings(
                channelName = "UltraSOS 24/7 Xidməti",
                channelDesc = "Seysmik mühafizə, ultrasəs SOS və akustik radar xidməti",
                modeIdle = "Hazırdır",
                modeGuard = "Seysmik Mühafizə",
                modeSos = "Ultrasəs SOS Yayımı",
                modeRadar = "Akustik Radar",
                idlePrompt = "Aşağıdan iş rejimi seçin",
                guardMonitoring = "Zəlzələ və təzyiq dəyişikliyi izlənilir...",
                guardShakeCount = { count -> "Təkan: $count (12s)" },
                sosStarting = "SOS ultrasəs yayımı başladılır...",
                sosTransmitting = "Kəsintisiz SOS yayımı davam edir",
                sosSoundWakeRestart = "Yüksək səs aşkarlandı — SOS dərhal yenidən başladılır",
                sosStandbyMic = "Enerji qənaəti gözləməsi (mikrofon aktiv)",
                radarMicRequired = "Mikrofon icazəsi tələb olunur",
                radarSearching = "18.5 kHz siqnal axtarılır...",
                radarDetected = "HƏDƏF AŞKARLANDI (18.5 kHz)"
            ),
            "tr" to LangStrings(
                channelName = "UltraSOS 7/24 Hizmeti",
                channelDesc = "Sismik koruma, ultrasonik SOS ve akustik radar hizmeti",
                modeIdle = "Hazır",
                modeGuard = "Sismik Koruma",
                modeSos = "Ultrasonik SOS Yayını",
                modeRadar = "Akustik Radar",
                idlePrompt = "Aşağıdan bir çalışma modu seçin",
                guardMonitoring = "Deprem ve basınç değişimi izleniyor...",
                guardShakeCount = { count -> "Sarsıntı: $count (12 sn)" },
                sosStarting = "SOS ultrasonik yayını başlatılıyor...",
                sosTransmitting = "Kesintisiz SOS yayını devam ediyor",
                sosSoundWakeRestart = "Yüksek ses algılandı — SOS hemen yeniden başlatılıyor",
                sosStandbyMic = "Güç tasarrufu beklemesi (mikrofon aktif)",
                radarMicRequired = "Mikrofon izni gerekiyor",
                radarSearching = "18.5 kHz sinyali aranıyor...",
                radarDetected = "HEDEF TESPİT EDİLDİ (18.5 kHz)"
            ),
            "en" to LangStrings(
                channelName = "UltraSOS 24/7 Service",
                channelDesc = "Seismic guard, ultrasonic SOS, and acoustic radar service",
                modeIdle = "Ready",
                modeGuard = "Seismic Guard",
                modeSos = "Ultrasonic SOS Broadcast",
                modeRadar = "Acoustic Radar",
                idlePrompt = "Select an operating mode below",
                guardMonitoring = "Monitoring earthquake and pressure changes...",
                guardShakeCount = { count -> "Shakes: $count (12s)" },
                sosStarting = "Starting ultrasonic SOS broadcast...",
                sosTransmitting = "Continuous SOS broadcast in progress",
                sosSoundWakeRestart = "Loud sound detected — restarting SOS immediately",
                sosStandbyMic = "Power-saving standby (microphone active)",
                radarMicRequired = "Microphone permission required",
                radarSearching = "Scanning for 18.5 kHz signal...",
                radarDetected = "TARGET DETECTED (18.5 kHz)"
            ),
            "ru" to LangStrings(
                channelName = "Служба UltraSOS 24/7",
                channelDesc = "Сейсмическая защита, ультразвуковой SOS и акустический радар",
                modeIdle = "Готов",
                modeGuard = "Сейсмическая защита",
                modeSos = "Ультразвуковой SOS",
                modeRadar = "Акустический радар",
                idlePrompt = "Выберите режим работы ниже",
                guardMonitoring = "Отслеживание землетрясений и давления...",
                guardShakeCount = { count -> "Толчки: $count (12 с)" },
                sosStarting = "Запуск ультразвуковой передачи SOS...",
                sosTransmitting = "Идёт непрерывная передача SOS",
                sosSoundWakeRestart = "Обнаружен громкий звук — немедленный перезапуск SOS",
                sosStandbyMic = "Режим энергосбережения (микрофон активен)",
                radarMicRequired = "Требуется разрешение на микрофон",
                radarSearching = "Поиск сигнала 18.5 кГц...",
                radarDetected = "ЦЕЛЬ ОБНАРУЖЕНА (18.5 кГц)"
            ),
            "ar" to LangStrings(
                channelName = "خدمة UltraSOS على مدار الساعة",
                channelDesc = "الحماية الزلزالية ونداء الاستغاثة بالموجات فوق الصوتية والرادار الصوتي",
                modeIdle = "جاهز",
                modeGuard = "الحماية الزلزالية",
                modeSos = "بث استغاثة فوق صوتي",
                modeRadar = "الرادار الصوتي",
                idlePrompt = "اختر وضع التشغيل أدناه",
                guardMonitoring = "تتم مراقبة الزلازل وتغيرات الضغط...",
                guardShakeCount = { count -> "الهزات: $count (12 ث)" },
                sosStarting = "جارٍ بدء بث الاستغاثة فوق الصوتي...",
                sosTransmitting = "بث الاستغاثة المستمر قيد التشغيل",
                sosSoundWakeRestart = "تم رصد صوت مرتفع — إعادة تشغيل الاستغاثة فوراً",
                sosStandbyMic = "وضع توفير الطاقة (الميكروفون نشط)",
                radarMicRequired = "مطلوب إذن الميكروفون",
                radarSearching = "جارٍ البحث عن إشارة 18.5 كيلوهرتز...",
                radarDetected = "تم اكتشاف الهدف (18.5 كيلوهرتز)"
            ),
                                    "fr" to LangStrings(
                channelName = "Service UltraSOS 24h/24",
                channelDesc = "Protection sismique, SOS ultrasonore et radar acoustique",
                modeIdle = "Prêt",
                modeGuard = "Garde Sismique",
                modeSos = "Diffusion SOS Ultrasonore",
                modeRadar = "Radar Acoustique",
                idlePrompt = "Sélectionnez un mode ci-dessous",
                guardMonitoring = "Surveillance des séismes et de la pression...",
                guardShakeCount = { count -> "Secousses : $count (12 s)" },
                sosStarting = "Démarrage de la diffusion SOS ultrasonore...",
                sosTransmitting = "Diffusion SOS continue en cours",
                sosSoundWakeRestart = "Son fort détecté — redémarrage immédiat du SOS",
                sosStandbyMic = "Veille d'économie d'énergie (microphone actif)",
                radarMicRequired = "Autorisation du microphone requise",
                radarSearching = "Recherche du signal 18,5 kHz...",
                radarDetected = "CIBLE DÉTECTÉE (18,5 kHz)"
            ),
            "de" to LangStrings(
                channelName = "UltraSOS 24/7-Dienst",
                channelDesc = "Erdbebenschutz, Ultraschall-SOS und akustischer Radardienst",
                modeIdle = "Bereit",
                modeGuard = "Erdbebenschutz",
                modeSos = "Ultraschall-SOS-Sendung",
                modeRadar = "Akustisches Radar",
                idlePrompt = "Wählen Sie unten einen Betriebsmodus",
                guardMonitoring = "Erdbeben- und Druckänderungen werden überwacht...",
                guardShakeCount = { count -> "Erschütterungen: $count (12 s)" },
                sosStarting = "Ultraschall-SOS-Sendung wird gestartet...",
                sosTransmitting = "Kontinuierliche SOS-Sendung läuft",
                sosSoundWakeRestart = "Lautes Geräusch erkannt — SOS wird sofort neu gestartet",
                sosStandbyMic = "Energiespar-Standby (Mikrofon aktiv)",
                radarMicRequired = "Mikrofonberechtigung erforderlich",
                radarSearching = "Suche nach 18,5-kHz-Signal...",
                radarDetected = "ZIEL ERKANNT (18,5 kHz)"
            ),
            "es" to LangStrings(
                channelName = "Servicio UltraSOS 24/7",
                channelDesc = "Guardia sísmica, SOS ultrasónico y radar acústico",
                modeIdle = "Listo",
                modeGuard = "Guardia Sísmica",
                modeSos = "Transmisión SOS Ultrasónica",
                modeRadar = "Radar Acústico",
                idlePrompt = "Seleccione un modo de operación abajo",
                guardMonitoring = "Monitoreando sismos y cambios de presión...",
                guardShakeCount = { count -> "Sacudidas: $count (12 s)" },
                sosStarting = "Iniciando transmisión SOS ultrasónica...",
                sosTransmitting = "Transmisión SOS continua en curso",
                sosSoundWakeRestart = "Sonido fuerte detectado — reiniciando SOS de inmediato",
                sosStandbyMic = "Espera de ahorro de energía (micrófono activo)",
                radarMicRequired = "Se requiere permiso de micrófono",
                radarSearching = "Buscando señal de 18.5 kHz...",
                radarDetected = "OBJETIVO DETECTADO (18.5 kHz)"
            ),
            "ja" to LangStrings(
                channelName = "UltraSOS 24時間サービス",
                channelDesc = "地震監視、超音波SOS発信、音響レーダーサービス",
                modeIdle = "待機中",
                modeGuard = "地震監視モード",
                modeSos = "超音波SOS発信",
                modeRadar = "音響レーダー",
                idlePrompt = "下から動作モードを選択してください",
                guardMonitoring = "地震および気圧変化を監視中...",
                guardShakeCount = { count -> "揺れ検知: ${count}回 (12秒)" },
                sosStarting = "超音波SOS発信を開始しています...",
                sosTransmitting = "連続SOS発信を実行中",
                sosSoundWakeRestart = "大きな音を検知 — SOSを直ちに再開します",
                sosStandbyMic = "省電力待機中（マイク稼働中）",
                radarMicRequired = "マイクの権限が必要です",
                radarSearching = "18.5 kHz 信号を検索中...",
                radarDetected = "目標を検出しました (18.5 kHz)"
            ),
            "zh" to LangStrings(
                channelName = "UltraSOS 全天候服务",
                channelDesc = "地震监测、超声波 SOS 广播与声学雷达服务",
                modeIdle = "已就绪",
                modeGuard = "地震监测模式",
                modeSos = "超声波 SOS 广播",
                modeRadar = "声学雷达接收",
                idlePrompt = "请在下方选择工作模式",
                guardMonitoring = "正在监测地震与气压变化...",
                guardShakeCount = { count -> "震动次数：$count (12秒)" },
                sosStarting = "正在启动超声波 SOS 广播...",
                sosTransmitting = "持续 SOS 广播正在进行中",
                sosSoundWakeRestart = "检测到巨响 — 立即重新启动 SOS",
                sosStandbyMic = "省电待机中（麦克风已激活）",
                radarMicRequired = "需要麦克风权限",
                radarSearching = "正在搜索 18.5 kHz 信号...",
                radarDetected = "已检测到目标信号 (18.5 kHz)"
            )
        )

        fun normalizeLang(raw: String?): String? {
            if (raw.isNullOrBlank()) return null
            val base = raw.trim().lowercase(Locale.US).substringBefore('-').substringBefore('_')
            return if (base in SUPPORTED_LANGS) base else null
        }

        fun getStrings(lang: String = currentLang): LangStrings {
            return TRANSLATIONS[normalizeLang(lang) ?: "en"] ?: TRANSLATIONS.getValue("en")
        }

        fun getLocalizedModeTitle(mode: String, lang: String = currentLang): String {
            val s = getStrings(lang)
            return when (mode) {
                "SEISMIC_GUARD" -> s.modeGuard
                "SOS_TRANSMIT" -> s.modeSos
                "RADAR_RECEIVER" -> s.modeRadar
                else -> s.modeIdle
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var barometer: Sensor? = null

    private var wakeLock: PowerManager.WakeLock? = null
    private var audioManager: AudioManager? = null
    private var cameraManager: CameraManager? = null
    private var flashCameraId: String? = null

    private val shakeTimestamps = mutableListOf<Long>()
    private var lastShakeTime = 0L
    private var baselinePressure: Float? = null
    private var currentPressure: Float? = null

    private val isSosRunning = AtomicBoolean(false)
    private var sosThread: Thread? = null

    private val isRadarRunning = AtomicBoolean(false)
    private var radarThread: Thread? = null

    private val sampleRate = 44100
    private val targetFreq = 18500.0
    private val noiseFreq = 1000.0

    @Volatile
    private var currentSubState: SubState = SubState.IDLE_PROMPT

    @Volatile
    private var lastShakeCountForSub: Int = 0
        override fun onCreate() {
        super.onCreate()
        resolveAndApplyLanguage(null)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        barometer = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        cameraManager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        resolveFlashCameraId()
        createNotificationChannel()
        acquireWakeLock()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val incomingLang = intent?.getStringExtra(EXTRA_LANG)
        val langChanged = resolveAndApplyLanguage(incomingLang)
        if (langChanged) {
            createNotificationChannel()
        }

        ensureForegroundStarted()
        acquireWakeLock()

        when (intent?.action) {
            ACTION_SET_LANG -> {
                refreshLocalizedStatusBroadcast()
            }
            ACTION_START_GUARD -> startSeismicGuard()
            ACTION_START_SOS_NOW -> startSosTransmissionNow()
            ACTION_START_RADAR -> startRadarMode()
            ACTION_STOP_ALL -> stopAllOperations(stopSelfAfter = true)
            else -> {
                if (currentMode == "IDLE") {
                    startSeismicGuard()
                } else if (langChanged) {
                    refreshLocalizedStatusBroadcast()
                }
            }
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val restartIntent = Intent(applicationContext, UltraSosService::class.java).apply {
            action = when (currentMode) {
                "SOS_TRANSMIT" -> ACTION_START_SOS_NOW
                "RADAR_RECEIVER" -> ACTION_START_RADAR
                else -> ACTION_START_GUARD
            }
            putExtra(EXTRA_LANG, currentLang)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                applicationContext.startForegroundService(restartIntent)
            } else {
                applicationContext.startService(restartIntent)
            }
        } catch (_: Exception) {
        }
    }
        override fun onDestroy() {
        stopAllOperations(stopSelfAfter = false)
        releaseWakeLock()
        super.onDestroy()
    }

    private fun resolveAndApplyLanguage(intentLang: String?): Boolean {
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val normalizedIntent = normalizeLang(intentLang)
        val resolved = if (normalizedIntent != null) {
            prefs.edit().putString(PREF_LANG, normalizedIntent).apply()
            normalizedIntent
        } else {
            val saved = normalizeLang(prefs.getString(PREF_LANG, null))
            if (saved != null) {
                saved
            } else {
                val sys = normalizeLang(Locale.getDefault().language) ?: "en"
                sys
            }
        }
        val changed = resolved != currentLang
        currentLang = resolved
        liveModeTitle = getLocalizedModeTitle(currentMode, resolved)
        liveSubText = formatSubText(currentSubState, lastShakeCountForSub, resolved)
        return changed
    }

    private fun formatSubText(
        state: SubState,
        shakeCount: Int = lastShakeCountForSub,
        lang: String = currentLang
    ): String {
        val s = getStrings(lang)
        return when (state) {
            SubState.IDLE_PROMPT -> s.idlePrompt
            SubState.GUARD_MONITORING -> s.guardMonitoring
            SubState.GUARD_SHAKE_COUNT -> s.guardShakeCount(shakeCount)
            SubState.SOS_STARTING -> s.sosStarting
            SubState.SOS_TRANSMITTING -> s.sosTransmitting
            SubState.SOS_SOUND_WAKE_RESTART -> s.sosSoundWakeRestart
            SubState.SOS_STANDBY_MIC -> s.sosStandbyMic
            SubState.RADAR_MIC_REQUIRED -> s.radarMicRequired
            SubState.RADAR_SEARCHING -> s.radarSearching
            SubState.RADAR_DETECTED -> s.radarDetected
        }
    }

    private fun refreshLocalizedStatusBroadcast() {
        publishStatus(
            mode = currentMode,
            primary = livePrimaryText,
            subState = currentSubState,
            shakeCount = lastShakeCountForSub,
            targetDetected = isTargetDetected
        )
    }

    private fun ensureForegroundStarted() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } catch (_: SecurityException) {
                startForeground(NOTIFICATION_ID, notification)
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val s = getStrings(currentLang)
            val channel = NotificationChannel(
                CHANNEL_ID,
                s.channelName,
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = s.channelDesc
                setShowBadge(false)
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val localizedTitle = getLocalizedModeTitle(currentMode, currentLang)
        val localizedSub = formatSubText(currentSubState, lastShakeCountForSub, currentLang)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("UltraSOS — $localizedTitle")
            .setContentText("$livePrimaryText • $localizedSub")
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun publishStatus(
        mode: String = currentMode,
        primary: String = livePrimaryText,
        subState: SubState = currentSubState,
        shakeCount: Int = lastShakeCountForSub,
        targetDetected: Boolean = isTargetDetected
    ) {
        val modeTitle = getLocalizedModeTitle(mode, currentLang)
        val sub = formatSubText(subState, shakeCount, currentLang)

        currentMode = mode
        currentSubState = subState
        lastShakeCountForSub = shakeCount
        liveModeTitle = modeTitle
        livePrimaryText = primary
        liveSubText = sub
        isTargetDetected = targetDetected

        mainHandler.post {
            updateNotification()
            val broadcastIntent = Intent(ACTION_STATUS_UPDATE).apply {
                setPackage(packageName)
                putExtra(EXTRA_MODE, mode)
                putExtra(EXTRA_MODE_TITLE, modeTitle)
                putExtra(EXTRA_PRIMARY_TEXT, primary)
                putExtra(EXTRA_SUB_TEXT, sub)
                putExtra(EXTRA_TARGET_DETECTED, targetDetected)
                putExtra(EXTRA_LANG, currentLang)
            }
            sendBroadcast(broadcastIntent)
            onStatusChanged?.invoke()
        }
    }

    private fun acquireWakeLock() {
        try {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (wakeLock == null) {
                wakeLock = powerManager.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "UltraSOS:24x7PartialWakeLock"
                ).apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire()
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {
        }
    }
        private fun resolveFlashCameraId() {
        try {
            val camMgr = cameraManager ?: return
            for (id in camMgr.cameraIdList) {
                val chars = camMgr.getCameraCharacteristics(id)
                val hasFlash = chars.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val lensFacing = chars.get(android.hardware.camera2.CameraCharacteristics.LENS_FACING)
                if (hasFlash && lensFacing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK) {
                    flashCameraId = id
                    return
                }
            }
            for (id in camMgr.cameraIdList) {
                val chars = camMgr.getCameraCharacteristics(id)
                val hasFlash = chars.get(android.hardware.camera2.CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                if (hasFlash) {
                    flashCameraId = id
                    return
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun setTorchState(enabled: Boolean) {
        try {
            val id = flashCameraId ?: return
            cameraManager?.setTorchMode(id, enabled)
        } catch (_: Exception) {
        }
    }

    // =========================================================================
    // SEISMIC GUARD MODE
    // =========================================================================
    private fun startSeismicGuard() {
        stopWorkersOnly()
        shakeTimestamps.clear()
        lastShakeTime = 0L
        baselinePressure = null
        currentPressure = null

        publishStatus(
            mode = "SEISMIC_GUARD",
            primary = "1.00 G",
            subState = SubState.GUARD_MONITORING,
            shakeCount = 0,
            targetDetected = false
        )

        accelerometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME)
        }
        barometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || currentMode != "SEISMIC_GUARD") return

        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                val x = event.values[0]
                val y = event.values[1]
                val z = event.values[2]
                val gForce = sqrt((x * x + y * y + z * z).toDouble()) / SensorManager.GRAVITY_EARTH

                val now = System.currentTimeMillis()
                shakeTimestamps.removeAll { now - it > 12_000L }

                if (gForce > 2.2 && (now - lastShakeTime) > 250L) {
                    lastShakeTime = now
                    shakeTimestamps.add(now)
                    evaluateSeismicTrigger()
                }

                if (currentMode == "SEISMIC_GUARD") {
                    publishStatus(
                        mode = "SEISMIC_GUARD",
                        primary = String.format(Locale.US, "%.2f G", gForce),
                        subState = SubState.GUARD_SHAKE_COUNT,
                        shakeCount = shakeTimestamps.size
                    )
                }
            }

            Sensor.TYPE_PRESSURE -> {
                val pressureHpa = event.values[0]
                if (baselinePressure == null) {
                    baselinePressure = pressureHpa
                }
                currentPressure = pressureHpa
                evaluateSeismicTrigger()
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        private fun evaluateSeismicTrigger() {
        if (currentMode != "SEISMIC_GUARD") return
        val shakeCount = shakeTimestamps.size
        val pressureDelta = if (baselinePressure != null && currentPressure != null) {
            abs(currentPressure!! - baselinePressure!!)
        } else {
            0f
        }

        if (shakeCount >= 6 || (shakeCount >= 3 && pressureDelta > 0.8f)) {
            sensorManager.unregisterListener(this)
            startSosTransmissionNow()
        }
    }
        // =========================================================================
    // CLICKLESS, SILENT 18.5 kHz SOS TRANSMISSION
    // =========================================================================
    private fun startSosTransmissionNow() {
        stopWorkersOnly()
        sensorManager.unregisterListener(this)
        maximizeSystemAudio()
        requestExclusiveAudioFocus()
        

        isSosRunning.set(true)
        publishStatus(
            mode = "SOS_TRANSMIT",
            primary = "18.5 kHz",
            subState = SubState.SOS_STARTING,
            targetDetected = false
        )

        sosThread = Thread {
            val sosStartTime = System.currentTimeMillis()
            val tenMinutesMs = 10 * 60 * 1000L
            val activeDurationSec = 15
            val standbyDurationSec = 165

            val burstSamplesCount = sampleRate * activeDurationSec
            val fadeSamplesCount = (sampleRate * 0.250).toInt() // 250ms fade-in & fade-out
            val silenceBuffer = ShortArray((sampleRate * 0.100).toInt())

            val burstBuffer = ShortArray(burstSamplesCount)
            for (i in 0 until burstSamplesCount) {
                val angle = 2.0 * PI * targetFreq * i / sampleRate
                val fadeIn = if (i < fadeSamplesCount) i.toDouble() / fadeSamplesCount else 1.0
                val fadeOut = if (i >= burstSamplesCount - fadeSamplesCount) {
                    (burstSamplesCount - i - 1).coerceAtLeast(0).toDouble() / fadeSamplesCount
                } else {
                    1.0
                }
                val envelope = minOf(fadeIn, fadeOut)
                burstBuffer[i] = (sin(angle) * Short.MAX_VALUE * envelope).toInt().toShort()
            }

            val minBufBytes = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val trackBufferBytes = max(minBufBytes, 8192)

            var audioTrack: AudioTrack? = null
            try {
                audioTrack = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(trackBufferBytes)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
                                    var cycleIndex = 0
                while (isSosRunning.get()) {
                    maximizeSystemAudio()

                    val withinFirst10Min = (System.currentTimeMillis() - sosStartTime) <= tenMinutesMs
                    val shouldRunMorse = if (withinFirst10Min) {
                        true
                    } else {
                        cycleIndex % 3 == 0
                    }
                    val morseThread = if (shouldRunMorse) {
                        Thread { runMorseFlashSos(activeDurationSec * 1000L) }.apply { start() }
                    } else {
                        null
                    }

                    audioTrack.play()
                    if (silenceBuffer.isNotEmpty()) {
                        audioTrack.write(silenceBuffer, 0, silenceBuffer.size)
                    }

                    var writtenSamples = 0
                    val chunkSize = 4096

                    val countdownThread = Thread {
                        for (secLeft in activeDurationSec downTo 1) {
                            if (!isSosRunning.get()) break
                            publishStatus(
                                mode = "SOS_TRANSMIT",
                                primary = "18.5 kHz (${secLeft}s)",
                                subState = SubState.SOS_TRANSMITTING
                            )
                            try {
                                Thread.sleep(1000L)
                            } catch (_: InterruptedException) {
                                break
                            }
                        }
                    }.apply { start() }

                    while (isSosRunning.get() && writtenSamples < burstSamplesCount) {
                        val toWrite = minOf(chunkSize, burstSamplesCount - writtenSamples)
                        val wrote = audioTrack.write(burstBuffer, writtenSamples, toWrite)
                        if (wrote > 0) {
                            writtenSamples += wrote
                        } else {
                            break
                        }
                    }

                    try {
                        countdownThread.join(1500L)
                        morseThread?.join(1500L)
                    } catch (_: InterruptedException) {
                    }
                    setTorchState(false)

                    try {
                        audioTrack.pause()
                    } catch (_: Exception) {
                    }

                    cycleIndex++

                    if (!isSosRunning.get()) break

                    // 3 qısa geofonik vibrasiya
                    triggerGeophonicVibration()

                    if (!isSosRunning.get()) break

                    // 165 saniyə enerji qənaəti gözləməsi + yüksək səs oyanışı (amplituda > 22000)
                    val wokeByLoudSound = runStandbyWithSoundWake(standbyDurationSec)
                    if (!isSosRunning.get()) break

                    if (wokeByLoudSound) {
                        publishStatus(
                            mode = "SOS_TRANSMIT",
                            primary = "18.5 kHz",
                            subState = SubState.SOS_SOUND_WAKE_RESTART
                        )
                    }
                }
            } catch (_: Exception) {
            } finally {
                setTorchState(false)
                try {
                    audioTrack?.stop()
                    audioTrack?.release()
                } catch (_: Exception) {
                }
            }
        }.apply {
            name = "UltraSos-Transmitter"
            isDaemon = true
            start()
        }
    }

    private fun maximizeSystemAudio() {
        val am = audioManager ?: return

        try {
            am.ringerMode = AudioManager.RINGER_MODE_NORMAL
        } catch (_: Exception) {
        }

        try {
            val maxAlarm = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            am.setStreamVolume(AudioManager.STREAM_ALARM, maxAlarm, 0)
        } catch (_: Exception) {
        }

        try {
            val maxRing = am.getStreamMaxVolume(AudioManager.STREAM_RING)
            am.setStreamVolume(AudioManager.STREAM_RING, maxRing, 0)
        } catch (_: Exception) {
        }

        try {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0)
        } catch (_: Exception) {
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && Settings.System.canWrite(this)) {
            try {
                Settings.System.putInt(contentResolver, Settings.System.SCREEN_OFF_TIMEOUT, 15000)
            } catch (_: Exception) {
            }
        }
    }

    private fun runMorseFlashSos(maxDurationMs: Long) {
        // Morze SOS: ... --- ... (dot=150ms, dash=450ms, intra-gap=150ms, letter-gap=450ms, cycle-gap=1200ms)
        val dot = 150L
        val dash = 450L
        val gap = 150L
        val letterGap = 450L
        val endTime = System.currentTimeMillis() + maxDurationMs

        fun flash(durationMs: Long) {
            if (!isSosRunning.get() || System.currentTimeMillis() >= endTime) return
            setTorchState(true)
            sleepInterruptible(minOf(durationMs, (endTime - System.currentTimeMillis()).coerceAtLeast(0L)))
            setTorchState(false)
        }

        while (isSosRunning.get() && System.currentTimeMillis() < endTime) {
            // S: ...
            flash(dot); sleepInterruptible(gap)
            flash(dot); sleepInterruptible(gap)
            flash(dot)
            sleepInterruptible(letterGap)

            // O: ---
            flash(dash); sleepInterruptible(gap)
            flash(dash); sleepInterruptible(gap)
            flash(dash)
            sleepInterruptible(letterGap)

            // S: ...
            flash(dot); sleepInterruptible(gap)
            flash(dot); sleepInterruptible(gap)
            flash(dot)

            sleepInterruptible(1200L)
        }
        setTorchState(false)
    }

    private fun triggerGeophonicVibration() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }

            if (!vibrator.hasVibrator()) return

            for (i in 0 until 3) {
                if (!isSosRunning.get()) break
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(140, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator.vibrate(140)
                }
                sleepInterruptible(260L)
            }
        } catch (_: Exception) {
        }
    }
            private fun runStandbyWithSoundWake(standbySeconds: Int): Boolean {
        val hasMicPermission = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        var audioRecord: AudioRecord? = null
        val readSize = 1024
        val micBuffer = ShortArray(readSize)

        if (hasMicPermission) {
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                val bufBytes = max(minBuf, readSize * 2)
                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufBytes
                )
                if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                    audioRecord.release()
                    audioRecord = AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufBytes
                    )
                }
                if (audioRecord.state == AudioRecord.STATE_INITIALIZED) {
                    audioRecord.startRecording()
                } else {
                    audioRecord.release()
                    audioRecord = null
                }
            } catch (_: Exception) {
                try {
                    audioRecord?.release()
                } catch (_: Exception) {
                }
                audioRecord = try {
                    val minBuf = AudioRecord.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT
                    )
                    val bufBytes = max(minBuf, readSize * 2)
                    val fallback = AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufBytes
                    )
                    if (fallback.state == AudioRecord.STATE_INITIALIZED) {
                        fallback.startRecording()
                        fallback
                    } else {
                        fallback.release()
                        null
                    }
                } catch (_: Exception) {
                    null
                }
            }
        }

        try {
            for (secLeft in standbySeconds downTo 1) {
                if (!isSosRunning.get()) return false

                val mins = secLeft / 60
                val secs = secLeft % 60
                publishStatus(
                    mode = "SOS_TRANSMIT",
                    primary = String.format(Locale.US, "%02d:%02d", mins, secs),
                    subState = SubState.SOS_STANDBY_MIC
                )

                val sliceEnd = System.currentTimeMillis() + 1000L
                while (isSosRunning.get() && System.currentTimeMillis() < sliceEnd) {
                    if (audioRecord != null) {
                        val read = audioRecord.read(micBuffer, 0, readSize)
                        if (read > 0) {
                            var peak = 0
                            for (idx in 0 until read) {
                                val amp = abs(micBuffer[idx].toInt())
                                if (amp > peak) peak = amp
                            }
                            if (peak > 22000) {
                                return true
                            }
                        }
                    }
                    try {
                        Thread.sleep(50L)
                    } catch (_: InterruptedException) {
                        return false
                    }
                }
            }
            return false
        } finally {
            try {
                audioRecord?.stop()
                audioRecord?.release()
            } catch (_: Exception) {
            }
        }
    }

    // =========================================================================
    // ACOUSTIC RADAR MODE (4096 Hann + Goertzel: 18500 Hz vs 1000 Hz)
    // =========================================================================
    private fun startRadarMode() {
        stopWorkersOnly()
        sensorManager.unregisterListener(this)

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            publishStatus(
                mode = "RADAR_RECEIVER",
                primary = "0%",
                subState = SubState.RADAR_MIC_REQUIRED,
                targetDetected = false
            )
            return
        }

        isRadarRunning.set(true)
        publishStatus(
            mode = "RADAR_RECEIVER",
            primary = "0%",
            subState = SubState.RADAR_SEARCHING,
            targetDetected = false
        )

        radarThread = Thread {
            val blockSize = 4096
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferSize = max(minBuf, blockSize * 2)

            var audioRecord: AudioRecord? = null
            try {
                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
                if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                    audioRecord.release()
                    audioRecord = AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufferSize
                    )
                }

                val buffer = ShortArray(blockSize)
                audioRecord.startRecording()

                while (isRadarRunning.get()) {
                    val readCount = audioRecord.read(buffer, 0, blockSize)
                    if (readCount == blockSize) {
                        val magT = computeGoertzelHann(buffer, blockSize, targetFreq, sampleRate)
                        val magN = computeGoertzelHann(buffer, blockSize, noiseFreq, sampleRate)

                        val ratio = magT / (magN + 2.5)
                        val pct = ((ratio - 0.08) * 260.0).coerceIn(0.0, 100.0)
                        val detected = pct >= 28.0

                        publishStatus(
                            mode = "RADAR_RECEIVER",
                            primary = "${pct.toInt()}%",
                            subState = if (detected) {
                                SubState.RADAR_DETECTED
                            } else {
                                SubState.RADAR_SEARCHING
                            },
                            targetDetected = detected
                        )
                    }
                }
            } catch (_: Exception) {
            } finally {
                try {
                    audioRecord?.stop()
                    audioRecord?.release()
                } catch (_: Exception) {
                }
            }
        }.apply {
            name = "UltraSos-Radar"
            isDaemon = true
            start()
        }
    }
            private fun computeGoertzelHann(
        samples: ShortArray,
        numSamples: Int,
        targetFrequency: Double,
        samplingRate: Int
    ): Double {
        val k = (0.5 + (numSamples * targetFrequency) / samplingRate).toInt()
        val omega = (2.0 * PI * k) / numSamples
        val coeff = 2.0 * cos(omega)

        var q0 = 0.0
        var q1 = 0.0
        var q2 = 0.0

        val denom = max(1, numSamples - 1).toDouble()
        for (i in 0 until numSamples) {
            val hann = 0.5 * (1.0 - cos((2.0 * PI * i) / denom))
            val x = (samples[i] / 32768.0) * hann
            q0 = coeff * q1 - q2 + x
            q2 = q1
            q1 = q0
        }

        val magSq = (q1 * q1) + (q2 * q2) - (q1 * q2 * coeff)
        return sqrt(max(0.0, magSq))
    }

    // =========================================================================
    // STOP & CLEANUP
    // =========================================================================
    private fun stopWorkersOnly() {
        isSosRunning.set(false)
        sosThread?.interrupt()
        sosThread = null

        isRadarRunning.set(false)
        radarThread?.interrupt()
        radarThread = null

        setTorchState(false)
        releaseExclusiveAudioFocus()
        
    }

    private fun stopAllOperations(stopSelfAfter: Boolean) {
        stopWorkersOnly()
        sensorManager.unregisterListener(this)

        publishStatus(
            mode = "IDLE",
            primary = "--",
            subState = SubState.IDLE_PROMPT,
            shakeCount = 0,
            targetDetected = false
        )

        if (stopSelfAfter) {
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            stopSelf()
        }
    }

    private fun sleepInterruptible(durationMs: Long) {
        if (durationMs <= 0L) return
        val end = System.currentTimeMillis() + durationMs
        while (isSosRunning.get() && System.currentTimeMillis() < end) {
            val rem = minOf(100L, end - System.currentTimeMillis())
            try {
                Thread.sleep(rem)
            } catch (_: InterruptedException) {
                break
            }
        }
    }
   private var sosAudioFocusRequest: android.media.AudioFocusRequest? = null

private fun requestExclusiveAudioFocus() {
    try {
        val am = audioManager ?: return
        val keyCodes = intArrayOf(KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_STOP)
        for (keyCode in keyCodes) {
            try {
                val eventTime = SystemClock.uptimeMillis()
                am.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_DOWN, keyCode, 0))
                am.dispatchMediaKeyEvent(KeyEvent(eventTime, eventTime, KeyEvent.ACTION_UP, keyCode, 0))
            } catch (_: Exception) {
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val attrs = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            val req = android.media.AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(attrs)
                .setWillPauseWhenDucked(true)
                .build()
            sosAudioFocusRequest = req
            am.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            am.requestAudioFocus(null, AudioManager.STREAM_ALARM, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        }
    } catch (_: Exception) {
    }
}

private fun releaseExclusiveAudioFocus() {
    try {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            sosAudioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
            sosAudioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            am.abandonAudioFocus(null)
        }
    } catch (_: Exception) {
    }
}
}
