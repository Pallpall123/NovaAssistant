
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
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingManager
import java.io.File

object VoicePrint {

    private const val MODEL_NAME =
        "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"

    private const val PREFS = "nova_voice_print"
    private const val EMBEDDING_KEY = "owner_embedding"
    private const val SAMPLE_RATE = 16000

    var extractor: SpeakerEmbeddingExtractor? = null
        private set

    var manager: SpeakerEmbeddingManager? = null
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

                val input = appContext.contentResolver.openInputStream(uri)
                    ?: throw Exception("تعذر فتح ملف النموذج")

                input.use { source ->
                    modelFile.outputStream().use { destination ->
                        source.copyTo(destination)
                    }
                }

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

                val newManager = SpeakerEmbeddingManager(
                    dim = newExtractor.dim()
                )

                extractor = newExtractor
                manager = newManager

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

    fun registerOwner(
        context: Context,
        onResult: (Boolean, String) -> Unit
    ) {
        val appContext = context.applicationContext

        Thread {
            var recorder: AudioRecord? = null

            try {
                val currentExtractor = extractor
                    ?: throw Exception("جهّز نموذج البصمة أولًا")

                val minBuffer = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )

                if (minBuffer <= 0) {
                    throw Exception("الميكروفون غير متاح")
                }

                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuffer, SAMPLE_RATE * 2)
                )

                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    throw Exception("تعذر تشغيل الميكروفون")
                }

                val stream = currentExtractor.createStream()
                val buffer = ShortArray(1600)

                recorder.startRecording()

                val startTime = System.currentTimeMillis()

                while (System.currentTimeMillis() - startTime < 5000) {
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
                recorder.release()
                recorder = null

                stream.inputFinished()

                if (!currentExtractor.isReady(stream)) {
                    stream.release()
                    throw Exception("العينة الصوتية غير كافية، حاول مرة أخرى")
                }

                val embedding = currentExtractor.compute(stream)
                stream.release()

                val saved = appContext.getSharedPreferences(
                    PREFS,
                    Context.MODE_PRIVATE
                ).edit().putString(
                    EMBEDDING_KEY,
                    embedding.joinToString(",")
                ).commit()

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
            } finally {
                try {
                    recorder?.stop()
                    recorder?.release()
                } catch (_: Exception) {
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
