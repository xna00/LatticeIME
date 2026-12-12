// MediaPauser.kt — 语音输入期间暂停媒体（Audio Focus）：开始语音请求 AUDIOFOCUS_GAIN_TRANSIENT
//   （正在播放的音乐/视频收到 LOSS_TRANSIENT → 暂停），结束 abandon → 对方自动恢复。
//   幂等：pause/resume 成对，重复调用无副作用；进程被杀系统自动释放焦点（媒体随之恢复）。
package com.xna.lattice.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/** 用音频焦点暂停/恢复其它媒体（音乐/视频）。 */
class MediaPauser(context: Context) {
    private val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var request: AudioFocusRequest? = null
    private var paused = false

    /** 请求瞬时焦点 → 其它媒体暂停。已暂停/无 AudioManager 时忽略。 */
    fun pause() {
        if (paused) return
        val mgr = am ?: return
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAcceptsDelayedFocusGain(false)
            .setOnAudioFocusChangeListener { }
            .build()
        if (mgr.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            request = req
            paused = true
        }
    }

    /** 释放焦点 → 其它媒体恢复。未暂停时忽略。 */
    fun resume() {
        if (!paused) return
        request?.let { am?.abandonAudioFocusRequest(it) }
        request = null
        paused = false
    }
}
