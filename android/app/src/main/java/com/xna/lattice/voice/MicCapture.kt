// MicCapture.kt — 麦克风采集（语音输入）：16k/16bit/mono，20ms 帧（640B）回调。
//   用 MIC 音源（普通麦克风）：VA（VOICE_RECOGNITION）路径偶发劣化导致采不到好音/只认开头，
//   换 MIC 后与录音类 App 同路径，更稳；噪声抑制交给 ASR 服务端。
//   日志（tag=voice，debug/release 均输出）：启动结果、首帧延迟（判断 burst/抢跑）、
//   帧计数汇总、read 异常、stop 释放耗时（判断是否干净释放——偶发卡住的关键）。
package com.xna.lattice.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log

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
                MediaRecorder.AudioSource.MIC,
                SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuf, FRAME_BYTES * 4),
            )
        } catch (e: Exception) {
            Log.e("voice", "mic AudioRecord init failed: $e")
            null
        } ?: return false
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            Log.e("voice", "mic not initialized state=${r.state}")
            r.release(); return false
        }
        record = r
        running = true
        r.startRecording()
        val startAt = System.currentTimeMillis()
        Log.d("voice", "mic start ok minBuf=$minBuf buf=${maxOf(minBuf, FRAME_BYTES * 4)}")
        thread = Thread {
            val buf = ByteArray(FRAME_BYTES)
            var frames = 0
            var firstMs = -1L
            while (running) {
                val n = r.read(buf, 0, buf.size)
                if (n > 0) {
                    frames++
                    if (firstMs < 0) {
                        firstMs = System.currentTimeMillis() - startAt
                        Log.d("voice", "mic first frame +${firstMs}ms size=$n")
                    }
                    if (frames % 100 == 0) Log.d("voice", "mic frames=$frames last=${n}B")
                    onFrame(buf.copyOf(n))
                } else if (n < 0) {
                    Log.w("voice", "mic read err n=$n")
                    break
                }
            }
            Log.d("voice", "mic thread exit frames=$frames")
        }.also { it.isDaemon = true; it.start() }
        return true
    }

    fun stop() {
        running = false
        val t0 = System.currentTimeMillis()
        thread?.join(500)
        val joinMs = System.currentTimeMillis() - t0
        thread = null
        runCatching { record?.stop() }
        record?.release()
        record = null
        Log.d("voice", "mic stop joinMs=${joinMs}ms")
    }

    companion object {
        const val SAMPLE_RATE = 16000
        const val FRAME_BYTES = 640 // 20ms @16k mono s16le
    }
}
