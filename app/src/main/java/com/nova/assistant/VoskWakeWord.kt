
package com.nova.assistant

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object VoskWakeWord {

    private const val RATE = 16000
    private const val TEST_DURATION = 10000L

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    @Volatile private var model: Model? = null
    @Volatile private var recording = false

    private val stopRequested = AtomicBoolean(false)

    private fun sendResult(
        callback: (Boolean, String) -> Unit,
        success: Boolean,
        message: String
    ) {
        handler.post {
            callback(success, message)
        }
    }

    fun importModel(
        context: Context,
        uri: Uri,
        callback: (Boolean, String) -> Unit
    ) {
        val app = context.applicationContext

        executor.execute {
            try {
                val source = DocumentFile.fromTreeUri(app, uri)
                    ?: throw Exception("تعذر قراءة مجلد النموذج")

                val target = File(
                    app.filesDir,
                    "vosk-model-ar-mgb2-0.4"
                )

                model?.close()
                model = null

                if (target.exists()) {
                    target.deleteRecursively()
                }

                target.mkdirs()

                fun copyTree(
                    sourceDir: DocumentFile,
                    destination: File
                ) {
                    destination.mkdirs()

                    for (item in sourceDir.listFiles()) {
                        val name = item.name ?: continue
                        val output = File(destination, name)

                        if (item.isDirectory) {
                            copyTree(item, output)
                        } else {
                            app.contentResolver
                                .openInputStream(item.uri)?.use { input ->
                                    output.outputStream().use { out ->
                                        input.copyTo(out)
                                    }
                                } ?: throw Exception(
                                "تعذر نسخ الملف: $name"
                            )
                        }
                    }
                }

                copyTree(source, target)

                if (
                    !File(target, "am").exists() ||
                    !File(target, "conf").exists() ||
                    !File(target, "graph").exists()
                ) {
                    throw Exception(
                        "اختار مجلد النموذج العربي نفسه"
                    )
                }

                model = Model(target.absolutePath)

                sendResult(
                    callback,
                    true,
                    "تم تحميل نموذج Vosk العربي بنجاح"
                )

            } catch (e: Exception) {
                sendResult(
                    callback,
                    false,
                    "فشل تحميل النموذج: ${e.message}"
                )
            }
        }
    }

    fun isReady(): Boolean {
        return model != null
    }

    private fun normalizeArabic(text: String): String {
        return text
            .lowercase()
            .replace("أ", "ا")
            .replace("إ", "ا")
            .replace("آ", "ا")
            .replace("ٱ", "ا")
            .replace("ى", "ي")
            .replace("ة", "ه")
            .replace("ؤ", "و")
            .replace("ئ", "ي")
            .replace(Regex("[ًٌٍَُِّْـ]"), "")
            .replace(Regex("[^ء-ي ]"), " ")
            .trim()
            .replace(Regex("\\s+"), " ")
    }

    private fun containsWakeWord(text: String): Boolean {
        val normalized = normalizeArabic(text)

        val acceptedWords = listOf(
            "ريلمي",
            "ريلمى",
            "ريلمي"
        )

        return acceptedWords.any { word ->
            normalized.split(" ").any { it == word }
        }
    }

    fun recognizeTest(
        context: Context,
        callback: (Boolean, String) -> Unit
    ) {
        if (recording) {
            sendResult(
                callback,
                false,
                "الاستماع يعمل بالفعل"
            )
            return
        }

        if (
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            sendResult(
                callback,
                false,
                "اسمح لنوفا باستخدام الميكروفون أولًا"
            )
            return
        }

        executor.execute {
            var audio: AudioRecord? = null
            var recognizer: Recognizer? = null

            try {
                val currentModel = model
                    ?: throw Exception("استورد نموذج Vosk أولًا")

                val minimumBuffer = AudioRecord.getMinBufferSize(
                    RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )

                if (minimumBuffer <= 0) {
                    throw Exception("الميكروفون غير متاح")
                }

                audio = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minimumBuffer * 2, 8192)
                )

                if (
                    audio.state != AudioRecord.STATE_INITIALIZED
                ) {
                    throw Exception("تعذر تشغيل الميكروفون")
                }

                recognizer = Recognizer(
                    currentModel,
                    RATE.toFloat()
                )

                recording = true
                stopRequested.set(false)

                audio.startRecording()

                sendResult(
                    callback,
                    true,
                    "اتكلم دلوقتي... قول ريلمي بوضوح"
                )

                val buffer = ShortArray(2048)
                val recognizedParts = mutableListOf<String>()

                val startTime = System.currentTimeMillis()

                while (
                    !stopRequested.get() &&
                    System.currentTimeMillis() - startTime < TEST_DURATION
                ) {
                    val count = audio.read(
                        buffer,
                        0,
                        buffer.size
                    )

                    if (count > 0) {
                        val finished = recognizer.acceptWaveForm(
                            buffer,
                            count
                        )

                        if (finished) {
                            val json = JSONObject(
                                recognizer.result
                            )

                            val text = json.optString("text", "")

                            if (text.isNotBlank()) {
                                recognizedParts.add(text)

                                sendResult(
                                    callback,
                                    true,
                                    "سمعت: $text"
                                )
                            }
                        } else {
                            val partial = JSONObject(
                                recognizer.partialResult
                            ).optString("partial", "")

                            if (partial.isNotBlank()) {
                                sendResult(
                                    callback,
                                    true,
                                    "بسمعك: $partial"
                                )
                            }
                        }

                    } else if (count < 0) {
                        throw Exception(
                            "حدث خطأ أثناء قراءة الميكروفون"
                        )
                    }
                }

                val finalText = JSONObject(
                    recognizer.finalResult
                ).optString("text", "")

                if (finalText.isNotBlank()) {
                    recognizedParts.add(finalText)
                }

                val fullText = recognizedParts
                    .distinct()
                    .joinToString(" ")
                    .trim()

                if (fullText.isBlank()) {
                    sendResult(
                        callback,
                        false,
                        "لم أتعرف على كلام واضح. حاول مرة أخرى."
                    )

                } else if (containsWakeWord(fullText)) {
                    sendResult(
                        callback,
                        true,
                        "تم التعرف على كلمة ريلمي بنجاح.\nالنص: $fullText"
                    )

                } else {
                    sendResult(
                        callback,
                        true,
                        "تم التعرف على كلامك، لكن كلمة ريلمي لم تظهر.\nالنص: $fullText"
                    )
                }

            } catch (e: Exception) {
                sendResult(
                    callback,
                    false,
                    "خطأ أثناء التعرف: ${e.message}"
                )

            } finally {
                recording = false

                try {
                    if (
                        audio?.recordingState ==
                        AudioRecord.RECORDSTATE_RECORDING
                    ) {
                        audio.stop()
                    }
                } catch (_: Exception) {
                }

                try {
                    audio?.release()
                } catch (_: Exception) {
                }

                try {
                    recognizer?.close()
                } catch (_: Exception) {
                }
            }
        }
    }

    fun stopListening() {
        stopRequested.set(true)
    }

    fun close() {
        stopListening()

        executor.execute {
            try {
                model?.close()
            } catch (_: Exception) {
            }

            model = null
        }
    }
}
