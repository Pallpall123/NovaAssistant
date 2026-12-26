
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
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    @Volatile private var model: Model? = null
    private val listening = AtomicBoolean(false)
    private val stopRequested = AtomicBoolean(false)

    private fun deliver(
        callback: (Boolean, String) -> Unit,
        success: Boolean,
        message: String
    ) {
        handler.post { callback(success, message) }
    }

    fun isReady(): Boolean = model != null

    fun importModel(
        context: Context,
        uri: Uri,
        callback: (Boolean, String) -> Unit
    ) {
        val app = context.applicationContext

        executor.execute {
            try {
                val source = DocumentFile.fromTreeUri(app, uri)
                    ?: throw Exception("تعذر قراءة المجلد")

                val target = File(app.filesDir, "vosk-model-ar-mgb2-0.4")

                model?.close()
                model = null

                if (target.exists()) target.deleteRecursively()
                target.mkdirs()

                fun copyTree(folder: DocumentFile, destination: File) {
                    destination.mkdirs()

                    for (item in folder.listFiles()) {
                        val name = item.name ?: continue
                        val output = File(destination, name)

                        if (item.isDirectory) {
                            copyTree(item, output)
                        } else {
                            app.contentResolver.openInputStream(item.uri)?.use { input ->
                                output.outputStream().use { out ->
                                    input.copyTo(out)
                                }
                            } ?: throw Exception("تعذر نسخ $name")
                        }
                    }
                }

                copyTree(source, target)

                if (
                    !File(target, "am").exists() ||
                    !File(target, "conf").exists() ||
                    !File(target, "graph").exists()
                ) {
                    throw Exception("اختار مجلد النموذج العربي نفسه")
                }

                model = Model(target.absolutePath)

                deliver(callback, true, "تم تحميل نموذج Vosk العربي بنجاح")

            } catch (e: Exception) {
                deliver(
                    callback,
                    false,
                    "فشل تحميل النموذج: ${e.message}"
                )
            }
        }
    }

    fun loadSavedModel(
        context: Context,
        callback: (Boolean, String) -> Unit
    ) {
        if (model != null) {
            deliver(callback, true, "النموذج جاهز")
            return
        }

        val app = context.applicationContext

        executor.execute {
            try {
                val folder = File(
                    app.filesDir,
                    "vosk-model-ar-mgb2-0.4"
                )

                if (
                    !File(folder, "am").exists() ||
                    !File(folder, "conf").exists() ||
                    !File(folder, "graph").exists()
                ) {
                    throw Exception("استورد نموذج التعرف العربي أولاً")
                }

                model = Model(folder.absolutePath)

                deliver(callback, true, "تم تجهيز نموذج التعرف العربي")

            } catch (e: Exception) {
                deliver(
                    callback,
                    false,
                    "تعذر تجهيز النموذج: ${e.message}"
                )
            }
        }
    }

    fun listenForCommand(
        context: Context,
        durationMs: Long = 6500L,
        callback: (Boolean, String) -> Unit
    ) {
        if (!listening.compareAndSet(false, true)) {
            deliver(callback, false, "الاستماع يعمل بالفعل")
            return
        }

        if (
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            listening.set(false)
            deliver(callback, false, "إذن الميكروفون غير متاح")
            return
        }

        stopRequested.set(false)

        val app = context.applicationContext

        executor.execute {
            var audio: AudioRecord? = null
            var recognizer: Recognizer? = null

            try {
                val currentModel = model
                    ?: throw Exception("نموذج Vosk غير جاهز")

                val minimum = AudioRecord.getMinBufferSize(
                    RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )

                if (minimum <= 0) {
                    throw Exception("الميكروفون غير متاح")
                }

                audio = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minimum, 8192)
                )

                if (audio.state != AudioRecord.STATE_INITIALIZED) {
                    throw Exception("تعذر تشغيل الميكروفون")
                }

                recognizer = Recognizer(currentModel, RATE.toFloat())

                audio.startRecording()

                val buffer = ShortArray(2048)
                val recognizedParts = mutableListOf<String>()
                val startTime = System.currentTimeMillis()

                while (
                    !stopRequested.get() &&
                    System.currentTimeMillis() - startTime < durationMs
                ) {
                    val count = audio.read(buffer, 0, buffer.size)

                    if (count > 0) {
                        if (recognizer.acceptWaveForm(buffer, count)) {
                            val part = JSONObject(recognizer.result)
                                .optString("text", "")

                            if (part.isNotBlank()) {
                                recognizedParts.add(part)
                            }
                        }
                    } else if (count < 0) {
                        throw Exception("حدث خطأ أثناء قراءة الصوت")
                    }
                }

                val lastPart = JSONObject(recognizer.finalResult)
                    .optString("text", "")

                if (lastPart.isNotBlank()) {
                    recognizedParts.add(lastPart)
                }

                val finalText = recognizedParts.joinToString(" ").trim()

                if (finalText.isBlank()) {
                    deliver(callback, false, "لم أسمع أمراً واضحاً")
                } else {
                    deliver(callback, true, finalText)
                }

            } catch (e: Exception) {
                deliver(
                    callback,
                    false,
                    "خطأ في التعرف على الكلام: ${e.message}"
                )
            } finally {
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

                listening.set(false)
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
