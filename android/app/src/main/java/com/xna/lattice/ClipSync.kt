// ClipSync.kt — 剪贴板多设备同步：mDNS 发现局域网电脑端 clip-sync 服务，按设备授权后复制内容同步过去。
//   设备标识 = mDNS 实例名（电脑端用 os.hostname()，每台电脑唯一）；首次发现 → 回调 IME 弹窗询问一次。
//   未应答视为未授权且不再询问（可在设置页手动开启）；复制时向所有「已允许」设备各发一次 POST。
//   失败静默（fire-and-forget，不崩、不阻塞剪贴板入历史）；仅 debug 日志记录错误。
package com.xna.lattice

import android.content.Context
import android.content.SharedPreferences
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** 发往电脑端的剪贴板 payload（type 显式传入，避免 encodeDefaults=false 省略默认字段）。 */
@Serializable
internal data class ClipPayload(val type: String, val text: String)

/** 序列化剪贴板 payload（纯 JVM，可单测）：交给 kotlinx.serialization 转义，不手写 JSON。 */
internal fun encodeClipPayload(text: String): String =
    Json.encodeToString(ClipPayload("text", text))

object ClipSync {
    /** 电脑端 mDNS 服务类型（对应 server.ts 广告 _lattice-clip._tcp.local:8977）。 */
    private const val SERVICE_TYPE = "_lattice-clip._tcp."
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val PREF_KEY = "clipDevices"

    /** 已发现设备（Compose 状态：设置页设备列表直接观察；IME/服务同进程共享）。 */
    @Serializable
    data class Device(
        /** mDNS 实例名 = 电脑端计算机名（设备唯一标识，也是持久化主键）。 */
        val name: String,
        /** 本次运行解析到的地址（不持久化：旧地址可能已失效/被别的机器复用，只在发现后有效）。 */
        @Transient val host: String = "",
        @Transient val port: Int = 0,
        /** 是否允许向此设备同步（设置页开关；默认未授权）。 */
        val enabled: Boolean = false,
    )

    val devices = mutableStateOf<List<Device>>(emptyList())

    /** 发现新设备回调（主线程）；IME 服务设置 → 弹授权窗。可与主线程直接建 UI。 */
    @Volatile
    var onNewDevice: ((Device) -> Unit)? = null

    /** 共享 client：连接池复用，避免每次复制新建线程；进程存活无需 shutdown。 */
    private val http = OkHttpClient()
    private val main = Handler(Looper.getMainLooper())
    private val json = Json { ignoreUnknownKeys = true }

    private var prefs: SharedPreferences? = null
    private var started = false
    private var loaded = false

    /** 去重：系统文本分类会把同一 clip 再广播一次（AOSP 行为）。
     *  ClipDescription.timestamp 在 setPrimaryClip 时写入、分类回写不变 → (文本, 时间戳) 相同即同一 clip。 */
    @Volatile private var lastText: String? = null
    @Volatile private var lastTs = 0L

    /** 仅载入持久化设备表（app 设置页用；不启动 mDNS 发现）。幂等。 */
    fun load(context: Context) {
        if (loaded) return
        loaded = true
        prefs = context.getSharedPreferences(ImeSettings.PREFS_NAME, Context.MODE_PRIVATE)
        devices.value = decode(prefs?.getString(PREF_KEY, null))
    }

    /** 服务启动时调用一次：载入设备表 + 启动 mDNS 发现（异步），解析局域网电脑端 clip-sync。 */
    fun init(context: Context) {
        if (started) return
        started = true
        load(context)
        // 某些设备 NIC 默认过滤多播，NSD 收不到响应；强制开启多播（实验期进程持有，需 CHANGE_WIFI_MULTICAST_STATE）。
        runCatching {
            val wm = context.getSystemService(Context.WIFI_SERVICE) as? android.net.wifi.WifiManager
            wm?.createMulticastLock("LatticeClipSync")?.apply { setReferenceCounted(false); acquire() }
        }
        val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onServiceFound(si: NsdServiceInfo) {
                // serviceType 可能为 "_lattice-clip._tcp." 或 "_lattice-clip._tcp.local"（NsdManager 会补 .local），宽松匹配。
                if (!si.serviceType.startsWith("_lattice-clip._tcp")) return
                Log.i("LatticeClipSync", "mDNS 发现: ${si.serviceName}")
                nsd.resolveService(si, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(s: NsdServiceInfo, e: Int) {
                        Log.w("LatticeClipSync", "mDNS 解析失败 code=$e")
                    }
                    override fun onServiceResolved(s: NsdServiceInfo) {
                        val host = s.host?.hostAddress ?: return
                        val name = s.serviceName ?: return
                        // 回调在 NSD 线程：设备表 / 弹窗均切主线程（Compose 状态 + UI）。
                        main.post { upsert(name, host, s.port) }
                    }
                })
            }
            // 设备离线：清空运行期地址（授权结果保留）；下次发现会重新填地址。
            override fun onServiceLost(si: NsdServiceInfo) {
                val name = si.serviceName ?: return
                main.post { clearHost(name) }
            }
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, e: Int) { nsd.stopServiceDiscovery(this) }
            override fun onStopDiscoveryFailed(type: String, e: Int) {}
        }
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    /** 设置是否允许向该设备同步（授权弹窗与设置页开关共用）。
     *  首次发现只询问一次；拒绝/关闭/未应答都保持 false，之后不再询问，可在设置页手动开启。 */
    fun setEnabled(name: String, enabled: Boolean) {
        devices.value = devices.value.map { if (it.name == name) it.copy(enabled = enabled) else it }
        save()
    }

    /** fire-and-forget：文本复制时同步到所有已允许设备（每台各一个 POST）；异常静默。
     *  [timestamp] = 剪贴板描述时间戳（同一 clip 相同），用于过滤文本分类触发的重复回调。 */
    fun send(scope: CoroutineScope, text: String, timestamp: Long) {
        // 系统文本分类回写会对同一 clip 再发一次监听回调：同一 (文本, 时间戳) 只同步一次；
        // 用户重新复制相同文本会得到新时间戳，不会误吞。
        if (text == lastText && timestamp == lastTs) {
            Log.i("LatticeClipSync", "同步跳过：同一剪贴板内容重复回调")
            return
        }
        lastText = text
        lastTs = timestamp
        val targets = devices.value.filter { it.enabled && it.host.isNotEmpty() }
        if (targets.isEmpty()) {
            Log.i("LatticeClipSync", "同步跳过：暂无已允许且已发现的设备")
            return
        }
        scope.launch(Dispatchers.IO) {
            val body = encodeClipPayload(text).toRequestBody(JSON)
            for (d in targets) {
                // IPv6 字面量 URL 需加方括号；IPv4 原样。
                val h = if (d.host.contains(':')) "[${d.host}]" else d.host
                val url = "http://$h:${d.port}/clipboard"
                val ok = runCatching {
                    http.newCall(Request.Builder().url(url).post(body).build()).execute().use { }
                    true
                }.getOrDefault(false)
                Log.i("LatticeClipSync", if (ok) "已同步到 ${d.name}" else "同步到 ${d.name} 失败")
            }
        }
    }

    // ---- 内部 ----

    /** 发现/重新发现设备：新设备立即弹授权（仅一次）；已有设备只更新运行期地址（不落盘）。 */
    private fun upsert(name: String, host: String, port: Int) {
        val cur = devices.value
        val existing = cur.firstOrNull { it.name == name }
        if (existing != null) {
            if (existing.host != host || existing.port != port) {
                devices.value = cur.map { if (it.name == name) it.copy(host = host, port = port) else it }
            }
            return
        }
        val dev = Device(name = name, host = host, port = port)
        devices.value = cur + dev
        save()
        onNewDevice?.invoke(dev) // 每个设备名首次发现时询问一次，之后不再询问
    }

    /** 设备离线：清空地址（不落盘），保留设备条目与授权结果。 */
    private fun clearHost(name: String) {
        val cur = devices.value
        if (cur.none { it.name == name && (it.host.isNotEmpty() || it.port != 0) }) return
        devices.value = cur.map { if (it.name == name) it.copy(host = "", port = 0) else it }
    }

    private fun save() {
        prefs?.edit()?.putString(PREF_KEY, json.encodeToString(devices.value))?.apply()
    }

    private fun decode(s: String?): List<Device> {
        if (s.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<Device>>(s) }.getOrElse { emptyList() }
    }
}
