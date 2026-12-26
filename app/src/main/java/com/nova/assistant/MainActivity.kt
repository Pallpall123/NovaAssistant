
package com.nova.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var statusText: TextView
    private var voice: TextToSpeech? = null
    private var voiceReady = false
    private var requestedAction = "none"

    private val modelPicker =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                statusText.text = "بجهز نموذج بصمة الصوت..."

                VoicePrint.initializeFromUri(this, uri) { success, message ->
                    showResult(success, message)
                    if (success) speak("تمام، جهزت نموذج بصمة الصوت.")
                }
            }
        }

    private val voskFolderPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
            if (uri != null) {
                statusText.text = "جاري استيراد نموذج Vosk العربي... العملية ممكن تاخد شوية."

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
                performVoiceAction(requestedAction)
            } else {
                statusText.text = "لازم تسمحلي أستخدم الميكروفون."
                speak("محتاجة إذن الميكروفون عشان أسمعك.")
            }
            requestedAction = "none"
        }

    private val speechLauncher =
        registerForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val words = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()

                if (!words.isNullOrBlank()) {
                    statusText.text = "إنت قلت: $words"
                    respondToUser(words)
                } else {
                    statusText.text = "مسمعتش كلام واضح."
                    speak("معلش، مسمعتش كويس. ممكن تقول تاني؟")
                }
            } else {
                statusText.text = "الاستماع انتهى."
                speak("أنا معاكي، لما تحب تتكلم اضغط تشغيل نوفا.")
            }
        }

    private val voskPermissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                testVosk()
            } else {
                statusText.text = "لازم تسمح لنوفا باستخدام الميكروفون."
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

        val chooseModelButton = Button(this).apply {
            text = "اختيار ملف بصمة الصوت"
            setOnClickListener {
                modelPicker.launch("*/*")
            }
        }

        val registerButton = Button(this).apply {
            text = "تسجيل بصمتي"
            setOnClickListener {
                requestVoiceAction("register")
            }
        }

        val verifyButton = Button(this).apply {
            text = "اختبار بصمتي الصوتية"
            setOnClickListener {
                requestVoiceAction("verify")
            }
        }

        val startButton = Button(this).apply {
            text = "تشغيل نوفا"
            setOnClickListener {
                requestVoiceAction("start")
            }
        }

        val chooseVoskButton = Button(this).apply {
            text = "استيراد نموذج التعرف العربي"
            setOnClickListener {
                voskFolderPicker.launch(null)
            }
        }

        val testVoskButton = Button(this).apply {
            text = "اختبار كلمة ريلمي"
            setOnClickListener {
                if (VoskWakeWord.isReady()) {
                    if (
                        ContextCompat.checkSelfPermission(
                            this@MainActivity,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                    ) {
                        testVosk()
                    } else {
                        voskPermissionLauncher.launch(
                            Manifest.permission.RECORD_AUDIO
                        )
                    }
                } else {
                    statusText.text = "استورد نموذج Vosk العربي الأول."
                    speak("استورد نموذج التعرف العربي الأول.")
                }
            }
        }

        layout.addView(title)
        layout.addView(statusText)

        listOf(
            chooseModelButton,
            registerButton,
            verifyButton,
            startButton,
            chooseVoskButton,
            testVoskButton
        ).forEach { button ->
            layout.addView(
                button,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = 7
                }
            )
        }

        setContentView(layout)
    }

    private fun testVosk() {
        statusText.text = "استعد... هسمعك لمدة 7 ثواني."

        VoskWakeWord.recognizeTest(this) { success, message ->
            statusText.text = message
            if (message.contains("تم التعرف على كلمة ريلمي")) {
                speak("أيوه، سمعت كلمة ريلمي.")
            }
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = voice?.setLanguage(Locale("ar", "EG"))

            voiceReady =
                result != TextToSpeech.LANG_MISSING_DATA &&
                result != TextToSpeech.LANG_NOT_SUPPORTED

            voice?.setSpeechRate(0.88f)
            voice?.setPitch(1.08f)

            if (voiceReady) {
                speak("أهلاً بيك، أنا نوفا.")
            } else {
                statusText.text = "الصوت العربي مش متاح في إعدادات الموبايل."
            }
        } else {
            statusText.text = "مش قادرة أشغل الصوت دلوقتي."
        }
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

    private fun requestVoiceAction(action: String) {
        if (
            action != "register" &&
            !VoicePrint.hasOwnerVoice(this)
        ) {
            statusText.text = "سجل بصمتك الصوتية الأول."
            speak("لازم تسجل بصمتك الأول.")
            return
        }

        if (
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            performVoiceAction(action)
        } else {
            requestedAction = action
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun performVoiceAction(action: String) {
        when (action) {
            "register" -> {
                statusText.text = "اتكلم لمدة خمس ثواني عشان أسجل بصمتك."
                speak("اتكلم دلوقتي لمدة خمس ثواني.")

                VoicePrint.registerOwner(this) { success, message ->
                    showResult(success, message)
                    speak(message)
                }
            }

            "verify" -> checkVoiceIdentity(false)

            "start" -> checkVoiceIdentity(true)
        }
    }

    private fun checkVoiceIdentity(startAfterMatch: Boolean) {
        statusText.text = "بتأكد إن ده صوتك... اتكلم لمدة خمس ثواني."
        speak("ثواني، بتأكد من صوتك.")

        VoicePrint.verifyOwner(this) { matched, message ->
            showResult(matched, message)

            if (matched && startAfterMatch) {
                speak("أهلاً بيك، اتفضل أنا سامعاك.")
                statusText.postDelayed({
                    startSpeechRecognition()
                }, 1200)
            } else if (!matched) {
                statusText.text = "$message\nمش هقدر أشغل نوفا."
                speak("آسفة، الصوت مش مطابق.")
            } else {
                speak(message)
            }
        }
    }

    private fun startSpeechRecognition() {
        statusText.text = "أنا سامعاك، اتكلم براحتك."

        val intent = Intent(
            RecognizerIntent.ACTION_RECOGNIZE_SPEECH
        ).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE,
                "ar-EG"
            )
            putExtra(
                RecognizerIntent.EXTRA_PROMPT,
                "اتكلم يا صاحبي..."
            )
        }

        try {
            speechLauncher.launch(intent)
        } catch (e: Exception) {
            statusText.text = "خدمة التعرف على الكلام مش متاحة."
            speak("مش قادرة أسمعك دلوقتي.")
        }
    }

    private fun respondToUser(words: String) {
        val text = words.lowercase(Locale("ar", "EG"))

        val reply = when {
            text.contains("السلام عليكم") ->
                "وعليكم السلام ورحمة الله، أهلاً بيك."

            text.contains("صباح الخير") ->
                "صباح الفل والياسمين."

            text.contains("مساء الخير") ->
                "مساء النور، نورتني."

            text.contains("اسمك") ->
                "أنا نوفا، مساعدتك الشخصية."

            text.contains("عاملة ايه") ||
            text.contains("عامله ايه") ||
            text.contains("عاملة إيه") ->
                "الحمد لله كويسة، إنت أخبارك إيه؟"

            text.contains("شكرا") ||
            text.contains("شكراً") ->
                "العفو، أنا تحت أمرك."

            text.contains("بحبك") ->
                "وأنا مبسوطة إني بساعدك."

            text.contains("اقفلي") ||
            text.contains("اسكتي") ->
                "حاضر، لما تحتاجني ناديني."

            else ->
                "سمعتك بتقول: $words. لسه بتعلم أفهم طلباتك، واحدة واحدة هنتطور سوا."
        }

        statusText.text = reply
        speak(reply)
    }

    private fun showResult(success: Boolean, message: String) {
        statusText.text = message
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }

    override fun onDestroy() {
        voice?.stop()
        voice?.shutdown()
        voice = null
        super.onDestroy()
    }
}
