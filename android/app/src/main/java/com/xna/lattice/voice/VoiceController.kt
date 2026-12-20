// VoiceController.kt — 语音输入控制器：状态机 Idle/Listening/Finishing。
//   点「语音」→ 用到再申请权限 → 起 mic（或实验文件源）→ ASR（豆包/元宝，见设置）→ 结果 commitText 上屏。
//   中间结果实时显示（VoicePanel 观察 interim/state/error），最终结果整段上屏。
package com.xna.lattice.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.xna.lattice.ui.NineKeyHost
import com.xna.lattice.ImeStatusBus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

enum class VoiceState { Idle, Listening, Finishing }

/** 语音输入控制器（IME 服务持有，传入 Compose 根；UI 观察 state/interim/error/displayText）。 */
class VoiceController(
    private val context: Context,
    private val host: NineKeyHost,
    private val scope: CoroutineScope,
) {
    var state by mutableStateOf(VoiceState.Idle); private set
    var interim by mutableStateOf(""); private set
    var error by mutableStateOf<String?>(null); private set
    /** 预览卡显示文本：已确认 final + 当前 interim 拼接（识别结果可视化；onEvent 时更新）。 */
    var displayText by mutableStateOf(""); private set

    private var cfg: VoiceConfig? = null
    private var client: AsrClient? = null
    private var mic: MicCapture? = null
    private var pumpJob: Job? = null
    /** 语音期间暂停其它媒体（音频焦点）。 */
    private val mediaPauser = MediaPauser(context)
    /** 本次会话「上屏后动作」（回车/点发送/无）：stop(onCommitted) 传入，commitFinal 提交文本后调用一次。 */
    private var pendingCommitted: (() -> Unit)? = null
    private val finalText = StringBuilder()

    /** 点「语音」：Idle 开始 / Listening 结束 / Finishing 忽略。 */
    fun toggle() {
        when (state) {
            VoiceState.Idle -> start()
            // 语音面板停止：跟随「自动回车」开关（回车=performImeAction；关闭=仅上屏）。
            VoiceState.Listening -> stop { if (ImeStatusBus.voiceAutoEnter.value) host.performImeAction() }
            VoiceState.Finishing -> Unit
        }
    }

    fun clearError() { error = null }

    /** 实验用：直接流一个 WAV/PCM 文件（跳过 mic，验证 ASR 链路；不走权限）。 */
    fun startFile(path: String) {
        if (state != VoiceState.Idle) return
        doStart(File(path))
    }

    /** 键盘收起/输入框切换时调用：中止会话，不上屏。 */
    fun cancel() {
        if (state == VoiceState.Idle) return
        Log.d("voice", "voice cancel")
        finishNow()
    }

    fun start() {
        if (state != VoiceState.Idle) return // 已在听/收尾：忽略（PTT 与语音面板共用，防重复触发）
        if (hasMicPermission()) { doStart(null); return }
        error = null
        scope.launch {
            val granted = VoicePerm.launch(context).await()
            if (granted) { if (state == VoiceState.Idle) doStart(null) }
            else error = "需要麦克风权限"
        }
    }

    private fun doStart(file: File?) {
        val provider = ImeStatusBus.voiceProvider.value
        Log.d("voice", "voice start file=${file != null} provider=$provider")
        val cl = createClient(provider)
        if (cl == null) { error = "缺少 voice/session.json 配置"; return }
        error = null // 新会话：清上次错误（面板状态条不残留）
        finalText.setLength(0)
        interim = ""
        displayText = ""
        state = VoiceState.Listening
        mediaPauser.pause() // 听音开始：暂停正在播放的音乐/视频（结束回 Idle 恢复）
        client = cl
        cl.listener = { ev -> scope.launch { onEvent(ev) } }
        cl.connect()
        pumpJob = scope.launch(Dispatchers.IO) {
            // 采集与握手并行（两供应商一致）：麦克风立刻开录，握手完成前的音频由客户端缓冲、
            //   started 后补发。豆包实测握手偶发 5.6s、元宝 <1s，但若等握手再开麦，开头 1-2 字会被吞
            //   （用户先说话、麦未开）；缓冲补发保证开头不丢。
            val src = launch { if (file != null) pumpFile(file) else pumpMic() }
            if (!awaitStartedOrFail(cl)) return@launch
            src.join()
        }
    }

    /** 等会话启动；失败/超时给出提示并收尾（返回 false，调用方应停止后续）。 */
    private suspend fun awaitStartedOrFail(cl: AsrClient): Boolean {
        if (cl.awaitStarted()) return true
        Log.d("voice", "voice awaitStarted false err=${error ?: "timeout/conn"}")
        if (state != VoiceState.Idle) {
            if (error == null) error = "语音连接失败"
            finishNow()
        }
        return false
    }

    /** 按供应商建客户端：元宝无需配置；豆包需 voice/session.json（缺失返回 null）。 */
    private fun createClient(provider: VoiceProvider): AsrClient? = when (provider) {
        VoiceProvider.YUANBAO -> YuanbaoClient()
        VoiceProvider.DOUBAO -> {
            val c = cfg ?: VoiceConfig.load(context).also { cfg = it }
            if (c == null) null else DoubaoClient(c)
        }
    }

    private suspend fun pumpMic() {
        if (state != VoiceState.Listening) return
        val m = MicCapture { frame -> client?.sendAudio(frame) }
        mic = m
        if (!m.start()) {
            m.stop(); error = "麦克风启动失败"; finishNow(); return
        }
        // 服务端 voice_max_seconds=25：到时自动收尾（VAD 静音也会提前断句）；stop()/cancel() 置状态退出。
        while (state == VoiceState.Listening) delay(500)
        // stop()/cancel() 可能在本线程赋值 mic 之前就执行过（那时 mic=null），这里补一次释放（幂等）。
        m.stop()
        if (mic === m) mic = null
    }

    private suspend fun pumpFile(file: File) {
        val bytes = runCatching { file.readBytes() }.getOrElse {
            error = "读音频文件失败: ${file.name}"; finishNow(); return
        }
        val pcm = parseWav(bytes) ?: bytes
        var off = 0
        var frames = 0
        while (off < pcm.size && state == VoiceState.Listening) {
            val n = minOf(MicCapture.FRAME_BYTES, pcm.size - off)
            client?.sendAudio(pcm.copyOfRange(off, off + n))
            off += n
            frames++
            delay(20)
        }
        Log.d("voice", "pumpFile done off=$off size=${pcm.size} frames=$frames state=$state")
        if (state == VoiceState.Listening) stop()
    }

    private fun onEvent(ev: AsrEvent) {
        when (ev) {
            is AsrEvent.Result -> {
                if (ev.interim) {
                    interim = ev.text
                } else {
                    // 服务端对同一段会连发多个 final（词修正/加标点/累计全文），以最后一个为准（替换）。
                    finalText.setLength(0)
                    finalText.append(ev.text)
                    interim = ""
                }
                displayText = finalText.toString() + interim
            }
            is AsrEvent.Ended -> { Log.d("voice", "SessionFinished"); commitFinal() }
            is AsrEvent.Failed -> { Log.e("voice", "failed: ${ev.msg}"); error = ev.msg; finishNow() }
            is AsrEvent.Started -> Unit
        }
    }

    /** 结束并上屏（停止采集、发 EndASR，等服务端收尾后 commitFinal）。
     *  onCommitted：文本 commitText 之后调用（null=仅上屏）。PTT 松手传 null；下滑按场景传
     *  点发送（微信）或上屏回车；语音面板由 toggle 内部传「跟随自动回车开关」。 */
    fun stop(onCommitted: (() -> Unit)? = null) {
        if (state != VoiceState.Listening) return
        Log.d("voice", "voice stop -> EndASR onCommitted=${onCommitted != null}")
        pendingCommitted = onCommitted
        state = VoiceState.Finishing
        mic?.stop(); mic = null
        client?.end()
    }

    private fun commitFinal() {
        val t = finalText.toString().ifEmpty { interim }
        Log.d("voice", "commitFinal: '$t'")
        client?.close(); client = null
        pumpJob?.cancel(); pumpJob = null
        mic?.stop(); mic = null
        state = VoiceState.Idle
        mediaPauser.resume()
        interim = ""
        if (t.isNotEmpty()) {
            host.commitText(t)
            // 上屏后动作：由调用点决定（PTT 松手=null 仅上屏 / 下滑=点发送或回车 / 面板=跟随自动回车）。
            pendingCommitted?.invoke()
            pendingCommitted = null
        } else {
            error = "未识别到内容"
        }
        pendingCommitted = null
    }

    /** 失败/取消路径：清理，不回上屏（预览卡也清空，回到引导态）。 */
    private fun finishNow() {
        Log.d("voice", "voice finishNow (close)")
        // 优雅收尾：先发 asr.end/EndASR 再关连接（否则服务端把取消的会话当残留，
        //   十几秒后补 code1009 asr_voice_timeout；正常失败路径 end() 因 finished 已置位自然为空操作）。
        client?.end()
        client?.close(); client = null
        pumpJob?.cancel(); pumpJob = null
        mic?.stop(); mic = null
        state = VoiceState.Idle
        mediaPauser.resume()
        interim = ""
        displayText = ""
        pendingCommitted = null
    }

    private fun hasMicPermission() =
        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    /** WAV 解析：riff/wave → 找 data 块（跳过 fmt 头，假设 16k/16bit/mono）；非 WAV 按裸 PCM 读。 */
    private fun parseWav(b: ByteArray): ByteArray? {
        if (b.size < 44 || b[0] != 'R'.code.toByte() || b[1] != 'I'.code.toByte()) return null
        var off = 12
        while (off + 8 <= b.size) {
            val id = String(b, off, 4)
            val len = ((b[off + 4].toInt() and 0xff) or ((b[off + 5].toInt() and 0xff) shl 8) or
                ((b[off + 6].toInt() and 0xff) shl 16) or ((b[off + 7].toInt() and 0xff) shl 24))
            if (id == "data") return b.copyOfRange(off + 8, minOf(off + 8 + len, b.size))
            off += 8 + len + (len and 1)
        }
        return null
    }
}

/** 用到再申请麦克风权限：IME 是 Service，不能直接 requestPermissions → 拉起透明 PermissionActivity。 */
object VoicePerm {
    @Volatile private var deferred: CompletableDeferred<Boolean>? = null

    /** 拉起权限页并挂起等结果（同进程回调）。 */
    fun launch(context: Context): CompletableDeferred<Boolean> {
        val d = CompletableDeferred<Boolean>()
        deferred = d
        context.startActivity(
            Intent(context, PermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        return d
    }

    /** PermissionActivity 回传。 */
    fun deliver(granted: Boolean) {
        deferred?.complete(granted)
        deferred = null
    }
}
