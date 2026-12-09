// DoubaoClient.kt — 豆包网页 ASR 流式会话（sami / VoiceGenie 内部接口）。
//   手写最小 protobuf 编解码（WebSocketRequest/Response，字段号参照协议记录）+ OkHttp WebSocket。
//   事件流：StartTask→TaskStarted→StartSession→SessionStarted→(TaskRequest×N)→EndASR→ASREnded→FinishSession→SessionFinished。
//   音频：PCM 16k/16bit/mono，20ms 帧（640B）。
package com.xna.lattice.voice

import android.util.Log
import okio.ByteString
import okhttp3.OkHttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/** 会话事件（listener 在 WS 线程回调；调用方自行切线程）。 */
sealed class DoubaoEvent {
    /** 识别中间/最终结果；interim=true 为流式中间结果，false 为一段最终结果。 */
    data class Result(val text: String, val interim: Boolean) : DoubaoEvent()
    /** SessionStarted：可以开始推音频帧。 */
    object Started : DoubaoEvent()
    /** SessionFinished：收尾完成（此后可拿最终结果上屏）。 */
    object Ended : DoubaoEvent()
    /** 会话/任务失败。 */
    data class Failed(val code: Int, val msg: String) : DoubaoEvent()
}

/** 豆包语音流式会话客户端：connect() 后按协议自动握手，sendAudio() 推帧，end() 收尾。 */
class DoubaoClient(private val cfg: VoiceConfig) {

    private var ws: WebSocket? = null
    private var seq = 0L
    @Volatile private var finished = false
    private val started = CompletableDeferred<Unit>()

    /** 事件回调（WS 线程）。 */
    var listener: ((DoubaoEvent) -> Unit)? = null

    /** 等 SessionStarted（握手完成、可开始推帧）；超时/失败返回 false。
     *  服务端 TaskFailed/SessionFailed 会把 started 带异常完成（statusText 如 "StartTaskExpected"），
     *  await() 会重抛该异常——必须捕获，否则逃出 pump 协程未处理 → 整进程崩溃（实测）。 */
    suspend fun awaitStarted(): Boolean =
        withTimeoutOrNull(15000) {
            try { started.await(); true } catch (_: Exception) { false }
        } ?: false

    /** 建立 WebSocket 并发送 StartTask；服务端回 TaskStarted 后客户端在此自动发 StartSession。 */
    fun connect() {
        val req = Request.Builder().url(cfg.wsUrl).build()
        ws = sharedHttp.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d("voice", "ws open")
                send(event = "StartTask", payload = "{}")
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Log.d("voice", "ws closing code=$code reason=$reason")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d("voice", "ws closed code=$code reason=$reason")
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val r = try { decode(bytes.toByteArray()) } catch (e: Exception) {
                    Log.e("voice", "ws decode err: ${e.message}")
                    return
                }
                Log.d("voice", "ws recv event=${r.event} code=${r.statusCode} text=${r.statusText}")
                when (r.event) {
                    "TaskStarted" -> {
                        // 每次会话替换 local_message_id（会话标识，服务端按此去重/计费）。
                        val s = JSONObject(cfg.sessionJson)
                        s.getJSONObject("asr").getJSONObject("extra")
                            .put("local_message_id", UUID.randomUUID().toString())
                        send(event = "StartSession", payload = s.toString())
                    }
                    "SessionStarted" -> { started.complete(Unit); listener?.invoke(DoubaoEvent.Started) }
                    "ASREnded" -> send(event = "FinishSession")
                    "SessionFinished" -> { finished = true; listener?.invoke(DoubaoEvent.Ended) }
                    "SessionFailed", "TaskFailed" -> {
                        started.completeExceptionally(IllegalStateException(r.statusText))
                        listener?.invoke(DoubaoEvent.Failed(r.statusCode, r.statusText))
                    }
                }
                // 识别结果挂在任意响应帧的 payload.results 上（interim + final）。
                r.payload?.let { parseResults(it) }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e("voice", "ws failure: ${t.message} code=${response?.code}")
                started.completeExceptionally(t)
                listener?.invoke(DoubaoEvent.Failed(-1, t.message ?: "连接失败"))
            }
        })
    }

    /** 推一段 PCM 帧（≤640B）；seq_id 递增。 */
    fun sendAudio(chunk: ByteArray) {
        if (finished) return
        send(event = "TaskRequest", payload = "{}", data = chunk, seq = ++seq)
    }

    /** 结束录音：发 EndASR，服务端回 ASREnded 后客户端自动 FinishSession。 */
    fun end() {
        if (finished) return
        send(event = "EndASR")
    }

    /** 关闭连接（正常收尾后调用；失败路径也调用）。 */
    fun close() {
        Log.d("voice", "ws close() called")
        ws?.close(1000, "bye")
        ws = null
    }

    private fun send(event: String, payload: String? = null, data: ByteArray? = null, seq: Long? = null) {
        val bytes = encode(event, payload, data, seq)
        Log.d("voice", "ws send event=$event seq=$seq bytes=${bytes.size}")
        ws?.send(ByteString.of(*bytes))
    }

    // ---------- protobuf（WebSocketRequest 编码 / WebSocketResponse 解码） ----------

    private fun encode(event: String, payload: String?, data: ByteArray?, seq: Long?): ByteArray {
        val parts = mutableListOf(
            pbStr(2, VoiceConfig.APPKEY), pbStr(3, VoiceConfig.NS),
            pbStr(5, event),
        )
        if (payload != null) parts += pbStr(6, payload)
        if (data != null) parts += pbBytes(7, data)
        if (seq != null) parts += pbU64(9, seq)
        return concat(parts)
    }

    private data class Resp(
        val event: String?,
        val statusCode: Int,
        val statusText: String,
        val payload: String?,
    )

    private fun decode(buf: ByteArray): Resp {
        val u8 = UInt8Array(buf)
        var i = 0
        fun rv(): Long {
            var v = 0L; var sh = 0
            while (i < u8.size && sh < 70) {
                val b = u8[i++]
                v += (b and 0x7fL) shl sh
                if ((b and 0x80L) == 0L) return v
                sh += 7
            }
            return v // 缓冲截断：返回已累计值（解析器不会崩，只是可能少字段）
        }
        var event: String? = null
        var statusCode = 0
        var statusText = ""
        var payload: String? = null
        while (i < u8.size) {
            val key = rv()
            val f = (key / 8).toInt()
            val wt = (key and 7L).toInt()
            when (wt) {
                2 -> {
                    val len = rv().toInt()
                    if (len < 0 || i + len > u8.size) return Resp(event, statusCode, statusText, payload) // 字段越界：截断
                    val b = u8.sub(i, i + len)
                    i += len
                    when (f) {
                        4 -> event = b
                        6 -> statusText = b
                        7 -> payload = b
                    }
                }
                0 -> { val v = rv(); if (f == 5) statusCode = v.toInt() }
                1 -> i += 8
                5 -> i += 4
                else -> return Resp(event, statusCode, statusText, payload) // 未知 wire type：截断
            }
        }
        return Resp(event, statusCode, statusText, payload)
    }

    private class UInt8Array(private val b: ByteArray) {
        val size = b.size
        operator fun get(i: Int) = b[i].toLong() and 0xffL
        fun sub(a: Int, b: Int) = String(this.b, a, b - a, Charsets.UTF_8)
    }

    private fun parseResults(payload: String) {
        try {
            val p = JSONObject(payload)
            val arr = p.optJSONArray("results") ?: return
            for (j in 0 until arr.length()) {
                val it = arr.optJSONObject(j) ?: continue
                val text = it.optString("text")
                if (text.isEmpty()) continue
                Log.d("voice", "result interim=${it.optBoolean("is_interim", true)} text=$text")
                listener?.invoke(DoubaoEvent.Result(text, it.optBoolean("is_interim", true)))
            }
        } catch (_: Exception) { /* 非结果帧，忽略 */ }
    }

    companion object {
        /** 共享 OkHttpClient：连接池/dispatcher 复用，避免每次语音会话累积线程；单例随 IME 进程存活，无需 shutdown。 */
        private val sharedHttp: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }

        private fun varint(n: Long): ByteArray {
            val out = ArrayList<Byte>()
            var v = n
            while (v > 127) { out.add(((v and 127) or 128).toByte()); v = v shr 7 }
            out.add(v.toByte())
            return out.toByteArray()
        }

        private fun tag(f: Int, w: Int) = varint((f * 8 + w).toLong())

        private fun pbStr(f: Int, s: String): ByteArray {
            val b = s.toByteArray(Charsets.UTF_8)
            return concat(listOf(tag(f, 2), varint(b.size.toLong()), b))
        }

        private fun pbBytes(f: Int, b: ByteArray): ByteArray =
            concat(listOf(tag(f, 2), varint(b.size.toLong()), b))

        private fun pbU64(f: Int, n: Long): ByteArray = concat(listOf(tag(f, 0), varint(n)))

        private fun concat(parts: List<ByteArray>): ByteArray {
            var len = 0
            parts.forEach { len += it.size }
            val out = ByteArray(len)
            var p = 0
            parts.forEach { it.copyInto(out, p); p += it.size }
            return out
        }
    }
}
