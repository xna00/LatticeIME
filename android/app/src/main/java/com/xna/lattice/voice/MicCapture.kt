// MicCapture.kt — 麦克风采集（语音输入）：16k/16bit/mono，20ms 帧（640B）回调。
//   用 VOICE_RECOGNITION 音源（ASR 专用，噪声抑制/增益与 MIC 不同，识别更稳）。
package com.xna.lattice.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder

/** 麦克风采集：start() 起后台线程阻塞读，每 20ms 帧回调；stop() 停止并释放。 */
class MicCapture(private val onFrame: (ByteArray) -> Unit) {
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    @Volatile private var running = false

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val r = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, FRAME_BYTES * 4),
            )
        } catch (_: Exception) { null } ?: return false
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        record = r
        running = true
        r.startRecording()
        thread = Thread {
            val buf = ByteArray(FRAME_BYTES)
            while (running) {
                val n = r.read(buf, 0, buf.size)
                if (n > 0) onFrame(buf.copyOf(n))
            }
        }.also { it.isDaemon = true; it.start() }
        return true
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        runCatching { record?.stop() }
        record?.release()
        record = null
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val FRAME_BYTES = 640 // 20ms @16k mono s16le
    }
}
