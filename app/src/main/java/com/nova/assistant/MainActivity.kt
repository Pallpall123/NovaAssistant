
package com.nova.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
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
import android.speech.tts.TextToSpeech
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var statusText: TextView
    private var voice: TextToSpeech? = null
    private var voiceReady = false
    private var assistantRunning = false

    private val handler = Handler(Looper.getMainLooper())

    private val modelPicker =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                statusText.text = "جاري تجهيز نموذج بصمة الصوت..."

                VoicePrint.initializeFromUri(this, uri) { success, message ->
                    showResult(success, message)
                    if (success) speak("تم تجهيز نموذج بصمة الصوت.")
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
                    speak(message)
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
                speak("محتاجة إذن الميكروفون.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        voice = TextToSpeech(this, this)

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
                    VoicePrint.registerOwner(this@MainActivity) { success, message ->
                        showResult(success, message)
                        speak(message)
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
                    checkVoiceIdentity(true)
                }
            }
        }

        val chooseVoskButton = Button(this).apply {
            text = "استيراد نموذج التعرف العربي"
            setOnClickListener {
                voskFolderPicker.launch(null)
            }
        }

        layout.addView(title)
        layout.addView(statusText)

        listOf(
            chooseVoiceModel,
            registerButton,
            verifyButton,
            startButton,
            chooseVoskButton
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

    private fun hasMicrophonePermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun startAssistantAfterPermission() {
        if (!VoicePrint.hasOwnerVoice(this)) {
            statusText.text = "سجل بصمتك الصوتية الأول."
            speak("لازم تسجل بصمتك الأول.")
            return
        }

        checkVoiceIdentity(true)
    }

    // تم تعديل التحقق لمنع صوت نوفا من التأثير على تسجيل البصمة
    private fun checkVoiceIdentity(startAfterMatch: Boolean) {

        // إيقاف أي كلام صادر من نوفا
        voice?.stop()

        // إظهار تعليمات للمستخدم بدون تشغيل الصوت
        statusText.text =
            "اتكلم دلوقتي بصوتك الطبيعي لمدة 5 ثوانٍ..."

        // انتظار قصير حتى يختفي صوت السماعة
        handler.postDelayed({

            if (isFinishing || isDestroyed) return@postDelayed

            VoicePrint.verifyOwner(this) { matched, message ->

                showResult(matched, message)

                if (matched && startAfterMatch) {
                    prepareAssistant()

                } else if (!matched) {
                    speak("الصوت مش مطابق.")

                } else {
                    speak(message)
                }
            }

        }, 700)
    }

    private fun prepareAssistant() {
        statusText.text = "بجهز نوفا للتعرف على أوامرك..."

        VoskWakeWord.loadSavedModel(this) { success, message ->
            if (!success) {
                statusText.text = message
                speak("لازم تستورد نموذج التعرف العربي الأول.")
                return@loadSavedModel
            }

            assistantRunning = true
            statusText.text = "نوفا جاهزة. اتفضل قول الأمر."
            speak("أيوه، اتفضل. أنا سامعاك.")

            listenForNextCommand()
        }
    }

    private fun listenForNextCommand() {
        if (!assistantRunning || isFinishing) return

        statusText.text = "نوفا سامعاك... قول الأمر."

        VoskWakeWord.listenForCommand(
            this,
            6500L
        ) { success, result ->

            if (!assistantRunning) return@listenForCommand

            if (success) {
                statusText.text = "سمعت: $result"
                executeCommand(result)
            } else {
                statusText.text = "$result\nهسمعك تاني."
            }

            if (assistantRunning) {
                handler.postDelayed({
                    listenForNextCommand()
                }, 900)
            }
        }
    }

    private fun executeCommand(rawCommand: String) {
        val command = normalize(rawCommand)

        when {
            containsAny(command, "افتح واتساب", "شغل واتساب") ->
                openApp("com.whatsapp", "واتساب")

            containsAny(command, "افتح الكاميرا", "شغل الكاميرا") ->
                openCamera()

            containsAny(command, "افتح يوتيوب", "شغل يوتيوب") ->
                openApp("com.google.android.youtube", "يوتيوب")

            containsAny(command, "افتح فيسبوك", "شغل فيسبوك") ->
                openApp("com.facebook.katana", "فيسبوك")

            containsAny(command, "افتح كروم", "شغل كروم") ->
                openApp("com.android.chrome", "كروم")

            containsAny(command, "افتح الاعدادات", "افتح الضبط") ->
                openSettings()

            containsAny(command, "الشاشه الرئيسيه", "الرئيسيه", "روح للرئيسيه") ->
                goHome()

            containsAny(command, "رجوع", "ارجع", "عوده") ->
                goBack()

            containsAny(command, "اقفل نوفا", "ايقاف نوفا", "اسكتي") -> {
                speak("حاضر، هوقف الاستماع.")
                stopAssistant()
                return
            }

            else -> {
                statusText.text =
                    "الأمر ده لسه مش موجود عندي: $rawCommand"
                speak("الأمر ده لسه مش بعرف أنفذه.")
            }
        }
    }

    private fun normalize(value: String): String {
        return value.lowercase(Locale("ar", "EG"))
            .replace("أ", "ا")
            .replace("إ", "ا")
            .replace("آ", "ا")
            .replace("ى", "ي")
            .replace("ة", "ه")
            .replace("ـ", "")
            .replace(Regex("[ًٌٍَُِّْ]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun containsAny(text: String, vararg phrases: String): Boolean {
        return phrases.any { text.contains(normalize(it)) }
    }

    private fun openApp(packageName: String, appName: String) {
        try {
            val launchIntent = packageManager.getLaunchIntentForPackage(packageName)

            if (launchIntent == null) {
                speak("مش لاقية تطبيق $appName على الموبايل.")
                statusText.text = "التطبيق غير موجود: $appName"
                return
            }

            speak("حاضر، بفتح $appName.")
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(launchIntent)

        } catch (e: Exception) {
            statusText.text = "تعذر فتح $appName: ${e.message}"
            speak("مش قادرة أفتح التطبيق.")
        }
    }

    private fun openCamera() {
        try {
            val intent = Intent("android.media.action.IMAGE_CAPTURE")
            if (intent.resolveActivity(packageManager) != null) {
                speak("حاضر، بفتح الكاميرا.")
                startActivity(intent)
            } else {
                speak("الكاميرا مش متاحة.")
            }
        } catch (e: Exception) {
            speak("تعذر فتح الكاميرا.")
        }
    }

    private fun openSettings() {
        try {
            speak("حاضر، بفتح الإعدادات.")
            startActivity(Intent(Settings.ACTION_SETTINGS))
        } catch (e: Exception) {
            speak("تعذر فتح الإعدادات.")
        }
    }

    private fun goHome() {
        speak("حاضر.")
        val intent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        startActivity(intent)
    }

    private fun goBack() {
        speak("حاضر.")
        onBackPressedDispatcher.onBackPressed()
    }

    private fun stopAssistant() {
        assistantRunning = false
        VoskWakeWord.stopListening()
        handler.removeCallbacksAndMessages(null)
        statusText.text = "نوفا توقفت. اضغط تشغيل نوفا للبدء."
    }

    private fun showResult(success: Boolean, message: String) {
        statusText.text = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    private fun speak(text: String) {
        if (voiceReady) {
            voice?.speak(
                text,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "nova_reply"
            )
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = voice?.setLanguage(Locale("ar", "EG"))

            voiceReady =
                result != TextToSpeech.LANG_MISSING_DATA &&
                result != TextToSpeech.LANG_NOT_SUPPORTED

            voice?.setSpeechRate(0.9f)
            voice?.setPitch(1.05f)

            if (!voiceReady) {
                statusText.text = "الصوت العربي غير متاح على الجهاز."
            }
        }
    }

    override fun onDestroy() {
        assistantRunning = false
        handler.removeCallbacksAndMessages(null)
        VoskWakeWord.stopListening()

        voice?.stop()
        voice?.shutdown()
        voice = null

        super.onDestroy()
    }
}
