// IMA-ADPCM decoder matching firmware/src/adpcm.h, plus WAV helpers.
package com.pocketpilot.app.core

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

object Audio {
    private val stepTable = intArrayOf(
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41,
        45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118, 130, 143, 157, 173, 190, 209,
        230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876,
        963, 1060, 1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024,
        3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484, 7132, 7845, 8630, 9493,
        10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086,
        29794, 32767,
    )
    private val indexTable = intArrayOf(-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8)

    /** Decodes a whole clip (low nibble first, starting from predictor 0, index 0). */
    fun decodeAdpcm(data: ByteArray): ShortArray {
        val out = ShortArray(data.size * 2)
        var predictor = 0
        var index = 0
        var o = 0
        fun decode(code: Int): Short {
            val step = stepTable[index]
            var delta = step shr 3
            if (code and 4 != 0) delta += step
            if (code and 2 != 0) delta += step shr 1
            if (code and 1 != 0) delta += step shr 2
            predictor += if (code and 8 != 0) -delta else delta
            predictor = predictor.coerceIn(-32768, 32767)
            index = (index + indexTable[code]).coerceIn(0, 88)
            return predictor.toShort()
        }
        for (b in data) {
            val v = b.toInt() and 0xff
            out[o++] = decode(v and 0x0f)
            out[o++] = decode(v shr 4)
        }
        return out
    }

    /**
     * Milliseconds of likely speech: 20 ms frames clearly louder than the room's
     * noise floor (and than [minRms], so pure hiss doesn't count).
     */
    fun speechMs(pcm: ShortArray, rate: Int, minRms: Double): Int {
        val frame = maxOf(1, rate / 50)
        val n = pcm.size / frame
        if (n == 0) return 0
        val rms = DoubleArray(n) { f ->
            var sum = 0.0
            for (i in f * frame until (f + 1) * frame) sum += pcm[i].toDouble() * pcm[i]
            kotlin.math.sqrt(sum / frame)
        }
        val floor = rms.sorted()[n / 10]
        val threshold = maxOf(minRms, floor * 3)
        return rms.count { it > threshold } * 20
    }

    /** At least a quarter second of speech. Phone mic: minRms ~400; the stick's quieter mic: lower. */
    fun hasSpeech(pcm: ShortArray, rate: Int, minRms: Double) = speechMs(pcm, rate, minRms) >= 250

    /** Float samples in [-1, 1], boosted so the loudest part sits at ~90 % (the mic is quiet). */
    fun normalize(pcm: ShortArray): FloatArray {
        var peak = 1
        for (s in pcm) peak = maxOf(peak, abs(s.toInt()))
        val gain = min(12.0, 0.9 * 32767 / peak)
        return FloatArray(pcm.size) { i -> ((pcm[i] * gain) / 32768.0).coerceIn(-1.0, 1.0).toFloat() }
    }

    fun writeWav(file: File, samples: FloatArray, sampleRate: Int) {
        val dataLen = samples.size * 2
        val b = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + dataLen); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(1)
        b.putInt(sampleRate); b.putInt(sampleRate * 2); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(dataLen)
        for (s in samples) b.putShort((s * 32767).roundToInt().toShort())
        file.parentFile?.mkdirs()
        file.writeBytes(b.array())
    }

    /** Reads a 16-bit mono PCM WAV written by [writeWav]. */
    fun readWav(file: File): Pair<FloatArray, Int> {
        val bytes = file.readBytes()
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rate = b.getInt(24)
        val n = (bytes.size - 44) / 2
        val out = FloatArray(n) { i -> b.getShort(44 + i * 2) / 32768f }
        return out to rate
    }
}
