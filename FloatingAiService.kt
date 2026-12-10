package com.sv.edgeai

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.math.abs

class FloatingAiService : Service() {

    companion object {
        @Volatile
        var isRunning: Boolean = false
            private set

        @Volatile
        private var activeInstance: FloatingAiService? = null

        private const val CHANNEL_ID = "sv_edge_ai_channel"
        private const val NOTIFICATION_ID = 707

        fun onAttachmentPicked(data: AttachmentData) { activeInstance?.handlePickedAttachment(data) }
        fun onAttachmentCancelled() { activeInstance?.restorePanelAfterPicker() }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var bubbleView: View
    private lateinit var bubbleParams: WindowManager.LayoutParams
    private lateinit var panelView: View
    private lateinit var panelParams: WindowManager.LayoutParams

    private lateinit var tabChat: TextView
    private lateinit var tabGame: TextView
    private lateinit var tabTasks: TextView
    private lateinit var tabText: TextView

    private lateinit var secChat: View
    private lateinit var secGame: View
    private lateinit var secTasks: View
    private lateinit var secText: View

    private lateinit var btnToggleSpeak: TextView
    private lateinit var cbSeeScreen: CheckBox
    private lateinit var cbControlScreen: CheckBox
    private lateinit var tvStatus: TextView
    private lateinit var tvAttachment: TextView
    private lateinit var scrollChat: ScrollView
    private lateinit var chatContainer: LinearLayout
    private lateinit var etPrompt: EditText
    private lateinit var btnAttach: Button
    private lateinit var btnMic: Button
    private lateinit var btnSend: Button

    private lateinit var etGameGoal: EditText
    private lateinit var btnGameToggle: Button
    private lateinit var tvGameLog: TextView

    private lateinit var etNewTask: EditText
    private lateinit var tasksContainer: LinearLayout

    private lateinit var etQuickText: EditText
    private lateinit var tvQuickResult: TextView

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var activeJob: Job? = null
    private var gameLoopJob: Job? = null
    private var isPanelOpen = false
    private var speakEnabled = true

    private lateinit var speaker: VoiceSpeaker
    private val chatHistory = mutableListOf<ChatMemory>()

    private var pendingAttachment: AttachmentData? = null
    private var mediaRecorder: MediaRecorder? = null
    private var voiceFile: File? = null
    private var isRecording = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        activeInstance = this
        speakEnabled = Prefs.isSpeakEnabled(this)
        speaker = VoiceSpeaker(this)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        startForegroundSafe()
        setupBubble()
        setupPanel()
    }

    override fun onDestroy() {
        isRunning = false
        activeInstance = null
        stopRecorderQuietly()
        gameLoopJob?.cancel()
        activeJob?.cancel()
        speaker.shutdown()
        scope.cancel()
        runCatching { windowManager.removeView(bubbleView) }
        runCatching { windowManager.removeView(panelView) }
        super.onDestroy()
    }

    private fun startForegroundSafe() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Sv Edge AI JARVIS", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
        val openAppIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Sv Edge AI • JARVIS faol")
            .setContentText("Ovozli yordamchi va ekran boshqaruvi tayyor")
            .setSmallIcon(R.drawable.ic_launcher_fg)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            val fgsType = if (hasMic) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            }
            startForeground(NOTIFICATION_ID, notification, fgsType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun setupBubble() {
        bubbleView = LayoutInflater.from(this).inflate(R.layout.overlay_bubble, null)
        val screenHeight = resources.displayMetrics.heightPixels

        bubbleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = screenHeight / 2
        }

        var initialX = 0; var initialY = 0; var touchX = 0f; var touchY = 0f; var isDragging = false
        bubbleView.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = bubbleParams.x; initialY = bubbleParams.y
                    touchX = event.rawX; touchY = event.rawY; isDragging = false; true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt(); val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 10 || abs(dy) > 10) isDragging = true
                    bubbleParams.x = initialX + dx; bubbleParams.y = initialY + dy
                    windowManager.updateViewLayout(bubbleView, bubbleParams); true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) openPanel() else {
                        val sw = resources.displayMetrics.widthPixels
                        bubbleParams.x = if (bubbleParams.x + bubbleView.width / 2 < sw / 2) 0 else sw - bubbleView.width
                        windowManager.updateViewLayout(bubbleView, bubbleParams)
                    }
                    true
                }
                else -> false
            }
        }
        windowManager.addView(bubbleView, bubbleParams)
    }

    private fun setupPanel() {
        panelView = LayoutInflater.from(this).inflate(R.layout.overlay_panel, null)
        panelView.visibility = View.GONE
        panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }

        tabChat = panelView.findViewById(R.id.tabChat)
        tabGame = panelView.findViewById(R.id.tabGame)
        tabTasks = panelView.findViewById(R.id.tabTasks)
        tabText = panelView.findViewById(R.id.tabText)

        secChat = panelView.findViewById(R.id.secChat)
        secGame = panelView.findViewById(R.id.secGame)
        secTasks = panelView.findViewById(R.id.secTasks)
        secText = panelView.findViewById(R.id.secText)

        btnToggleSpeak = panelView.findViewById(R.id.btnToggleSpeak)
        cbSeeScreen = panelView.findViewById(R.id.cbSeeScreen)
        cbControlScreen = panelView.findViewById(R.id.cbControlScreen)
        tvStatus = panelView.findViewById(R.id.tvPanelStatus)
        tvAttachment = panelView.findViewById(R.id.tvAttachment)
        scrollChat = panelView.findViewById(R.id.scrollChat)
        chatContainer = panelView.findViewById(R.id.chatContainer)
        etPrompt = panelView.findViewById(R.id.etPrompt)
        btnAttach = panelView.findViewById(R.id.btnAttach)
        btnMic = panelView.findViewById(R.id.btnMic)
        btnSend = panelView.findViewById(R.id.btnSend)

        etGameGoal = panelView.findViewById(R.id.etGameGoal)
        btnGameToggle = panelView.findViewById(R.id.btnGameToggle)
        tvGameLog = panelView.findViewById(R.id.tvGameLog)

        etNewTask = panelView.findViewById(R.id.etNewTask)
        tasksContainer = panelView.findViewById(R.id.tasksContainer)

        etQuickText = panelView.findViewById(R.id.etQuickText)
        tvQuickResult = panelView.findViewById(R.id.tvQuickResult)

        btnToggleSpeak.text = if (speakEnabled) "🔊" else "🔇"
        btnToggleSpeak.setOnClickListener {
            speakEnabled = !speakEnabled
            Prefs.setSpeakEnabled(this, speakEnabled)
            btnToggleSpeak.text = if (speakEnabled) "🔊" else "🔇"
            if (!speakEnabled) speaker.stop()
        }

        panelView.findViewById<View>(R.id.btnMinimize).setOnClickListener { closePanel() }
        panelView.findViewById<View>(R.id.btnCloseService).setOnClickListener { stopSelf() }

        tabChat.setOnClickListener { selectTab(0) }
        tabGame.setOnClickListener { selectTab(1) }
        tabTasks.setOnClickListener { selectTab(2); refreshTasksUi() }
        tabText.setOnClickListener { selectTab(3) }

        tvAttachment.setOnClickListener { pendingAttachment = null; tvAttachment.visibility = View.GONE }
        btnAttach.setOnClickListener {
            panelView.visibility = View.GONE
            startActivity(Intent(this, AttachmentPickerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        btnMic.setOnClickListener { if (isRecording) stopRecordingAndSend() else startRecording() }
        btnSend.setOnClickListener { sendPrompt() }
        etPrompt.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { sendPrompt(); true } else false
        }

        // Auto-Game button
        btnGameToggle.setOnClickListener { toggleAutoGame() }

        // Daily tasks add button
        panelView.findViewById<Button>(R.id.btnAddTask).setOnClickListener {
            val t = etNewTask.text.toString().trim()
            if (t.isNotEmpty()) {
                TaskStore.add(this, t)
                etNewTask.setText("")
                refreshTasksUi()
            }
        }

        // Quick Text Editor buttons
        panelView.findViewById<Button>(R.id.btnFixGrammar).setOnClickListener {
            runQuickText("Matnning imlo va grammatik xatolarini to'g'irla.")
        }
        panelView.findViewById<Button>(R.id.btnPolishText).setOnClickListener {
            runQuickText("Matnni chiroyli, ravon va ta'sirli qilib qayta yoz.")
        }
        panelView.findViewById<Button>(R.id.btnTranslateText).setOnClickListener {
            runQuickText("Agar matn o'zbekcha bo'lsa ingliz va rus tiliga, agar boshqa tilda bo'lsa o'zbek tiliga tarjima qil.")
        }
        tvQuickResult.setOnClickListener {
            val txt = tvQuickResult.text.toString()
            if (txt.isNotBlank()) {
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("SvEdgeAI", txt))
                Toast.makeText(this, "Nusxalandi!", Toast.LENGTH_SHORT).show()
            }
        }

        // Drag panel by header
        val header = panelView.findViewById<View>(R.id.panelHeader)
        var startX = 0; var startY = 0; var rawX = 0f; var rawY = 0f
        header.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { startX = panelParams.x; startY = panelParams.y; rawX = event.rawX; rawY = event.rawY; true }
                MotionEvent.ACTION_MOVE -> {
                    panelParams.x = startX + (event.rawX - rawX).toInt()
                    panelParams.y = startY + (event.rawY - rawY).toInt()
                    windowManager.updateViewLayout(panelView, panelParams); true
                }
                else -> false
            }
        }

        windowManager.addView(panelView, panelParams)
        addMessage("Salom! Men JARVIS — sizning shaxsiy AI do'stingizman. Gapiring, hazillashing yoki buyruq bering!", isUser = false)
    }

    private fun selectTab(idx: Int) {
        val tabs = listOf(tabChat, tabGame, tabTasks, tabText)
        val secs = listOf(secChat, secGame, secTasks, secText)
        for (i in tabs.indices) {
            tabs[i].setBackgroundResource(if (i == idx) R.drawable.bg_chip_active else R.drawable.bg_chip_idle)
            tabs[i].setTextColor(Color.parseColor(if (i == idx) "#FFFFFF" else "#CBD5E1"))
            secs[i].visibility = if (i == idx) View.VISIBLE else View.GONE
        }
    }

    private fun refreshTasksUi() {
        tasksContainer.removeAllViews()
        val items = TaskStore.list(this)
        if (items.isEmpty()) {
            val empty = TextView(this).apply {
                text = "Hozircha vazifalar yo'q. Yangi vazifa qo'shing yoki JARVIS'ga ayting!"
                setTextColor(Color.parseColor("#64748B"))
                textSize = 12f
                setPadding(8, 12, 8, 12)
            }
            tasksContainer.addView(empty)
            return
        }
        for (task in items) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_msg_ai)
                setPadding(16, 12, 16, 12)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = 8 }
            }
            val label = TextView(this).apply {
                text = (if (task.done) "✅ " else "⬜ ") + task.title
                setTextColor(Color.parseColor(if (task.done) "#64748B" else "#F8FAFC"))
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { TaskStore.toggle(this@FloatingAiService, task.id); refreshTasksUi() }
            }
            val del = TextView(this).apply {
                text = "🗑"
                textSize = 14f
                setPadding(14, 0, 4, 0)
                setOnClickListener { TaskStore.delete(this@FloatingAiService, task.id); refreshTasksUi() }
            }
            row.addView(label)
            row.addView(del)
            tasksContainer.addView(row)
        }
    }

    private fun runQuickText(instruction: String) {
        val text = etQuickText.text.toString().trim()
        if (text.isEmpty()) { tvQuickResult.text = "Avval matn kiriting."; return }
        val apiKey = Prefs.getApiKey(this)
        if (apiKey.isEmpty()) { tvQuickResult.text = "API kalit topilmadi."; return }
        val model = Prefs.getModel(this)
        tvQuickResult.text = "Tahrirlanmoqda..."
        scope.launch {
            val out = withContext(Dispatchers.IO) { GeminiClient.quickEditText(apiKey, model, text, instruction) }
            tvQuickResult.text = out
        }
    }

    private fun toggleAutoGame() {
        if (gameLoopJob?.isActive == true) {
            gameLoopJob?.cancel()
            gameLoopJob = null
            btnGameToggle.text = "▶ Avto-O'yinni Boshlash"
            btnGameToggle.setBackgroundColor(Color.parseColor("#10B981"))
            bubbleView.setBackgroundResource(R.drawable.bg_bubble)
            tvStatus.text = "Avto-O'yin to'xtatildi"
            return
        }
        val goal = etGameGoal.text.toString().trim().ifEmpty { "O'yinda foydali harakat qil va davom et" }
        val apiKey = Prefs.getApiKey(this)
        val controller = ScreenControlService.instance
        if (apiKey.isEmpty() || controller == null) {
            tvGameLog.text = "Avval API kalit va Maxsus imkoniyatlarni yoqing!"
            return
        }
        btnGameToggle.text = "⏹ Avto-O'yinni To'xtatish"
        btnGameToggle.setBackgroundColor(Color.parseColor("#EF4444"))
        bubbleView.setBackgroundResource(R.drawable.bg_bubble_active)
        closePanel()

        val model = Prefs.getModel(this)
        gameLoopJob = scope.launch {
            var round = 0
            while (isActive) {
                round++
                val uiTree = controller.dumpUiElements()
                val shot = captureCleanScreenshot()
                val res = withContext(Dispatchers.IO) {
                    GeminiClient.ask(
                        apiKey = apiKey,
                        model = model,
                        userPrompt = "Goal: $goal (cycle $round)",
                        screenshot = shot,
                        uiTree = uiTree,
                        tasksSummary = "",
                        controlEnabled = true,
                        gameAutoMode = true
                    )
                }
                tvGameLog.text = "#$round: ${res.reply}"
                if (res.actions.isNotEmpty()) executeActions(controller, res.actions)
                delay(1800)
            }
        }
    }

    private fun handlePickedAttachment(data: AttachmentData) {
        scope.launch {
            pendingAttachment = data
            tvAttachment.text = "📎 ${data.name}  (o'chirish uchun bosing)"
            tvAttachment.visibility = View.VISIBLE
            if (isPanelOpen) panelView.visibility = View.VISIBLE
        }
    }

    private fun restorePanelAfterPicker() {
        scope.launch { if (isPanelOpen) panelView.visibility = View.VISIBLE }
    }

    private fun startRecording() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            addMessage("Mikrofon ruxsati yo'q. Ilovani ochib ruxsat bering.", isUser = false)
            return
        }
        speaker.stop()
        try {
            val file = File(cacheDir, "voice_msg.m4a")
            if (file.exists()) file.delete()
            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            rec.setAudioSource(MediaRecorder.AudioSource.MIC)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            rec.setAudioSamplingRate(16000)
            rec.setAudioEncodingBitRate(64000)
            rec.setOutputFile(file.absolutePath)
            rec.prepare()
            rec.start()
            mediaRecorder = rec; voiceFile = file; isRecording = true
            btnMic.text = "⏹"
            btnMic.setBackgroundColor(Color.parseColor("#EF4444"))
            tvStatus.text = "JARVIS tinglamoqda... Tugatish uchun ⏹ bosing"
        } catch (e: Exception) {
            stopRecorderQuietly()
            addMessage("Ovoz yozishda xatolik: ${e.message}", isUser = false)
        }
    }

    private fun stopRecordingAndSend() {
        val file = voiceFile
        stopRecorderQuietly()
        btnMic.text = "🎤"
        btnMic.setBackgroundColor(Color.parseColor("#0891B2"))
        if (file == null || !file.exists() || file.length() < 500) { tvStatus.text = "JARVIS tayyor"; return }
        val bytes = file.readBytes()
        file.delete()
        sendPrompt(audioBytes = bytes)
    }

    private fun stopRecorderQuietly() {
        isRecording = false
        try { mediaRecorder?.stop() } catch (_: Exception) {}
        try { mediaRecorder?.release() } catch (_: Exception) {}
        mediaRecorder = null
    }

    private fun openPanel() {
        isPanelOpen = true
        bubbleView.visibility = View.GONE
        panelView.visibility = View.VISIBLE
        panelParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
        windowManager.updateViewLayout(panelView, panelParams)
    }

    private fun closePanel() {
        isPanelOpen = false
        panelView.visibility = View.GONE
        panelParams.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        windowManager.updateViewLayout(panelView, panelParams)
        bubbleView.visibility = View.VISIBLE
    }

    private fun sendPrompt(audioBytes: ByteArray? = null) {
        val typed = etPrompt.text.toString().trim()
        val attachment = pendingAttachment
        if (typed.isEmpty() && attachment == null && audioBytes == null) return

        val apiKey = Prefs.getApiKey(this)
        if (apiKey.isEmpty()) { addMessage("API kalit topilmadi.", isUser = false); return }

        etPrompt.setText("")
        pendingAttachment = null
        tvAttachment.visibility = View.GONE

        val label = buildString {
            if (audioBytes != null) append("🎤 Ovozli xabar")
            if (attachment != null) { if (isNotEmpty()) append("
"); append("📎 ${attachment.name}") }
            if (typed.isNotEmpty()) { if (isNotEmpty()) append("
"); append(typed) }
        }
        addMessage(label, isUser = true)

        val promptForAi = when {
            typed.isNotEmpty() -> typed
            audioBytes != null -> "Foydalanuvchining ovozli xabarini tingla, odamga o'xshash samimiy javob ber va buyruq bo'lsa bajar."
            else -> "Biriktirilgan fayl yoki suratni tahlil qilib ber."
        }

        val seeScreen = cbSeeScreen.isChecked
        val controlScreen = cbControlScreen.isChecked
        val model = Prefs.getModel(this)

        activeJob?.cancel()
        activeJob = scope.launch {
            btnSend.isEnabled = false; btnMic.isEnabled = false
            try {
                runAgentLoop(apiKey, model, promptForAi, seeScreen, controlScreen, attachment, audioBytes)
            } catch (e: Exception) {
                addMessage("Xatolik: ${e.message}", isUser = false)
            } finally {
                tvStatus.text = "JARVIS tayyor"
                btnSend.isEnabled = true; btnMic.isEnabled = true
            }
        }
    }

    private suspend fun runAgentLoop(
        apiKey: String,
        model: String,
        initialPrompt: String,
        seeScreen: Boolean,
        controlScreen: Boolean,
        attachment: AttachmentData?,
        audioBytes: ByteArray?
    ) {
        val maxSteps = if (controlScreen) 5 else 1
        var currentPrompt = initialPrompt

        for (step in 1..maxSteps) {
            val controller = ScreenControlService.instance
            val uiTree = if (controlScreen && controller != null) controller.dumpUiElements() else ""
            val shot = if (seeScreen && controller != null) {
                tvStatus.text = "Ekran ko'rilmoqda..."
                captureCleanScreenshot()
            } else null

            tvStatus.text = "JARVIS o'ylamoqda..."
            val response = withContext(Dispatchers.IO) {
                GeminiClient.ask(
                    apiKey = apiKey,
                    model = model,
                    userPrompt = currentPrompt,
                    screenshot = shot,
                    uiTree = uiTree,
                    tasksSummary = TaskStore.summaryForAi(this@FloatingAiService),
                    controlEnabled = controlScreen && controller != null,
                    history = chatHistory,
                    stepNumber = step,
                    attachment = if (step == 1) attachment else null,
                    audioBytes = if (step == 1) audioBytes else null
                )
            }

            if (step == 1) chatHistory.add(ChatMemory("user", initialPrompt))
            chatHistory.add(ChatMemory("model", response.reply))
            if (chatHistory.size > 12) chatHistory.removeAt(0)

            addMessage(response.reply, isUser = false)
            if (speakEnabled) speaker.speak(response.reply)

            if (response.actions.isEmpty()) break

            tvStatus.text = "Bajarilmoqda..."
            executeActions(controller, response.actions)

            if (response.done || controller == null) break
            delay(380)
            currentPrompt = "Oldingi buyruq bajarildi. Asl vazifa: '$initialPrompt'. Keyingi qadamni bajar yoki tugat."
        }
    }

    private suspend fun captureCleanScreenshot(): Bitmap? {
        val service = ScreenControlService.instance ?: return null
        val wasOpen = isPanelOpen
        if (wasOpen) { panelView.visibility = View.INVISIBLE; delay(90) }
        val bmp = suspendCancellableCoroutine<Bitmap?> { cont ->
            service.captureScreen { result -> if (cont.isActive) cont.resume(result) }
        }
        if (wasOpen) panelView.visibility = View.VISIBLE
        return bmp
    }

    private suspend fun executeActions(controller: ScreenControlService?, actions: List<AiAction>) {
        val dm = resources.displayMetrics
        val width = dm.widthPixels.toFloat()
        val height = dm.heightPixels.toFloat()
        val wasOpen = isPanelOpen
        val needsScreen = actions.any { it.type !in listOf("add_task", "complete_task") }
        if (wasOpen && needsScreen) { panelView.visibility = View.GONE; delay(80) }

        try {
            for (action in actions) {
                when (action.type.lowercase()) {
                    "add_task" -> { TaskStore.add(this, action.text); refreshTasksUi() }
                    "complete_task" -> { TaskStore.completeByText(this, action.text); refreshTasksUi() }
                    "open_app" -> { controller?.openAppByName(action.text); delay(450) }
                    "tap_text" -> {
                        val ok = controller?.clickByText(action.text) == true
                        if (!ok && (action.x > 0 || action.y > 0)) {
                            controller?.tap((action.x.coerceIn(0, 1000) / 1000f) * width, (action.y.coerceIn(0, 1000) / 1000f) * height, 60L)
                        }
                        delay(260)
                    }
                    "tap" -> {
                        controller?.tap((action.x.coerceIn(0, 1000) / 1000f) * width, (action.y.coerceIn(0, 1000) / 1000f) * height, 60L)
                        delay(260)
                    }
                    "long_press" -> {
                        controller?.tap((action.x.coerceIn(0, 1000) / 1000f) * width, (action.y.coerceIn(0, 1000) / 1000f) * height, action.durationMs.coerceIn(400L, 1800L))
                        delay(300)
                    }
                    "swipe" -> {
                        controller?.swipe(
                            (action.x.coerceIn(0, 1000) / 1000f) * width,
                            (action.y.coerceIn(0, 1000) / 1000f) * height,
                            (action.x2.coerceIn(0, 1000) / 1000f) * width,
                            (action.y2.coerceIn(0, 1000) / 1000f) * height,
                            action.durationMs
                        )
                        delay(action.durationMs + 160)
                    }
                    "type" -> { controller?.inputText(action.text); delay(200) }
                    "back" -> { controller?.pressBack(); delay(260) }
                    "home" -> { controller?.pressHome(); delay(260) }
                    "recents" -> { controller?.pressRecents(); delay(260) }
                    "wait" -> delay(action.durationMs.coerceIn(150L, 4000L))
                }
            }
        } finally {
            if (wasOpen && needsScreen) panelView.visibility = View.VISIBLE
        }
    }

    private fun addMessage(text: String, isUser: Boolean) {
        val tv = TextView(this).apply {
            this.text = text
            setTextColor(Color.parseColor("#F8FAFC"))
            textSize = 12.5f
            setPadding(24, 16, 24, 16)
            setBackgroundResource(if (isUser) R.drawable.bg_msg_user else R.drawable.bg_msg_ai)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 10
                gravity = if (isUser) Gravity.END else Gravity.START
            }
        }
        chatContainer.addView(tv)
        scrollChat.post { scrollChat.fullScroll(View.FOCUS_DOWN) }
    }
}
