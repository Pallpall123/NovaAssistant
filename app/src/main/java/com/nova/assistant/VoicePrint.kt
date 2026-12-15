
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
import java.io.File
import kotlin.math.sqrt

object VoicePrint {

    private const val MODEL_NAME =
        "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"

    private const val PREFS = "nova_voice_print"
    private const val EMBEDDING_KEY = "owner_embedding"
    private const val SAMPLE_RATE = 16000
    private const val RECORD_SECONDS = 5

    // قيمة تجريبية للاختبار وليست حدًا أمنيًا معتمدًا
    private const val MATCH_THRESHOLD = 0.65f

    var extractor: SpeakerEmbeddingExtractor? = null
        private set

    private val mainHandler = Handler(Looper.getMainLooper())

    fun initializeFromUri(
        context: Context,
        uri: Uri,
        onResult: (Boolean, String) -> Unit
    ) {
        val appContext = context.applicationContext

        Thread {
            try {
                val modelFile = File(appContext.filesDir, MODEL_NAME)

                appContext.contentResolver.openInputStream(uri)
                    ?.use { source ->
                        modelFile.outputStream().use { destination ->
                            source.copyTo(destination)
                        }
                    } ?: throw Exception("تعذر فتح ملف النموذج")

                if (!modelFile.exists() || modelFile.length() < 1_000_000) {
                    throw Exception("ملف النموذج غير مكتمل")
                }

                val newExtractor = SpeakerEmbeddingExtractor(
                    assetManager = null,
                    config = SpeakerEmbeddingExtractorConfig(
                        model = modelFile.absolutePath,
                        numThreads = 2,
                        debug = false,
                        provider = "cpu"
                    )
                )

                extractor = newExtractor

                mainHandler.post {
                    onResult(true, "تم تجهيز نموذج بصمة الصوت بنجاح")
                }

            } catch (e: Exception) {
                mainHandler.post {
                    onResult(false, "فشل تجهيز النموذج: ${e.message}")
                }
            }
        }.start()
    }

    private fun recordEmbedding(): FloatArray {
        val currentExtractor = extractor
            ?: throw Exception("اختار نموذج البصمة أولًا")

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
                val count = recorder.read(buffer, 0, buffer.size)

                if (count > 0) {
                    val samples = FloatArray(count) {
                        buffer[it] / 32768.0f
                    }

                    stream.acceptWaveform(
                        samples = samples,
                        sampleRate = SAMPLE_RATE
                    )
                }
            }

            recorder.stop()
            stream.inputFinished()

            if (!currentExtractor.isReady(stream)) {
                throw Exception("العينة الصوتية غير كافية")
            }

            return currentExtractor.compute(stream)

        } finally {
            try {
                recorder.stop()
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
        val appContext = context.applicationContext

        Thread {
            try {
                val embedding = recordEmbedding()

                val saved = appContext.getSharedPreferences(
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

                mainHandler.post {
                    onResult(true, "تم تسجيل بصمتك وحفظها بنجاح")
                }

            } catch (e: Exception) {
                mainHandler.post {
                    onResult(false, "فشل تسجيل البصمة: ${e.message}")
                }
            }
        }.start()
    }

    fun verifyOwner(
        context: Context,
        onResult: (Boolean, String) -> Unit
    ) {
        val appContext = context.applicationContext

        Thread {
            try {
                val savedText = appContext.getSharedPreferences(
                    PREFS,
                    Context.MODE_PRIVATE
                ).getString(EMBEDDING_KEY, null)
                    ?: throw Exception("سجل بصمتك أولًا")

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
                    java.util.Locale.US,
                    "درجة تشابه الصوت: %.2f — %s",
                    similarity,
                    if (matched) "مطابقة مبدئية" else "الصوت غير مطابق"
                )

                mainHandler.post {
                    onResult(matched, message)
                }

            } catch (e: Exception) {
                mainHandler.post {
                    onResult(false, "فشل اختبار الصوت: ${e.message}")
                }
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
