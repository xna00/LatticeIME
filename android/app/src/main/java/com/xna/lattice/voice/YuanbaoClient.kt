// YuanbaoClient.kt — 元宝网页 ASR 流式会话（实测协议，见 docs/yuanbao_voice_api.md）。
//   JSON 文本帧 + 二进制 PCM 帧，OkHttp WebSocket。
//   流程：asr.start → asr.started → (PCM×N) → asr.end → asr.costs → asr.done。
//   音频：PCM 16k/16bit/mono，640B/20ms 分片；结束**必须**发 asr.end（否则服务端回
//     code 1009 asr_voice_timeout，无 asr.done）。
//   无鉴权：无需 cookie/uin/配置；enable_audio_archive=false 不存档（隐私友好）。
//   缓冲：mic 与握手并行（VoiceController 立即开麦），started 前帧进缓冲、started 后按 20ms
//     节奏补发（避免突发）；豆包同策略，防「等握手再开麦」丢失开头语音（实测前 1-2 字被吞）。
package com.xna.lattice.voice

import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.TimeUnit

/** 元宝语音流式会话客户端：connect() 后自动握手，sendAudio() 推 PCM，end() 收尾。 */
class YuanbaoClient : AsrClient {

    override var listener: ((AsrEvent) -> Unit)? = null

    private var ws: WebSocket? = null
    @Volatile private var finished = false
    /** asr.started 是否已到：sendAudio 只在此后上发；end() 在此之前先记下、started 后补发。 */
    @Volatile private var sessionStarted = false
    @Volatile private var endRequested = false
    private var connectAt = 0L
    private val started = CompletableDeferred<Unit>()
    private val voiceId = UUID.randomUUID().toString()
    private val sessionId = randomId(10)
    /** 握手未完成时麦克风已采的帧：started 后按 20ms 节奏补发（防开头语音丢失）。 */
    private val pending = ArrayDeque<ByteArray>()
    private val pendingLock = Any()

    override suspend fun awaitStarted(): Boolean =
        withTimeoutOrNull(15000) {
            try { started.await(); true } catch (_: Exception) { false }
        } ?: false

    override fun connect() {
        connectAt = System.currentTimeMillis()
        // X-Sessionid 内容服务端不校验（实测伪造 uin 亦可），仅需格式 <任意>_<n>_<ts>_<k>。
        val url = "wss://wss-stream.yuanbao.tencent.com/ws/audio/asr?voice_id=$voiceId" +
            "&X-Instance-ID=5&X-Source=web&X-Sessionid=${FAKE_UIN}_60_${System.currentTimeMillis()}_1"
        val req = Request.Builder().url(url).build()
        ws = sharedHttp.newWebSocket(req, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                Log.d("voice", "yb ws open +${System.currentTimeMillis() - connectAt}ms")
                ws?.send(buildStart())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                onText(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                // 服务端只回结果 JSON，无音频帧；二进制忽略。
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                Log.d("voice", "yb ws closing code=$code reason=$reason")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                Log.d("voice", "yb ws closed code=$code reason=$reason")
                // done 前被服务端关闭（异常）：报失败。主动 close() 会先置 finished，不会走到这。
                if (!finished) {
                    val msg = reason.ifEmpty { "连接关闭" }
                    started.completeExceptionally(IllegalStateException(msg))
                    listener?.invoke(AsrEvent.Failed(code, msg))
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                Log.e("voice", "yb ws failure: ${t.message} code=${response?.code}")
                // done 已到（会话正常收尾）后服务端可能直接 TCP 断开（无 close 帧），此时发 close
                //   会触发 onFailure("Socket closed")——属正常收尾，忽略，不冒 Failed。
                if (finished) { Log.d("voice", "yb failure after done, ignore"); return }
                started.completeExceptionally(t)
                listener?.invoke(AsrEvent.Failed(-1, t.message ?: "连接失败"))
            }
        })
    }

    override fun sendAudio(chunk: ByteArray) {
        if (finished) return
        synchronized(pendingLock) {
            if (!sessionStarted) {
                // 握手未完成：进缓冲（cap 防 OOM），started 时原子补发。
                if (pending.size >= MAX_PENDING_FRAMES) pending.removeFirst()
                pending.addLast(chunk)
                return
            }
            // started 后：直发。started 补发在锁内整段完成，故这里必在缓冲发完后才可能执行（保序）。
            ws?.send(ByteString.of(*chunk))
        }
    }

    override fun end() {
        if (finished) return
        if (!sessionStarted) { endRequested = true; Log.d("voice", "yb end-before-started (deferred)"); return }
        sendEnd()
    }

    override fun close() {
        finished = true // 主动关闭：置位，忽略后续 onClosed/onFailure（防冒 Failed）
        ws?.close(1000, "bye")
        ws = null
    }

    private fun onText(text: String) {
        // 会话已结束（done 或主动 close）后服务端可能还补发错误帧（如取消会话的 asr_voice_timeout）：
        // 直接忽略，不再冒 Failed（否则 log 会一直出现"failed: asr_voice_timeout"）。
        if (finished) { Log.d("voice", "yb recv after finish, ignore"); return }
        val o = try { JSONObject(text) } catch (e: Exception) {
            Log.w("voice", "yb parse err: ${e.message}"); return
        }
        val ev = o.optString("event")
        Log.d("voice", "yb recv event=${ev.ifEmpty { "code" + o.optInt("code") }}")
        when (ev) {
            "asr.started" -> {
                // 原子补发：锁内置 started + 整段发缓冲帧（sendAudio 在此期间阻塞，不会直发 live 帧插队），
                //   保证缓冲帧严格先于后续 live 帧（保序），避免补发线程与 pump 并发交错乱序丢字。
                synchronized(pendingLock) {
                    sessionStarted = true
                    while (pending.isNotEmpty()) ws?.send(ByteString.of(*pending.removeFirst()))
                }
                started.complete(Unit); listener?.invoke(AsrEvent.Started)
                if (endRequested) { Log.d("voice", "yb end after flush -> asr.end"); sendEnd() }
            }
            "asr.result" -> { // 流式中间结果（text 为累计全文，逐次替换）
                val t = o.optJSONObject("result")?.optString("text").orEmpty()
                if (t.isNotEmpty()) listener?.invoke(AsrEvent.Result(t, interim = true))
            }
            "asr.done" -> { // 最终整句
                finished = true
                val t = o.optJSONObject("result")?.optString("text").orEmpty()
                if (t.isNotEmpty()) listener?.invoke(AsrEvent.Result(t, interim = false))
                listener?.invoke(AsrEvent.Ended)
            }
            // asr.costs（统计）等其他帧忽略。
        }
        // 服务端错误帧：{"code":1009,"message":"asr_voice_timeout",...}（无 event 字段）。
        if (o.has("code")) {
            finished = true
            started.completeExceptionally(IllegalStateException(o.optString("message", "服务端错误")))
            listener?.invoke(AsrEvent.Failed(o.optInt("code"), o.optString("message", "服务端错误")))
        }
    }

    private fun buildStart() = JSONObject().apply {
        put("voice_id", voiceId)
        put("model_type", "1001")
        put("event", "asr.start")
        put("session_id", sessionId)
        put("enable_audio_archive", false)
    }.toString()

    private fun sendEnd() {
        val o = JSONObject().apply {
            put("voice_id", voiceId)
            put("event", "asr.end")
            put("session_id", sessionId)
        }
        ws?.send(o.toString())
    }

    companion object {
        /** 伪造 uin：服务端不校验（实测），仅占位。 */
        private const val FAKE_UIN = "de5ed60af11f4892a01994a46fe2b076"

        /** 握手前缓冲上限：15s（750 帧），超出丢最旧。 */
        private const val MAX_PENDING_FRAMES = 750

        private val sharedHttp: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }

        private val rng = java.util.Random()

        /** 短随机 ID（session_id，服务端不校验内容）。 */
        private fun randomId(len: Int): String {
            val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
            return (1..len).map { chars[rng.nextInt(chars.length)] }.joinToString("")
        }
    }
}
