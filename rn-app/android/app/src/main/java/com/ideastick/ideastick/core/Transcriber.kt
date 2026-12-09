// On-device speech-to-text with sherpa-onnx. Nothing leaves the phone.
//
// The model is downloaded once (Wi-Fi recommended) and kept in the app's
// storage. Transcription runs on its own thread so the app stays smooth.
package com.ideastick.ideastick.core

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class SpeechModel(
    val id: String,
    val label: String,
    val description: String,
    val archiveUrl: String,
    /** Role -> file name inside the archive's folder. */
    val files: Map<String, String>,
    val sizeMb: Int,
)

private const val RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"

val speechModels = listOf(
    SpeechModel(
        id = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8",
        label = "Best quality (Parakeet)",
        description = "Very accurate English with punctuation. About 480 MB download.",
        archiveUrl = "$RELEASES/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8.tar.bz2",
        files = mapOf(
            "encoder" to "encoder.int8.onnx",
            "decoder" to "decoder.int8.onnx",
            "joiner" to "joiner.int8.onnx",
            "tokens" to "tokens.txt",
        ),
        sizeMb = 480,
    ),
    SpeechModel(
        id = "sherpa-onnx-whisper-base.en",
        label = "Small and fast (Whisper base)",
        description = "Good English, lighter on storage and older phones. About 210 MB download.",
        archiveUrl = "$RELEASES/sherpa-onnx-whisper-base.en.tar.bz2",
        files = mapOf(
            "whisperEncoder" to "base.en-encoder.int8.onnx",
            "whisperDecoder" to "base.en-decoder.int8.onnx",
            "tokens" to "base.en-tokens.txt",
        ),
        sizeMb = 210,
    ),
)

fun modelById(id: String?) = speechModels.firstOrNull { it.id == id } ?: speechModels.first()

class Transcriber(private val baseDir: File, private val onChange: () -> Unit) {
    @Volatile var model: SpeechModel = speechModels.first()
    @Volatile var ready = false
    @Volatile var downloadProgress: Double? = null // 0..1 while downloading
    @Volatile var status: String? = null
    @Volatile var busy = false // downloading or unpacking

    private val worker = Executors.newSingleThreadExecutor()
    private var recognizer: OfflineRecognizer? = null

    private fun modelDir(m: SpeechModel) = File(baseDir, "models/${m.id}")

    fun isInstalled(m: SpeechModel) = m.files.values.all { File(modelDir(m), it).exists() }

    /** Selects [m]; loads it if it is already downloaded. */
    fun use(m: SpeechModel) {
        model = m
        ready = false
        onChange()
        worker.execute {
            recognizer?.release()
            recognizer = null
            if (isInstalled(m)) load(m)
        }
    }

    private fun load(m: SpeechModel) {
        try {
            val dir = modelDir(m).path
            fun f(role: String) = "$dir/${m.files.getValue(role)}"
            val threads = if (Runtime.getRuntime().availableProcessors() >= 8) 4 else 2
            val modelConfig = if (m.files.containsKey("joiner")) {
                OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = f("encoder"),
                        decoder = f("decoder"),
                        joiner = f("joiner"),
                    ),
                    tokens = f("tokens"),
                    modelType = "nemo_transducer",
                    numThreads = threads,
                    debug = false,
                )
            } else {
                OfflineModelConfig(
                    whisper = OfflineWhisperModelConfig(
                        encoder = f("whisperEncoder"),
                        decoder = f("whisperDecoder"),
                        language = "en",
                        task = "transcribe",
                    ),
                    tokens = f("tokens"),
                    numThreads = threads,
                    debug = false,
                )
            }
            recognizer = OfflineRecognizer(null, OfflineRecognizerConfig(modelConfig = modelConfig))
            if (model.id == m.id) {
                ready = true
                status = null
            }
        } catch (e: Throwable) {
            status = "Could not load model: ${e.message}"
        }
        onChange()
    }

    fun download() {
        if (busy) return
        val m = model
        busy = true
        Thread {
            val tmp = File(baseDir, "models/${m.id}.tar.bz2")
            tmp.parentFile?.mkdirs()
            try {
                downloadProgress = 0.0
                status = "Downloading ${m.label}..."
                onChange()
                var url = URL(m.archiveUrl)
                var conn: HttpURLConnection
                var hops = 0
                while (true) {
                    conn = url.openConnection() as HttpURLConnection
                    conn.instanceFollowRedirects = true
                    conn.connectTimeout = 20_000
                    conn.readTimeout = 60_000
                    val code = conn.responseCode
                    if (code in 300..399 && hops++ < 5) {
                        url = URL(url, conn.getHeaderField("Location"))
                        conn.disconnect()
                        continue
                    }
                    if (code != 200) throw Exception("HTTP $code")
                    break
                }
                val total = conn.contentLengthLong.takeIf { it > 0 } ?: (m.sizeMb * 1024L * 1024L)
                var got = 0L
                var lastNotify = 0L
                conn.inputStream.use { input ->
                    tmp.outputStream().use { out ->
                        val buf = ByteArray(1 shl 16)
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            got += n
                            if (got - lastNotify > (2 shl 20)) {
                                lastNotify = got
                                downloadProgress = (got.toDouble() / total).coerceIn(0.0, 1.0)
                                onChange()
                            }
                        }
                    }
                }
                status = "Unpacking (this takes a few minutes, keep the app open)..."
                downloadProgress = null
                onChange()
                // Extract only the files we need, by name, into the model folder.
                val dir = modelDir(m).apply { mkdirs() }
                val keep = m.files.values.toSet()
                TarArchiveInputStream(
                    BZip2CompressorInputStream(BufferedInputStream(FileInputStream(tmp), 1 shl 16)),
                ).use { tar ->
                    while (true) {
                        val e = tar.nextEntry ?: break
                        val name = e.name.substringAfterLast('/')
                        if (e.isDirectory || name !in keep) continue
                        File(dir, name).outputStream().use { tar.copyTo(it, 1 shl 16) }
                    }
                }
                tmp.delete()
                if (!isInstalled(m)) throw Exception("model files missing from the archive")
                status = "Loading speech model..."
                onChange()
                worker.execute { load(m) }
            } catch (e: Exception) {
                status = "Download failed: ${e.message}"
                downloadProgress = null
                tmp.delete()
                onChange()
            } finally {
                busy = false
            }
        }.start()
    }

    /** Transcribes a 16-bit mono WAV file (blocks until done). */
    fun transcribe(wav: File): String =
        worker.submit<String> {
            val r = recognizer ?: throw IllegalStateException("Speech model is not ready")
            val (samples, rate) = Audio.readWav(wav)
            // Long recordings are cut into ~25 s pieces (Whisper only handles 30 s at a time).
            val piece = 25 * rate
            val parts = mutableListOf<String>()
            var start = 0
            while (start < samples.size) {
                val end = minOf(start + piece, samples.size)
                val stream = r.createStream()
                stream.acceptWaveform(samples.copyOfRange(start, end), rate)
                r.decode(stream)
                val t = r.getResult(stream).text.trim()
                stream.release()
                if (t.isNotEmpty()) parts.add(t)
                start = end
            }
            parts.joinToString(" ")
        }.get()
}
