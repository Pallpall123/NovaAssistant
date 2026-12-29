
package com.nova.assistant

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.core.app.NotificationCompat
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class NovaBackgroundService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_START = "com.nova.assistant.START_BACKGROUND"
        const val ACTION_STOP = "com.nova.assistant.STOP_BACKGROUND"

        private const val CHANNEL_ID = "nova_background"
        private const val NOTIFICATION_ID = 7301
    }

    private val handler = Handler(Looper.getMainLooper())
    private val active = AtomicBoolean(false)

    private var tts: TextToSpeech? = null

    @Volatile
    private var ttsReady = false

    private var voiceModelReady = false
    private var recognitionModelReady = false
    private var startupMessageSent = false

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(this, this)
        createNotificationChannel()
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int
    ): Int {

        if (intent?.action == ACTION_STOP) {
            stopNova()
            return START_NOT_STICKY
        }

        if (active.compareAndSet(false, true)) {
            try {
                val notification = buildNotification()

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }

                loadModels()

            } catch (e: Exception) {
                stopNova()
            }
        }

        return START_NOT_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "تشغيل نوفا في الخلفية",
                NotificationManager.IMPORTANCE_LOW
            )

            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java)

        val pending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("نوفا شغالة في الخلفية")
            .setContentText("مستنية كلمة: سامعني")
            .setContentIntent(pending)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun loadModels() {
        if (!active.get()) return

        VoicePrint.loadSavedModel(this) { success, message ->

            if (!active.get()) return@loadSavedModel

            if (!success) {
                say("مش قادرة أحمل نموذج بصمة الصوت. افتح نوفا واختار النموذج من جديد.")
                stopNova()
                return@loadSavedModel
            }

            voiceModelReady = true
            loadRecognitionModel()
        }
    }

    private fun loadRecognitionModel() {
        if (!active.get()) return

        VoskWakeWord.loadSavedModel(this) { success, message ->

            if (!active.get()) return@loadSavedModel

            if (!success) {
                say("مش قادرة أجهز نموذج التعرف على الكلام.")
                stopNova()
                return@loadSavedModel
            }

            recognitionModelReady = true

            if (voiceModelReady && recognitionModelReady) {
                announceReady()
                listenForWakeWord()
            }
        }
    }

    private fun announceReady() {
        if (!active.get() || startupMessageSent) return

        startupMessageSent = true
        say("نوفا شغالة. قولي سامعني لما تحتاجني.")
    }

    private fun listenForWakeWord() {
        if (!active.get() || !recognitionModelReady) return

        VoskWakeWord.listenForCommand(
            this,
            6500L
        ) { success, text ->

            if (!active.get()) return@listenForCommand

            if (success && normalize(text).contains("سامعني")) {
                verifyOwnerThenCommand()
            } else {
                handler.postDelayed({
                    listenForWakeWord()
                }, 250)
            }
        }
    }

    // طلب عينة صوت واضحة بعد كلمة التنبيه
    private fun verifyOwnerThenCommand() {
        if (!active.get()) return

        sayThen("قول جملة قصيرة بصوتك عشان أتأكد إن ده أنت.") {

            handler.postDelayed({
                if (!active.get()) return@postDelayed

                VoicePrint.verifyOwner(this) { matched, message ->

                    if (!active.get()) return@verifyOwner

                    if (matched) {
                        sayThen("أيوه، اتفضل قول أمرك.") {
                            handler.postDelayed({
                                listenForCommand()
                            }, 350)
                        }
                    } else {
                        say("الصوت مش مطابق.")

                        handler.postDelayed({
                            listenForWakeWord()
                        }, 1600)
                    }
                }
            }, 350)
        }
    }

    private fun listenForCommand() {
        if (!active.get()) return

        VoskWakeWord.listenForCommand(
            this,
            6500L
        ) { success, text ->

            if (!active.get()) return@listenForCommand

            if (success && text.isNotBlank()) {
                executeCommand(text)
            } else {
                say("مسمعتش الأمر. ناديني بسامعني تاني.")
            }

            handler.postDelayed({
                listenForWakeWord()
            }, 1800)
        }
    }

    private fun executeCommand(raw: String) {
        val command = normalize(raw)

        when {

            has(command, "افتح واتساب", "شغل واتساب") ->
                openApp("com.whatsapp", "واتساب")

            has(command, "افتح الكاميرا", "شغل الكاميرا") ->
                openCamera()

            has(command, "افتح يوتيوب", "شغل يوتيوب") ->
                openApp("com.google.android.youtube", "يوتيوب")

            has(command, "افتح فيسبوك", "شغل فيسبوك") ->
                openApp("com.facebook.katana", "فيسبوك")

            has(command, "افتح كروم", "شغل كروم") ->
                openApp("com.android.chrome", "كروم")

            has(command, "ارجع", "رجوع", "الصفحه السابقه") -> {
                if (NovaAccessibilityService.goBack()) {
                    say("حاضر، رجعت.")
                } else {
                    say("خدمة التحكم مش مفعلة.")
                }
            }

            has(command, "الشاشه الرئيسيه", "الرئيسيه") -> {
                if (!NovaAccessibilityService.goHome()) {
                    val intent = Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                    launch(intent)
                }
            }

            command.startsWith("اضغط على ") ||
                command.startsWith("اضغط ") -> {

                val label = command
                    .removePrefix("اضغط على ")
                    .removePrefix("اضغط ")
                    .trim()

                if (NovaAccessibilityService.clickText(label)) {
                    say("حاضر، ضغطت على $label.")
                } else {
                    say("مش لاقية الزر ده، أو خدمة التحكم مش مفعلة.")
                }
            }

            command.startsWith("اكتب ") -> {
                val value = command.removePrefix("اكتب ").trim()

                if (NovaAccessibilityService.typeText(value)) {
                    say("كتبت الكلام.")
                } else {
                    say("مش لاقية خانة كتابة مفتوحة.")
                }
            }

            has(command, "انزل لتحت", "اسكرول لتحت", "مرر لتحت") -> {
                if (NovaAccessibilityService.scrollDown()) {
                    say("حاضر.")
                } else {
                    say("مش قادرة أحرك الصفحة.")
                }
            }

            has(command, "اطلع لفوق", "اسكرول لفوق", "مرر لفوق") -> {
                if (NovaAccessibilityService.scrollUp()) {
                    say("حاضر.")
                } else {
                    say("مش قادرة أحرك الصفحة.")
                }
            }

            has(command, "افتح الاعدادات", "افتح الضبط") -> {
                say("حاضر، بفتح الإعدادات.")
                launch(Intent(android.provider.Settings.ACTION_SETTINGS))
            }

            has(command, "اقفل نوفا", "ايقاف نوفا", "اسكتي") -> {
                say("حاضر، هوقف نفسي.")

                handler.postDelayed({
                    stopNova()
                }, 1000)

                return
            }

            else -> say("لسه مش بعرف الأمر ده. جرب اضغط على اسم زر، أو اكتب وبعدها الكلام.")
        }
    }

    private fun openApp(pkg: String, name: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)

        if (intent == null) {
            say("مش لاقية تطبيق $name.")
        } else {
            say("حاضر، بفتح $name.")
            launch(intent)
        }
    }

    private fun openCamera() {
        say("حاضر، بفتح الكاميرا.")
        launch(Intent("android.media.action.IMAGE_CAPTURE"))
    }

    private fun launch(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        try {
            startActivity(intent)
        } catch (_: Exception) {
            say("مش قادرة أفتح التطبيق.")
        }
    }

    private fun normalize(value: String): String {
        return value.lowercase(Locale("ar", "EG"))
            .replace("أ", "ا")
            .replace("إ", "ا")
            .replace("آ", "ا")
            .replace("ى", "ي")
            .replace("ة", "ه")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun has(text: String, vararg phrases: String): Boolean {
        return phrases.any {
            text.contains(normalize(it))
        }
    }

    private fun say(text: String) {
        if (ttsReady && active.get()) {
            tts?.speak(
                text,
                TextToSpeech.QUEUE_FLUSH,
                null,
                "nova_bg"
            )
        }
    }

    // انتظار انتهاء نطق نوفا قبل بدء التسجيل
    private fun sayThen(text: String, after: () -> Unit) {
        if (!ttsReady || !active.get()) {
            handler.post {
                if (active.get()) after()
            }
            return
        }

        val utteranceId = "nova_${System.nanoTime()}"

        tts?.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {

                override fun onStart(id: String?) = Unit

                override fun onDone(id: String?) {
                    if (id == utteranceId) {
                        handler.post {
                            if (active.get()) after()
                        }
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    if (id == utteranceId) {
                        handler.post {
                            if (active.get()) after()
                        }
                    }
                }

                override fun onError(id: String?, errorCode: Int) {
                    onError(id)
                }
            }
        )

        val result = tts?.speak(
            text,
            TextToSpeech.QUEUE_FLUSH,
            null,
            utteranceId
        ) ?: TextToSpeech.ERROR

        if (result == TextToSpeech.ERROR) {
            handler.postDelayed({
                if (active.get()) after()
            }, 2500)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {

            val result = tts?.setLanguage(Locale("ar", "EG"))

            ttsReady =
                result != TextToSpeech.LANG_MISSING_DATA &&
                result != TextToSpeech.LANG_NOT_SUPPORTED

            tts?.setSpeechRate(0.9f)
            tts?.setPitch(1.05f)

            if (
                ttsReady &&
                voiceModelReady &&
                recognitionModelReady
            ) {
                announceReady()
            }
        }
    }

    private fun stopNova() {
        active.set(false)

        VoskWakeWord.stopListening()
        handler.removeCallbacksAndMessages(null)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }

        stopSelf()
    }

    override fun onDestroy() {
        active.set(false)

        VoskWakeWord.stopListening()
        handler.removeCallbacksAndMessages(null)

        tts?.stop()
        tts?.shutdown()
        tts = null

        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
