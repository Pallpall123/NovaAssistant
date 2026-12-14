
package com.nova.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView

    private val modelPicker =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                statusText.text = "جاري تجهيز نموذج بصمة الصوت..."
                VoicePrint.initializeFromUri(this, uri) { success, message ->
                    statusText.text = message
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                registerMyVoice()
            } else {
                statusText.text = "لازم تسمح لنوفا باستخدام الميكروفون."
            }
        }

    private val speechLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) {
                val words = result.data
                    ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                    ?.firstOrNull()

                statusText.text = words ?: "لم أستطع فهم الكلام."
            } else {
                statusText.text = "لم يتم التقاط صوت."
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(32, 40, 32, 40)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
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
            setPadding(8, 30, 8, 30)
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
                checkMicrophonePermission()
            }
        }

        val speakButton = Button(this).apply {
            text = "تشغيل نوفا"
            setOnClickListener {
                startSpeechRecognition()
            }
        }

        layout.addView(title)
        layout.addView(statusText)
        layout.addView(
            chooseModelButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        layout.addView(
            registerButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        layout.addView(
            speakButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        setContentView(layout)
    }

    private fun checkMicrophonePermission() {
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            registerMyVoice()
        } else {
            permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun registerMyVoice() {
        statusText.text = "اتكلم دلوقتي لمدة 5 ثواني لتسجيل بصمتك..."

        VoicePrint.registerOwner(this) { success, message ->
            statusText.text = message
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun startSpeechRecognition() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "اتكلم يا صاحبي...")
        }

        try {
            speechLauncher.launch(intent)
        } catch (e: Exception) {
            statusText.text = "خدمة التعرف على الصوت غير متاحة."
        }
    }
}
