
package com.nova.assistant

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private var assistantRunning = false
    private var receiverRegistered = false
    private var testRunning = false

    private val handler = Handler(Looper.getMainLooper())

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == NovaBackgroundService.ACTION_STATUS) {
                statusText.text = intent.getStringExtra(
                    NovaBackgroundService.EXTRA_MESSAGE
                ) ?: return
            }
        }
    }

    private val modelPicker =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                statusText.text = "جاري تجهيز نموذج بصمة الصوت..."
                VoicePrint.initializeFromUri(this, uri) { success, message ->
                    showResult(success, message)
                }
            }
        }

    private val voskFolderPicker =
        registerForActivityResult(
            ActivityResultContracts.OpenDocumentTree()
        ) { uri: Uri? ->
            if (uri != null) {
                statusText.text = "جاري استيراد نموذج التعرف العربي..."
                VoskWakeWord.importModel(this, uri) { success, message ->
                    showResult(success, message)
                }
            }
        }

    private val permissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                startAssistantAfterPermission()
            } else {
                statusText.text = "لازم تسمح باستخدام الميكروفون."
            }
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) {
            prepareAssistant()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 30, 32, 30)
        }

        val title = TextView(this).apply {
            text = "نــوفــا"
            textSize = 32f
            gravity = Gravity.CENTER
        }

        statusText = TextView(this).apply {
            text = "أهلاً بيك، أنا نوفا."
            textSize = 18f
            gravity = Gravity.CENTER
            setPadding(8, 20, 8, 20)
        }

        val chooseVoiceModel = Button(this).apply {
            text = "اختيار ملف بصمة الصوت"
            setOnClickListener {
                modelPicker.launch("*/*")
            }
        }

        val registerButton = Button(this).apply {
            text = "تسجيل بصمتي"
            setOnClickListener {
                if (hasMicrophonePermission()) {
                    statusText.text = "جاري تسجيل بصمتك..."
                    VoicePrint.registerOwner(this@MainActivity) { success, message ->
                        showResult(success, message)
                    }
                } else {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }

        val verifyButton = Button(this).apply {
            text = "اختبار بصمتي الصوتية"
            setOnClickListener {
                if (!hasMicrophonePermission()) {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    checkVoiceIdentity(false)
                }
            }
        }

        val startButton = Button(this).apply {
            text = "تشغيل نوفا"
            setOnClickListener {
                if (assistantRunning) {
                    stopAssistant()
                } else if (!hasMicrophonePermission()) {
                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                } else {
                    startAssistantAfterPermission()
                }
            }
        }

        val chooseVoskButton = Button(this).apply {
            text = "استيراد نموذج التعرف العربي"
            setOnClickListener {
                voskFolderPicker.launch(null)
            }
        }

        val testRecognitionButton = Button(this).apply {
            text = "اختبار الميكروفون والتعرف العربي"
            setOnClickListener {
                startRecognitionTest()
            }
        }

        val accessibilityButton = Button(this).apply {
            text = "تفعيل التحكم في التطبيقات"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        layout.addView(title)
        layout.addView(statusText)

        listOf(
            chooseVoiceModel,
            registerButton,
            verifyButton,
            startButton,
            chooseVoskButton,
            testRecognitionButton,
            accessibilityButton
        ).forEach { button ->
            layout.addView(
                button,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = 8
                }
            )
        }

        setContentView(layout)
    }

    private fun startRecognitionTest() {
        if (testRunning) return

        if (!hasMicrophonePermission()) {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        if (assistantRunning) {
            stopAssistant()
            statusText.text = "تم إيقاف نوفا. جاري تجهيز اختبار الصوت..."
            handler.postDelayed({
                runRecognitionTest()
            }, 1200)
        } else {
            runRecognitionTest()
        }
    }

    private fun runRecognitionTest() {
        if (isFinishing || isDestroyed) return

        testRunning = true
        statusText.text = "جاري تجهيز نموذج التعرف العربي..."

        VoskWakeWord.loadSavedModel(this) { ready, message ->
            if (isFinishing || isDestroyed) {
                testRunning = false
                return@loadSavedModel
            }

            if (!ready) {
                testRunning = false
                statusText.text = "تعذر تجهيز النموذج: $message"
                return@loadSavedModel
            }

            statusText.text =
                "قول جملة واضحة الآن، مثل: افتح واتساب. الاختبار لمدة 12 ثانية."

            VoskWakeWord.listenForCommand(
                context = this,
                durationMs = 12000L,
                onPartial = { partial ->
                    if (!isFinishing && !isDestroyed) {
                        statusText.text = "النموذج التقط: $partial"
                    }
                }
            ) { success, result ->
                if (isFinishing || isDestroyed) return@listenForCommand

                if (result == "الاستماع يعمل بالفعل") {
                    testRunning = false
                    statusText.text =
                        "فيه جلسة استماع شغالة بالفعل. أوقف نوفا وجرب تاني."
                    return@listenForCommand
                }

                if (result == "تم إيقاف الاستماع") {
                    testRunning = false
                    statusText.text = result
                    return@listenForCommand
                }

                if (success && result.isNotBlank()) {
                    statusText.text = "النص الذي تعرّف عليه النموذج:\n$result"
                } else {
                    statusText.text = "نتيجة اختبار الصوت:\n$result"
                }

                testRunning = false
            }
        }
    }

    override fun onStart() {
        super.onStart()

        if (!receiverRegistered) {
            val filter = IntentFilter(NovaBackgroundService.ACTION_STATUS)

            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(
                    statusReceiver,
                    filter,
                    Context.RECEIVER_NOT_EXPORTED
                )
            } else {
                @Suppress("DEPRECATION")
                registerReceiver(statusReceiver, filter)
            }

            receiverRegistered = true
        }
    }

    override fun onStop() {
        if (receiverRegistered) {
            unregisterReceiver(statusReceiver)
            receiverRegistered = false
        }
        super.onStop()
    }

    private fun hasMicrophonePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun startAssistantAfterPermission() {
        if (!VoicePrint.hasOwnerVoice(this)) {
            statusText.text = "سجل بصمتك الصوتية الأول."
            return
        }
        checkVoiceIdentity(true)
    }

    private fun checkVoiceIdentity(startAfterMatch: Boolean) {
        statusText.text =
            "اتكلم دلوقتي بصوتك الطبيعي لمدة 5 ثوانٍ..."

        handler.postDelayed({
            if (isFinishing || isDestroyed) return@postDelayed

            VoicePrint.verifyOwner(this) { matched, message ->
                showResult(matched, message)

                if (matched && startAfterMatch) {
                    statusText.text =
                        "تم التأكد من هويتك. جاري تشغيل نوفا..."
                    requestNotificationPermissionAndStart()
                } else if (!matched) {
                    statusText.text =
                        "فشل التأكد من بصمة الصوت. حاول مرة أخرى."
                }
            }
        }, 700)
    }

    private fun requestNotificationPermissionAndStart() {
        if (Build.VERSION.SDK_INT >= 33) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED

            if (!granted) {
                notificationPermissionLauncher.launch(
                    Manifest.permission.POST_NOTIFICATIONS
                )
                return
            }
        }
        prepareAssistant()
    }

    private fun prepareAssistant() {
        statusText.text = "بشغل نوفا في الخلفية..."

        try {
            val intent = Intent(
                this,
                NovaBackgroundService::class.java
            ).apply {
                action = NovaBackgroundService.ACTION_START
            }

            ContextCompat.startForegroundService(this, intent)
            assistantRunning = true
            statusText.text = "نوفا شغالة. قول سامعني ثم الأمر."
        } catch (e: Exception) {
            assistantRunning = false
            statusText.text = "تعذر تشغيل نوفا: ${e.message}"
        }
    }

    private fun stopAssistant() {
        assistantRunning = false

        val intent = Intent(
            this,
            NovaBackgroundService::class.java
        ).apply {
            action = NovaBackgroundService.ACTION_STOP
        }

        startService(intent)
        statusText.text = "نوفا توقفت."
    }

    private fun showResult(success: Boolean, message: String) {
        statusText.text = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        assistantRunning = false
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
