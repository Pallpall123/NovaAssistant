
package com.nova.assistant

import android.content.Context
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
                    onResult(
                        false,
                        "فشل تجهيز النموذج: ${e.message}"
                    )
                }
            }
        }.start()
    }
}
