// On-device speech-to-text with sherpa-onnx. Nothing leaves the phone.
//
// The model is downloaded once (Wi-Fi recommended) and kept in the app's
// storage. Transcription runs on its own thread so the app stays smooth.
package com.pocketpilot.app.core

import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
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
import java.security.MessageDigest
import java.util.concurrent.Executors

object ModelKind {
    const val TRANSDUCER = "transducer"
    const val WHISPER = "whisper"
    const val NEMO_CTC = "nemo_ctc"
}

/** A file fetched on its own (not from an archive), checked against its SHA-256. */
class DirectFile(val url: String, val sha256: String)

class SpeechModel(
    val id: String,
    val label: String,
    val description: String,
    /** .tar.bz2 with all files, or null when [direct] lists them one by one. */
    val archiveUrl: String?,
    /** Role -> file name in the model folder. */
    val files: Map<String, String>,
    val sizeMb: Int,
    val kind: String,
    /** "en" or "ne": which language the model writes. */
    val language: String = "en",
    /** File name -> where to fetch it, for models without an archive. */
    val direct: Map<String, DirectFile> = emptyMap(),
)

private const val RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"

// AI4Bharat IndicConformer 600M (MIT), Nepali CTC branch converted to int8 for sherpa-onnx.
// Pinned to one revision so the files can't change under us.
private const val NEPALI_REPO =
    "https://huggingface.co/Sporer/sherpa-onnx-indic-conformer-600m-ctc-ne-int8/resolve/6f4fd4a0abaaff7b56e573a3a3233ced08b666b6"

/**
 * Keeps Devanagari, Latin letters, digits and common punctuation; drops stray
 * symbols a model sometimes emits, and squeezes spaces.
 */
/** True when a transcript has no words worth keeping (empty, punctuation, or just "um"). */
fun saidNothing(text: String): Boolean {
    val words = text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
    val fillers = setOf("uh", "um", "umm", "hmm", "hm", "mm", "ah", "eh", "oh", "er", "erm")
    return words.isEmpty() || words.all { it in fillers }
}

fun cleanTranscript(raw: String): String {
    val sb = StringBuilder(raw.length)
    for (ch in raw) {
        val c = ch.code
        val keep = c in 0x0900..0x097F || ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' ||
            ch.isWhitespace() || ch in ".,?!'\"-:;()/%+&।"
        if (keep) sb.append(ch)
    }
    return sb.toString().replace(Regex("\\s+"), " ").trim()
}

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
        kind = ModelKind.TRANSDUCER,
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
        kind = ModelKind.WHISPER,
    ),
    SpeechModel(
        id = "indicconformer-600m-ctc-ne-int8",
        label = "Nepali (AI4Bharat IndicConformer)",
        description = "Nepali speech written in Devanagari; English words you mix in come out in Devanagari too. About 680 MB download.",
        archiveUrl = null,
        files = mapOf("model" to "model.int8.onnx", "tokens" to "tokens.txt"),
        sizeMb = 676,
        kind = ModelKind.NEMO_CTC,
        language = "ne",
        direct = mapOf(
            "model.int8.onnx" to DirectFile(
                "$NEPALI_REPO/model.int8.onnx",
                "77618978dce0809158f010afb5b12bdbafb70bd88bfbed8136a0905620707d8c",
            ),
            "tokens.txt" to DirectFile(
                "$NEPALI_REPO/tokens.txt",
                "b80fdcbeb82c1838dc370d93775a28ecdd70233f874953d1d9e185d1db37b2a0",
            ),
        ),
    ),
)

/** sherpa-onnx settings for a model whose files are in [dir]. */
fun modelConfig(m: SpeechModel, dir: String, threads: Int): OfflineModelConfig {
    fun f(role: String) = "$dir/${m.files.getValue(role)}"
    return when (m.kind) {
        ModelKind.TRANSDUCER -> OfflineModelConfig(
            transducer = OfflineTransducerModelConfig(encoder = f("encoder"), decoder = f("decoder"), joiner = f("joiner")),
            tokens = f("tokens"),
            modelType = "nemo_transducer",
            numThreads = threads,
            debug = false,
        )
        ModelKind.NEMO_CTC -> OfflineModelConfig(
            nemo = OfflineNemoEncDecCtcModelConfig(model = f("model")),
            tokens = f("tokens"),
            modelType = "nemo_ctc",
            numThreads = threads,
            debug = false,
        )
        else -> OfflineModelConfig(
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
}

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
            val threads = if (Runtime.getRuntime().availableProcessors() >= 8) 4 else 2
            val modelConfig = modelConfig(m, modelDir(m).path, threads)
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

    /** Streams [url] to [dest] (following redirects); reports bytes so far. Returns the SHA-256 hex. */
    private fun fetch(url0: String, dest: File, onBytes: (Long) -> Unit): String {
        var url = URL(url0)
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
        val digest = MessageDigest.getInstance("SHA-256")
        var got = 0L
        conn.inputStream.use { input ->
            dest.outputStream().use { out ->
                val buf = ByteArray(1 shl 16)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    digest.update(buf, 0, n)
                    got += n
                    onBytes(got)
                }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun download() {
        if (busy) return
        val m = model
        busy = true
        Thread {
            val dir = modelDir(m).apply { mkdirs() }
            val tmp = File(baseDir, "models/${m.id}.tar.bz2")
            try {
                downloadProgress = 0.0
                status = "Downloading ${m.label}..."
                onChange()
                val total = m.sizeMb * 1024L * 1024L
                var lastNotify = 0L
                fun progress(done: Long) {
                    if (done - lastNotify > (2 shl 20)) {
                        lastNotify = done
                        downloadProgress = (done.toDouble() / total).coerceIn(0.0, 1.0)
                        onChange()
                    }
                }
                if (m.archiveUrl != null) {
                    fetch(m.archiveUrl, tmp) { progress(it) }
                    status = "Unpacking (this takes a few minutes, keep the app open)..."
                    downloadProgress = null
                    onChange()
                    // Extract only the files we need, by name, into the model folder.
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
                } else {
                    var before = 0L
                    for ((name, src) in m.direct) {
                        val part = File(dir, "$name.part")
                        val sha = fetch(src.url, part) { progress(before + it) }
                        if (!sha.equals(src.sha256, ignoreCase = true)) {
                            part.delete()
                            throw Exception("$name did not match its checksum")
                        }
                        before += part.length()
                        if (!part.renameTo(File(dir, name))) throw Exception("could not save $name")
                    }
                    downloadProgress = null
                }
                if (!isInstalled(m)) throw Exception("model files missing")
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
            cleanTranscript(parts.joinToString(" "))
        }.get()
}
