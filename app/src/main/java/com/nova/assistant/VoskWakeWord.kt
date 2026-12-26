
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
    @Volatile private var recording = false
    private val stop = AtomicBoolean(false)

    private fun result(cb: (Boolean, String) -> Unit, ok: Boolean, msg: String) {
        handler.post { cb(ok, msg) }
    }

    fun importModel(context: Context, uri: Uri, callback: (Boolean, String) -> Unit) {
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

                fun copy(sourceDir: DocumentFile, dest: File) {
                    dest.mkdirs()
                    for (item in sourceDir.listFiles()) {
                        val name = item.name ?: continue
                        val output = File(dest, name)
                        if (item.isDirectory) {
                            copy(item, output)
                        } else {
                            app.contentResolver.openInputStream(item.uri)?.use { input ->
                                output.outputStream().use { out -> input.copyTo(out) }
                            } ?: throw Exception("تعذر نسخ $name")
                        }
                    }
                }

                copy(source, target)

                if (!File(target, "am").exists() ||
                    !File(target, "conf").exists() ||
                    !File(target, "graph").exists()
                ) throw Exception("اختار مجلد النموذج العربي نفسه")

                model = Model(target.absolutePath)
                result(callback, true, "تم تحميل نموذج Vosk العربي بنجاح")
            } catch (e: Exception) {
                result(callback, false, "فشل التحميل: ${e.message}")
            }
        }
    }

    fun isReady() = model != null

    fun recognizeTest(context: Context, callback: (Boolean, String) -> Unit) {
        if (recording) {
            result(callback, false, "الاستماع يعمل بالفعل")
            return
        }

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            result(callback, false, "اسمح باستخدام الميكروفون أولًا")
            return
        }

        executor.execute {
            var audio: AudioRecord? = null
            var recognizer: Recognizer? = null
            try {
                val currentModel = model ?: throw Exception("حمّل نموذج Vosk أولًا")
                val minimum = AudioRecord.getMinBufferSize(
                    RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                if (minimum <= 0) throw Exception("الميكروفون غير متاح")

                audio = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minimum, 4096)
                )
                if (audio.state != AudioRecord.STATE_INITIALIZED) {
                    throw Exception("تعذر تشغيل الميكروفون")
                }

                recognizer = Recognizer(currentModel, RATE.toFloat())
                recording = true
                stop.set(false)
                audio.startRecording()
                result(callback, true, "اتكلم دلوقتي وقول ريلمي")

                val buffer = ShortArray(2048)
                val words = mutableListOf<String>()
                val start = System.currentTimeMillis()

                while (!stop.get() && System.currentTimeMillis() - start < 7000L) {
                    val count = audio.read(buffer, 0, buffer.size)
                    if (count > 0) {
                        if (recognizer.acceptWaveForm(buffer, count)) {
                            val text = JSONObject(recognizer.result).optString("text", "")
                            if (text.isNotBlank()) words.add(text)
                        } else {
                            val partial = JSONObject(recognizer.partialResult)
                                .optString("partial", "")
                            if (partial.isNotBlank()) result(callback, true, "سمعت: $partial")
                        }
                    } else if (count < 0) {
                        throw Exception("خطأ في قراءة الميكروفون")
                    }
                }

                val last = JSONObject(recognizer.finalResult).optString("text", "")
                if (last.isNotBlank()) words.add(last)

                val text = words.joinToString(" ").trim()
                val normalized = text.replace("أ", "ا")
                    .replace("إ", "ا").replace("آ", "ا")
                    .replace("ى", "ي").replace("ة", "ه")
                    .replace(" ", "")

                if (normalized.contains("ريلمي") || normalized.contains("ريلمى")) {
                    result(callback, true, "تم التعرف على كلمة ريلمي بنجاح. النص: $text")
                } else if (text.isNotBlank()) {
                    result(callback, true, "تم التعرف على كلامك، لكن كلمة ريلمي لم تظهر. النص: $text")
                } else {
                    result(callback, false, "لم أتعرف على كلام واضح")
                }
            } catch (e: Exception) {
                result(callback, false, "خطأ أثناء التعرف: ${e.message}")
            } finally {
                recording = false
                try {
                    if (audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) audio.stop()
                } catch (_: Exception) {}
                audio?.release()
                try { recognizer?.close() } catch (_: Exception) {}
            }
        }
    }

    fun stopListening() {
        stop.set(true)
    }

    fun close() {
        stopListening()
        executor.execute {
            try { model?.close() } catch (_: Exception) {}
            model = null
        }
    }
}
