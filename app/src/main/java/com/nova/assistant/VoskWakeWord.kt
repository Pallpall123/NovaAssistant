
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
    private const val MODEL_FOLDER = "vosk-model-ar-mgb2-0.4"

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    @Volatile
    private var model: Model? = null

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

    private fun validModel(folder: File): Boolean {
        val am = File(folder, "am")
        val conf = File(folder, "conf")
        val graph = File(folder, "graph")

        return am.isDirectory &&
            conf.isDirectory &&
            graph.isDirectory &&
            am.listFiles()?.isNotEmpty() == true &&
            conf.listFiles()?.isNotEmpty() == true &&
            graph.listFiles()?.isNotEmpty() == true
    }

    private fun findModelRoot(folder: File, depth: Int = 0): File? {
        if (validModel(folder)) return folder
        if (depth >= 3) return null

        val children = folder.listFiles() ?: return null

        for (child in children) {
            if (child.isDirectory) {
                val found = findModelRoot(child, depth + 1)
                if (found != null) return found
            }
        }

        return null
    }

    private fun copyTree(source: DocumentFile, destination: File) {
        if (!source.isDirectory) {
            throw Exception("المصدر المختار ليس مجلداً")
        }

        if (!destination.exists() && !destination.mkdirs()) {
            throw Exception("تعذر إنشاء مجلد النسخ")
        }

        val items = source.listFiles()

        if (items.isEmpty()) {
            throw Exception("المجلد المختار فارغ أو لا يمكن قراءته")
        }

        for (item in items) {
            val name = item.name
                ?: throw Exception("يوجد ملف بدون اسم")

            val output = File(destination, name)

            if (item.isDirectory) {
                copyTree(item, output)
            } else {
                val input = sourceContext
                    ?.contentResolver
                    ?.openInputStream(item.uri)
                    ?: throw Exception("تعذر قراءة الملف: $name")

                input.use {
                    output.outputStream().use { out ->
                        it.copyTo(out)
                    }
                }
            }
        }
    }

    @Volatile
    private var sourceContext: Context? = null

    fun importModel(
        context: Context,
        uri: Uri,
        callback: (Boolean, String) -> Unit
    ) {
        val app = context.applicationContext

        executor.execute {
            var newModel: Model? = null

            try {
                sourceContext = app

                val source = DocumentFile.fromTreeUri(app, uri)
                    ?: throw Exception("تعذر فتح المجلد المختار")

                if (!source.isDirectory) {
                    throw Exception("المصدر المختار ليس مجلداً")
                }

                val temp = File(app.filesDir, "${MODEL_FOLDER}_temp")
                val target = File(app.filesDir, MODEL_FOLDER)
                val backup = File(app.filesDir, "${MODEL_FOLDER}_backup")

                temp.deleteRecursively()
                temp.mkdirs()

                copyTree(source, temp)

                val modelRoot = findModelRoot(temp)
                    ?: throw Exception(
                        "لم أجد مجلدات am وconf وgraph داخل الاختيار. " +
                        "المجلدات الموجودة: " +
                        (temp.listFiles()?.joinToString { it.name } ?: "لا يوجد")
                    )

                val readyFolder = File(temp, "ready")
                if (!modelRoot.copyRecursively(readyFolder, overwrite = true)) {
                    throw Exception("تعذر تجهيز ملفات النموذج")
                }

                if (!validModel(readyFolder)) {
                    throw Exception("ملفات النموذج غير مكتملة")
                }

                newModel = Model(readyFolder.absolutePath)

                model?.close()
                model = null

                backup.deleteRecursively()

                if (target.exists() && !target.renameTo(backup)) {
                    throw Exception("تعذر حفظ النسخة القديمة")
                }

                if (!readyFolder.renameTo(target)) {
                    backup.renameTo(target)
                    throw Exception("تعذر تثبيت النموذج الجديد")
                }

                newModel.close()
                newModel = Model(target.absolutePath)
                model = newModel
                newModel = null

                backup.deleteRecursively()
                temp.deleteRecursively()

                deliver(callback, true, "تم تحميل نموذج Vosk العربي بنجاح")

            } catch (e: Exception) {
                try {
                    newModel?.close()
                } catch (_: Exception) {
                }

                val target = File(app.filesDir, MODEL_FOLDER)
                val backup = File(app.filesDir, "${MODEL_FOLDER}_backup")

                if (!target.exists() && backup.exists()) {
                    backup.renameTo(target)
                }

                deliver(
                    callback,
                    false,
                    "فشل تحميل النموذج: ${e.message ?: "خطأ غير معروف"}"
                )
            } finally {
                sourceContext = null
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
                val folder = File(app.filesDir, MODEL_FOLDER)

                if (!validModel(folder)) {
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

        executor.execute {
            var audio: AudioRecord? = null
            var recognizer: Recognizer? = null
            var resultSuccess = false
            var resultMessage = ""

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

                if (!stopRequested.get()) {
                    val lastPart = JSONObject(recognizer.finalResult)
                        .optString("text", "")

                    if (lastPart.isNotBlank()) {
                        recognizedParts.add(lastPart)
                    }
                }

                val finalText = recognizedParts.joinToString(" ").trim()

                if (finalText.isBlank()) {
                    resultMessage = "لم أسمع أمراً واضحاً"
                } else {
                    resultSuccess = true
                    resultMessage = finalText
                }

            } catch (e: Exception) {
                resultMessage = "خطأ في التعرف على الكلام: ${e.message}"
            } finally {
                try {
                    if (audio?.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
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

                if (stopRequested.get()) {
                    resultSuccess = false
                    resultMessage = "تم إيقاف الاستماع"
                }

                deliver(callback, resultSuccess, resultMessage)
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
