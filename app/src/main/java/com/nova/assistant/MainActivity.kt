
package com.nova.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.graphics.Color
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private val backgroundColor = Color.rgb(13, 14, 18)
    private val red = Color.rgb(179, 39, 43)
    private val gold = Color.rgb(212, 175, 90)

    private lateinit var state: TextView
    private lateinit var hint: TextView
    private lateinit var voiceStatus: TextView

    private val microphoneRequest = 100
    private val speechRequest = 200
    private val modelRequest = 300

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.statusBarColor = backgroundColor
        window.navigationBarColor = backgroundColor
        window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(28, 48, 28, 28)
            setBackgroundColor(backgroundColor)
        }

        val title = TextView(this).apply {
            text = "نــوفــا"
            textSize = 36f
            setTextColor(gold)
            gravity = Gravity.CENTER
        }
        root.addView(title, matchWrap())

        val subtitle = TextView(this).apply {
            text = "مساعدك الشخصي الذكي"
            textSize = 17f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
        }
        root.addView(subtitle, matchWrap())

        val orb = TextView(this).apply {
            text = "🎙"
            textSize = 54f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(red)
        }

        val orbParams = LinearLayout.LayoutParams(190, 190)
        orbParams.gravity = Gravity.CENTER
        orbParams.topMargin = 55
        root.addView(orb, orbParams)

        state = TextView(this).apply {
            text = "نوفا جاهز"
            textSize = 21f
            setTextColor(gold)
            gravity = Gravity.CENTER
        }
        root.addView(state, matchWrap())

        hint = TextView(this).apply {
            text = "اضغط تشغيل نوفا وتحدث بالعربية"
            textSize = 14f
            setTextColor(Color.LTGRAY)
            gravity = Gravity.CENTER
        }
        root.addView(hint, matchWrap())

        voiceStatus = TextView(this).apply {
            text = "لم يتم اختيار نموذج البصمة بعد"
            textSize = 15f
            setTextColor(gold)
            gravity = Gravity.CENTER
        }

        val statusParams = matchWrap()
        statusParams.topMargin = 22
        root.addView(voiceStatus, statusParams)

        val chooseButton = Button(this).apply {
            text = "اختيار ملف بصمة الصوت"
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.DKGRAY)
            setOnClickListener {
                chooseModelFile()
            }
        }

        val chooseParams = matchWrap()
        chooseParams.topMargin = 20
        root.addView(chooseButton, chooseParams)

        val startButton = Button(this).apply {
            text = "تشغيل نوفا"
            setTextColor(Color.WHITE)
            setBackgroundColor(red)
            setOnClickListener {
                startNova()
            }
        }

        val startParams = matchWrap()
        startParams.topMargin = 12
        root.addView(startButton, startParams)

        setContentView(root)
    }

    private fun chooseModelFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }

        startActivityForResult(intent, modelRequest)
    }

    private fun processModel(uri: Uri) {
        voiceStatus.text = "جاري تجهيز نموذج البصمة..."
        voiceStatus.setTextColor(gold)

        VoicePrint.initializeFromUri(this, uri) { success, message ->
            voiceStatus.text = message
            voiceStatus.setTextColor(
                if (success) Color.GREEN else Color.RED
            )
        }
    }

    private fun startNova() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            state.text = "نوفا محتاج إذن الميكروفون"
            requestPermissions(
                arrayOf(Manifest.permission.RECORD_AUDIO),
                microphoneRequest
            )
        } else {
            startSpeechRecognition()
        }
    }

    private fun startSpeechRecognition() {
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar-EG")
                putExtra(
                    RecognizerIntent.EXTRA_PROMPT,
                    "اتفضل يا بودي، نوفا بتسمعك"
                )
            }

            state.text = "نوفا بيسمعك..."
            hint.text = "اتكلم دلوقتي"

            startActivityForResult(intent, speechRequest)

        } catch (e: Exception) {
            state.text = "تعذر تشغيل التعرف على الصوت"
            hint.text = "تأكد من وجود خدمة التعرف على الكلام"

            Toast.makeText(
                this,
                "خدمة التعرف على الصوت غير متاحة",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(
            requestCode, permissions, grantResults
        )

        if (requestCode == microphoneRequest) {
            if (grantResults.isNotEmpty() &&
                grantResults[0] == PackageManager.PERMISSION_GRANTED
            ) {
                startSpeechRecognition()
            } else {
                state.text = "الميكروفون غير مسموح"
                hint.text = "اسمح لنوفا باستخدام الميكروفون"
            }
        }
    }

    override fun onActivityResult(
        requestCode: Int,
        resultCode: Int,
        data: Intent?
    ) {
        super.onActivityResult(requestCode, resultCode, data)

        if (resultCode != RESULT_OK || data?.data == null) return

        if (requestCode == modelRequest) {
            processModel(data.data!!)
        }

        if (requestCode == speechRequest) {
            val results = data.getStringArrayListExtra(
                RecognizerIntent.EXTRA_RESULTS
            )

            val spokenText = results?.firstOrNull()

            if (!spokenText.isNullOrBlank()) {
                state.text = "سمعتك يا بودي"
                hint.text = spokenText
            } else {
                state.text = "معرفتش أسمع الكلام"
                hint.text = "حاول تتكلم مرة تانية"
            }
        }
    }

    private fun matchWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )
}
