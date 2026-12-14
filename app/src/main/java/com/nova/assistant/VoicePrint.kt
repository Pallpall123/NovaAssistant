
package com.nova.assistant

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingManager
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object VoicePrint {

    private const val MODEL_NAME =
        "3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"

    private const val MODEL_URL =
        "https://github.com/Pallpall123/NovaAssistant/releases/download/v0.1.1/3dspeaker_speech_campplus_sv_en_voxceleb_16k.onnx"

    var extractor: SpeakerEmbeddingExtractor? = null
        private set

    var manager: SpeakerEmbeddingManager? = null
        private set

    fun initialize(
        context: Context,
        onResult: (Boolean, String) -> Unit
    ) {
        val appContext = context.applicationContext

        Thread {
            try {
                val modelFile = File(appContext.filesDir, MODEL_NAME)

                if (!modelFile.exists() || modelFile.length() < 1_000_000) {
                    val connection =
                        URL(MODEL_URL).openConnection() as HttpURLConnection

                    connection.connectTimeout = 30000
                    connection.readTimeout = 120000
                    connection.instanceFollowRedirects = true

                    connection.inputStream.use { input ->
                        modelFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }

                    connection.disconnect()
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

                val newManager =
                    SpeakerEmbeddingManager(dim = newExtractor.dim())

                extractor = newExtractor
                manager = newManager

                Handler(Looper.getMainLooper()).post {
                    onResult(true, "تم تحميل نموذج البصمة وتجهيزه")
                }

            } catch (e: Exception) {
                Handler(Looper.getMainLooper()).post {
                    onResult(
                        false,
                        "تعذر تجهيز البصمة: ${e.message}"
                    )
                }
            }
        }.start()
    }
}
