// AsrClient.kt — ASR 流式会话客户端通用接口（豆包 / 元宝共用）。
//   会话事件统一为 AsrEvent；客户端实现 connect/awaitStarted/sendAudio/end/close。
//   音频约定：PCM 16k/16bit/mono，640B/20ms 帧（见 MicCapture）。
package com.xna.lattice.voice

/** ASR 会话事件（listener 在 WS 线程回调；调用方自行切线程）。 */
sealed class AsrEvent {
    /** 识别中间/最终结果；interim=true 为流式中间结果，false 为一段最终结果。 */
    data class Result(val text: String, val interim: Boolean) : AsrEvent()
    /** 会话已启动：可以开始推音频帧。 */
    object Started : AsrEvent()
    /** 会话收尾完成（此后可拿最终结果上屏）。 */
    object Ended : AsrEvent()
    /** 会话/连接失败。 */
    data class Failed(val code: Int, val msg: String) : AsrEvent()
}

/** ASR 会话客户端（connect() 后握手，sendAudio() 推帧，end() 收尾，close() 释放）。 */
interface AsrClient {
    /** 事件回调（WS 线程）。 */
    var listener: ((AsrEvent) -> Unit)?

    /** 等会话启动（握手完成、可开始推帧）；超时/失败返回 false。 */
    suspend fun awaitStarted(): Boolean

    /** 建立 WebSocket 并按协议自动握手。 */
    fun connect()

    /** 推一段 PCM 帧（640B/20ms）。握手未完成时由实现缓冲或忽略。 */
    fun sendAudio(chunk: ByteArray)

    /** 结束录音：发收尾信号，服务端随后回最终结果 + Ended。 */
    fun end()

    /** 关闭连接（正常收尾或失败路径均调用）。 */
    fun close()
}
