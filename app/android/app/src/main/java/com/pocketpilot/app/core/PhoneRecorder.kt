// Records a note with the phone's own microphone (16 kHz mono, like the stick).
package com.pocketpilot.app.core

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.math.abs

class PhoneRecorder {
    companion object {
        const val RATE = 16_000
        const val MAX_MS = 10 * 60_000L
    }

    @Volatile var recording = false
        private set
    @Volatile var startedAt = 0L
        private set
    /** Loudness of the last ~0.1 s, 0..1. */
    @Volatile var level = 0f
        private set

    private var thread: Thread? = null
    private var samples = ShortArray(RATE * 30)
    private var count = 0

    /** Needs RECORD_AUDIO; returns false if the microphone can't be opened. */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun start(onLimit: () -> Unit): Boolean {
        if (recording) return true
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, RATE / 5 * 2))
        } catch (_: Exception) {
            return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return false
        }
        try {
            rec.startRecording()
        } catch (_: Exception) {
            rec.release()
            return false
        }
        count = 0
        recording = true
        startedAt = System.currentTimeMillis()
        thread = Thread {
            val buf = ShortArray(RATE / 10)
            try {
                while (recording) {
                    val n = rec.read(buf, 0, buf.size)
                    if (n <= 0) continue
                    var peak = 0
                    synchronized(this) {
                        if (count + n > samples.size) samples = samples.copyOf(samples.size * 2)
                        System.arraycopy(buf, 0, samples, count, n)
                        count += n
                    }
                    for (i in 0 until n) peak = maxOf(peak, abs(buf[i].toInt()))
                    level = peak / 32768f
                    if (System.currentTimeMillis() - startedAt > MAX_MS) {
                        onLimit()
                        break
                    }
                }
            } finally {
                runCatching { rec.stop() }
                rec.release()
            }
        }.apply { name = "phone-recorder"; start() }
        return true
    }

    /** Stops and returns what was recorded (null if not recording). */
    fun stop(): ShortArray? {
        val t: Thread
        synchronized(this) {
            if (!recording) return null
            recording = false
            t = thread ?: return null
        }
        t.join(2000)
        level = 0f
        return synchronized(this) { samples.copyOf(count).also { samples = ShortArray(RATE * 30); count = 0 } }
    }
}
