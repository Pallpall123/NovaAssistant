
package com.nova.assistant

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import kotlin.math.sqrt
import java.io.File
import java.util.Locale

object VoicePrint {

    private const val MODEL_NAME =
        "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"

    // مفاتيح البصمة القديمة كما هي
    private const val PREFS = "nova_voice_print"
    private const val EMBEDDING_KEY = "owner_embedding"

    private const val SAMPLE_RATE = 16000
    private const val RECORD_SECONDS = 5
    private const val MATCH_THRESHOLD = 0.65f

    @Volatile
    private var extractor: SpeakerEmbeddingExtractor? = null

    private val mainHandler = Handler(Looper.getMainLooper())

    private val extractorLock = Any()

    private fun report(
        callback: (Boolean, String) -> Unit,
        success: Boolean,
        message: String
    ) {
        mainHandler.post {
            callback(success, message)
        }
    }

    private fun createExtractor(modelFile: File): SpeakerEmbeddingExtractor {
        val config = SpeakerEmbeddingExtractorConfig(
            model = modelFile.absolutePath,
            numThreads = 2,
            debug = false,
            provider = "cpu"
        )

        return SpeakerEmbeddingExtractor(
            assetManager = null,
            config = config
        )
    }

    fun initializeFromUri(
        context: Context,
        uri: Uri,
        onResult: (Boolean, String) -> Unit
    ) {
        val app = context.applicationContext

        Thread {
            try {
                val modelFile = File(app.filesDir, MODEL_NAME)

                app.contentResolver.openInputStream(uri)?.use { input ->
                    modelFile.outputStream().use { output ->
                        input.copyTo(output)
                    }
                } ?: throw Exception("تعذر فتح ملف النموذج")

                if (!modelFile.exists() || modelFile.length() < 1_000_000) {
                    throw Exception("ملف النموذج غير مكتمل")
                }

                val newExtractor = createExtractor(modelFile)

                synchronized(extractorLock) {
                    extractor?.release()
                    extractor = newExtractor
                }

                report(
                    onResult,
                    true,
                    "تم تجهيز نموذج بصمة الصوت بنجاح"
                )

            } catch (e: Throwable) {
                report(
                    onResult,
                    false,
                    "فشل تجهيز النموذج: ${e.message ?: e.javaClass.simpleName}"
                )
            }
        }.start()
    }

    // تحميل النموذج المحفوظ تلقائياً
    fun loadSavedModel(
        context: Context,
        onResult: (Boolean, String) -> Unit
    ) {
        val app = context.applicationContext

        Thread {
            try {
                synchronized(extractorLock) {

                    if (extractor != null) {
                        report(
                            onResult,
                            true,
                            "نموذج بصمة الصوت جاهز"
                        )
                        return@synchronized
                    }

                    val modelFile = File(app.filesDir, MODEL_NAME)

                    if (!modelFile.exists() || modelFile.length() < 1_000_000) {
                        throw Exception(
                            "ملف نموذج بصمة الصوت غير موجود. اختاره من جديد."
                        )
                    }

                    extractor = createExtractor(modelFile)
                }

                report(
                    onResult,
                    true,
                    "تم تحميل نموذج بصمة الصوت المحفوظ"
                )

            } catch (e: Throwable) {
                report(
                    onResult,
                    false,
                    "تعذر تحميل نموذج البصمة: ${e.message}"
                )
            }
        }.start()
    }

    private fun recordEmbedding(): FloatArray {

        val currentExtractor = extractor
            ?: throw Exception("نموذج البصمة غير جاهز")

        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )

        if (minBuffer <= 0) {
            throw Exception("الميكروفون غير متاح")
        }

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            maxOf(minBuffer, SAMPLE_RATE * 2)
        )

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw Exception("تعذر تشغيل الميكروفون")
        }

        val stream = currentExtractor.createStream()

        try {
            val buffer = ShortArray(1600)

            recorder.startRecording()

            val startTime = System.currentTimeMillis()

            while (
                System.currentTimeMillis() - startTime <
                RECORD_SECONDS * 1000L
            ) {
                val count = recorder.read(
                    buffer,
                    0,
                    buffer.size
                )

                if (count > 0) {
                    val samples = FloatArray(count) {
                        buffer[it] / 32768.0f
                    }

                    stream.acceptWaveform(samples, SAMPLE_RATE)

                } else if (count < 0) {
                    throw Exception("حدث خطأ أثناء قراءة الميكروفون")
                }
            }

            stream.inputFinished()

            if (!currentExtractor.isReady(stream)) {
                throw Exception("العينة الصوتية غير كافية")
            }

            val embedding = currentExtractor.compute(stream)

            if (embedding.isEmpty()) {
                throw Exception("تعذر استخراج بصمة الصوت")
            }

            return embedding

        } finally {
            try {
                if (
                    recorder.recordingState ==
                    AudioRecord.RECORDSTATE_RECORDING
                ) {
                    recorder.stop()
                }
            } catch (_: Exception) {
            }

            recorder.release()
            stream.release()
        }
    }

    fun registerOwner(
        context: Context,
        onResult: (Boolean, String) -> Unit
    ) {
        val app = context.applicationContext

        Thread {
            try {
                val embedding = recordEmbedding()

                val saved = app.getSharedPreferences(
                    PREFS,
                    Context.MODE_PRIVATE
                ).edit()
                    .putString(
                        EMBEDDING_KEY,
                        embedding.joinToString(",")
                    )
                    .commit()

                if (!saved) {
                    throw Exception("تعذر حفظ البصمة")
                }

                report(
                    onResult,
                    true,
                    "تم تسجيل بصمتك وحفظها بنجاح"
                )

            } catch (e: Exception) {
                report(
                    onResult,
                    false,
                    "فشل تسجيل البصمة: ${e.message}"
                )
            }
        }.start()
    }

    fun verifyOwner(
        context: Context,
        onResult: (Boolean, String) -> Unit
    ) {
        val app = context.applicationContext

        Thread {
            try {
                val savedText = app.getSharedPreferences(
                    PREFS,
                    Context.MODE_PRIVATE
                ).getString(EMBEDDING_KEY, null)
                    ?: throw Exception("سجل بصمتك أولاً")

                val savedEmbedding = savedText
                    .split(",")
                    .map { it.toFloat() }
                    .toFloatArray()

                val liveEmbedding = recordEmbedding()

                if (savedEmbedding.size != liveEmbedding.size) {
                    throw Exception("حجم البصمة غير متطابق")
                }

                var dot = 0.0
                var normA = 0.0
                var normB = 0.0

                for (i in savedEmbedding.indices) {
                    val a = savedEmbedding[i].toDouble()
                    val b = liveEmbedding[i].toDouble()

                    dot += a * b
                    normA += a * a
                    normB += b * b
                }

                val denominator = sqrt(normA) * sqrt(normB)

                if (denominator == 0.0) {
                    throw Exception("تعذر تحليل العينة الصوتية")
                }

                val similarity = (dot / denominator).toFloat()
                val matched = similarity >= MATCH_THRESHOLD

                val message = String.format(
                    Locale.US,
                    "درجة تشابه الصوت: %.2f — %s",
                    similarity,
                    if (matched) "مطابقة مبدئية" else "الصوت غير مطابق"
                )

                report(onResult, matched, message)

            } catch (e: Exception) {
                report(
                    onResult,
                    false,
                    "فشل اختبار الصوت: ${e.message}"
                )
            }
        }.start()
    }

    fun hasOwnerVoice(context: Context): Boolean {
        return context.getSharedPreferences(
            PREFS,
            Context.MODE_PRIVATE
        ).contains(EMBEDDING_KEY)
    }
}
