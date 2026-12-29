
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
import androidx.core.app.NotificationCompat
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class NovaBackgroundService : Service() {

    companion object {
        const val ACTION_START = "com.nova.assistant.START_BACKGROUND"
        const val ACTION_STOP = "com.nova.assistant.STOP_BACKGROUND"
        const val ACTION_STATUS = "com.nova.assistant.STATUS"
        const val EXTRA_MESSAGE = "message"

        private const val CHANNEL_ID = "nova_background"
        private const val NOTIFICATION_ID = 7301
    }

    private val handler = Handler(Looper.getMainLooper())
    private val active = AtomicBoolean(false)

    private var voiceModelReady = false
    private var recognitionModelReady = false

    override fun onCreate() {
        super.onCreate()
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
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        buildNotification(),
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    )
                } else {
                    startForeground(NOTIFICATION_ID, buildNotification())
                }

                updateStatus("نوفا بدأت التشغيل وبتجهز النماذج...")
                loadModels()

            } catch (e: Exception) {
                updateStatus("خطأ أثناء تشغيل نوفا: ${e.message}")
                stopNova()
            }
        }

        return START_STICKY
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

    private fun buildNotification(
        message: String = "جاري تجهيز نوفا..."
    ): Notification {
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
            .setContentTitle("نوفا")
            .setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setContentIntent(pending)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun updateNotification(message: String) {
        try {
            getSystemService(NotificationManager::class.java)
                .notify(NOTIFICATION_ID, buildNotification(message))
        } catch (_: Exception) {
        }
    }

    private fun updateStatus(message: String) {
        updateNotification(message)

        val intent = Intent(ACTION_STATUS).apply {
            setPackage(packageName)
            putExtra(EXTRA_MESSAGE, message)
        }

        sendBroadcast(intent)
    }

    private fun loadModels() {
        if (!active.get()) return

        updateStatus("جاري تحميل نموذج بصمة الصوت...")

        VoicePrint.loadSavedModel(this) { success, message ->
            if (!active.get()) return@loadSavedModel

            if (!success) {
                updateStatus("تعذر تحميل نموذج بصمة الصوت: $message")
                stopNova()
                return@loadSavedModel
            }

            voiceModelReady = true
            loadRecognitionModel()
        }
    }

    private fun loadRecognitionModel() {
        if (!active.get()) return

        updateStatus("جاري تجهيز نموذج التعرف على الكلام...")

        VoskWakeWord.loadSavedModel(this) { success, message ->
            if (!active.get()) return@loadSavedModel

            if (!success) {
                updateStatus("تعذر تجهيز نموذج الكلام: $message")
                stopNova()
                return@loadSavedModel
            }

            recognitionModelReady = true

            if (voiceModelReady && recognitionModelReady) {
                updateStatus("نوفا جاهزة. مستنية كلمة: سامعني")

                handler.postDelayed({
                    listenForWakeWord()
                }, 500)
            }
        }
    }

    private fun listenForWakeWord() {
        if (!active.get() || !recognitionModelReady) return

        updateStatus("نوفا بتسمعك الآن. قول سامعني")

        VoskWakeWord.listenForCommand(
            context = this,
            durationMs = 60000L,
            onPartial = { partial ->
                if (active.get()) {
                    updateStatus("سمعت جزءًا من كلامك: $partial")
                }
            }
        ) { success, text ->

            if (!active.get()) return@listenForCommand

            if (success && text.isNotBlank()) {
                updateStatus("نوفا سمعت: $text")

                if (normalize(text).contains("سامعني")) {
                    updateStatus("سمعتك. قول الأمر دلوقتي.")

                    handler.postDelayed({
                        listenForCommand()
                    }, 500)
                } else {
                    handler.postDelayed({
                        listenForWakeWord()
                    }, 500)
                }
            } else {
                updateStatus(text)

                handler.postDelayed({
                    listenForWakeWord()
                }, 1000)
            }
        }
    }

    private fun listenForCommand() {
        if (!active.get()) return

        updateStatus("سامعك. قول الأمر الآن")

        VoskWakeWord.listenForCommand(
            context = this,
            durationMs = 15000L,
            onPartial = { partial ->
                if (active.get()) {
                    updateStatus("بسمع الأمر: $partial")
                }
            }
        ) { success, text ->

            if (!active.get()) return@listenForCommand

            if (success && text.isNotBlank()) {
                updateStatus("الأمر اللي سمعته: $text")
                executeCommand(text)
            } else {
                updateStatus(text)
            }

            handler.postDelayed({
                listenForWakeWord()
            }, 1000)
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
                    updateStatus("تم الرجوع للصفحة السابقة.")
                } else {
                    updateStatus("خدمة التحكم مش مفعلة.")
                }
            }

            has(command, "الشاشه الرئيسيه", "الرئيسيه") -> {
                if (NovaAccessibilityService.goHome()) {
                    updateStatus("تم الرجوع للشاشة الرئيسية.")
                } else {
                    val intent = Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)

                    launch(intent, "تم فتح الشاشة الرئيسية.")
                }
            }

            command.startsWith("اضغط على ") ||
                command.startsWith("اضغط ") -> {

                val label = command
                    .removePrefix("اضغط على ")
                    .removePrefix("اضغط ")
                    .trim()

                if (NovaAccessibilityService.clickText(label)) {
                    updateStatus("تم الضغط على: $label")
                } else {
                    updateStatus("مش لاقي الزر ده. تأكد إن خدمة التحكم مفعلة.")
                }
            }

            command.startsWith("اكتب ") -> {
                val value = command.removePrefix("اكتب ").trim()

                if (NovaAccessibilityService.typeText(value)) {
                    updateStatus("تم تنفيذ الكتابة: $value")
                } else {
                    updateStatus("مش لاقي خانة كتابة مفتوحة.")
                }
            }

            has(command, "انزل لتحت", "اسكرول لتحت", "مرر لتحت") -> {
                if (NovaAccessibilityService.scrollDown()) {
                    updateStatus("تم تحريك الصفحة لأسفل.")
                } else {
                    updateStatus("مش قادرة أحرك الصفحة.")
                }
            }

            has(command, "اطلع لفوق", "اسكرول لفوق", "مرر لفوق") -> {
                if (NovaAccessibilityService.scrollUp()) {
                    updateStatus("تم تحريك الصفحة لأعلى.")
                } else {
                    updateStatus("مش قادرة أحرك الصفحة.")
                }
            }

            has(command, "افتح الاعدادات", "افتح الضبط") -> {
                launch(
                    Intent(android.provider.Settings.ACTION_SETTINGS),
                    "تم فتح الإعدادات."
                )
            }

            has(command, "اقفل نوفا", "ايقاف نوفا", "اسكتي") -> {
                updateStatus("نوفا توقفت.")

                handler.postDelayed({
                    stopNova()
                }, 500)

                return
            }

            else -> updateStatus("الأمر اللي سمعته غير معروف: $raw")
        }
    }

    private fun openApp(pkg: String, name: String) {
        val intent = packageManager.getLaunchIntentForPackage(pkg)

        if (intent == null) {
            updateStatus("مش لاقي تطبيق $name على الموبايل.")
        } else {
            launch(intent, "تم فتح $name.")
        }
    }

    private fun openCamera() {
        launch(
            Intent("android.media.action.IMAGE_CAPTURE"),
            "تم فتح الكاميرا."
        )
    }

    private fun launch(intent: Intent, successMessage: String) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        try {
            startActivity(intent)
            updateStatus(successMessage)
        } catch (e: Exception) {
            updateStatus("تعذر تنفيذ الأمر: ${e.message}")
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

    private fun has(text: String, vararg phrases: String): Boolean {
        return phrases.any {
            text.contains(normalize(it))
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
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
