// Updater.kt — 应用内自动更新（仅 release 构建生效）：联网查 GitHub Pages metadata.json，
//   发现新 versionCode 则从 GitHub Release 下载 APK（cacheDir/updates/）并调系统安装器（FileProvider 分享）。
//   元数据站点 = https://xna00.github.io/LatticeIME/（CI 写 metadata.json）；
//   APK 在 GitHub Release（tag = v<versionCode>），国内直连慢，下载走公共代理池，失败逐个回退。
//   下载与安装分离：UpdateManager 负责调度/状态/通知，Updater 只做「查版本 + 下载 + 拉起安装器」。
//   网络统一用 okhttp（语音 WebSocket 已引入，无新依赖）。
package com.xna.lattice.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.xna.lattice.BuildConfig
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request

/** GitHub Pages 元数据（CI 生成）：versionCode 单调递增（epoch 秒），fileName = lattice-<code>.apk。 */
@Serializable
data class UpdateMeta(
    val versionCode: Long,
    val versionName: String,
    val fileName: String,
    val releaseNotes: String? = null,
)

object Updater {
    private const val BASE = "https://xna00.github.io/LatticeIME"
    private const val META_URL = "$BASE/metadata.json"
    private const val RELEASE = "https://github.com/xna00/LatticeIME/releases/download"
    // releases/latest 自动指向最新 release，无需知道 tag；metadata.json 作为 asset 走代理池国内可达。
    private const val RELEASE_LATEST_META = "https://github.com/xna00/LatticeIME/releases/latest/download/metadata.json"

    /** APK 下载前缀池：公共 gh 代理（整条 URL 拼在后面），最后回退直连。
     *  下载前并发探测各代理耗时，按最快优先（自适应当天网络，不固定顺序）；全失败回退本顺序。
     *  2026-12-03 实测（未缓存区间、与直连逐字节比对）：proxy.vvvv.ee 1.9MB/s、
     *  cors.isteed.cc 1.76MB/s、ghfile.geekertao.top 579KB/s；gh-proxy.com 当年实测仅 61KB/s
     *  曾淘汰，但有的网络很快，且探测会自动按速排名，故加回池里（慢时自然排后）。 */
    private val PROXY_PREFIXES =
        listOf("https://proxy.vvvv.ee/", "https://cors.isteed.cc/", "https://ghfile.geekertao.top/", "https://gh-proxy.com/", "")

    private val client = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    /** 探测专用 client：短超时（只测连通/速度，不让死代理卡住下载选路）。 */
    private val probeClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    /** 当前已装版本 code（longVersionCode，minSdk 29 ≥ API 28 可用）。 */
    fun currentVersionCode(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    /**
     * 检查更新：返回 versionCode 更大者；无更新/网络失败/解析失败返回 null。
     * 元数据优先取 Release asset（releases/latest/download/metadata.json，经代理池国内可达，
     * 与 APK 同链路）；GitHub Pages 直连兜底（旧部署/代理未收录时）。
     * 仅 release：debug 直接跳过（不联网、不打扰）；force=true 供调试广播强制走通（跳过 debug 限制与版本比较）。
     */
    suspend fun checkForUpdate(context: Context, force: Boolean = false): UpdateMeta? = withContext(Dispatchers.IO) {
        if (BuildConfig.DEBUG && !force) return@withContext null
        val meta = PROXY_PREFIXES.firstNotNullOfOrNull { fetchMetadata(it + RELEASE_LATEST_META) }
            ?: fetchMetadata(META_URL)
        if (meta != null && (force || meta.versionCode > currentVersionCode(context))) meta else null
    }

    /** GET 一个 metadata.json 并解析；失败返回 null（静默，交由上层按无更新处理）。 */
    private fun fetchMetadata(url: String): UpdateMeta? = try {
        json.decodeFromString<UpdateMeta>(
            client.newCall(Request.Builder().url(url).build()).execute().use { resp ->
                resp.body?.string() ?: ""
            }
        )
    } catch (_: Exception) {
        null
    }

    /** 探测代理下载速度：Range 取 64KB（与正式下载同链路），返回耗时 ms；失败/超时返回 null。 */
    private fun probeProxy(prefix: String, asset: String): Long? = try {
        val req = Request.Builder()
            .url(prefix + asset)
            .header("Range", "bytes=0-65535")
            .build()
        val t0 = System.nanoTime()
        val ok = probeClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use false
            resp.body?.byteStream()?.use { s ->
                val buf = ByteArray(8192)
                var read = 0
                while (read < 65536) {
                    val n = s.read(buf)
                    if (n < 0) break
                    read += n
                }
            }
            true
        }
        if (ok) (System.nanoTime() - t0) / 1_000_000 else null
    } catch (_: Exception) {
        null
    }

    /** APK 缓存文件（cacheDir/updates/<fileName>）。 */
    fun apkFile(context: Context, meta: UpdateMeta): File =
        File(File(context.cacheDir, "updates").apply { mkdirs() }, meta.fileName)

    /**
     * 下载 APK（解压 .br）到 cacheDir/updates/，带进度回调（0..1；负 = 未知长度）。
     * 地址 = GitHub Release asset；先并发探测各代理选最快，失败按速度回退，全失败返回 false；取消则删残留并抛出。
     */
    suspend fun downloadApk(
        meta: UpdateMeta,
        apk: File,
        onProgress: (Float) -> Unit = {},
    ): Boolean = withContext(Dispatchers.IO) {
        val asset = "$RELEASE/v${meta.versionCode}/${meta.fileName}.br"
        // 清理旧版本 APK 缓存（保留本次文件名），防止 updates/ 无限堆积占存储（实测可积 2.4GB+）。
        apk.parentFile?.listFiles()?.forEach { if (it.isFile && it.name != apk.name) it.delete() }
        // 下载前并发探测各代理耗时（Range 64KB，与正式下载同链路），按最快优先；全失败回退固定顺序。
        val order = coroutineScope {
            PROXY_PREFIXES.map { prefix -> async { prefix to probeProxy(prefix, asset) } }.awaitAll()
        }.mapNotNull { (p, ms) -> if (ms != null) p to ms else null }
            .sortedBy { it.second }
            .map { it.first }
            .ifEmpty { PROXY_PREFIXES }
        Log.i("LatticeUpdate", "代理选路: ${order.map { it.ifEmpty { "直连" } }.joinToString(" > ")}")
        for (prefix in order) {
            try {
                ensureActive()
                client.newCall(Request.Builder().url(prefix + asset).build()).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val body = resp.body ?: error("empty body")
                    val total = body.contentLength()
                    // 在 brotli 解压前计数压缩流已读字节 → 进度与 .br 长度对应（≠ APK 大小）。
                    val counting = CountingInputStream(body.byteStream()) { done ->
                        onProgress(if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f)
                    }
                    apk.outputStream().use { out ->
                        org.brotli.dec.BrotliInputStream(counting).use { br ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                ensureActive()
                                val n = br.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                            }
                        }
                    }
                }
                onProgress(1f)
                return@withContext true
            } catch (e: kotlinx.coroutines.CancellationException) {
                apk.delete()
                throw e
            } catch (_: Exception) {
                apk.delete() // 清残留，换下一个源
            }
        }
        false
    }

    /** 用系统安装器安装已下载 APK（ACTION_VIEW + FileProvider）。返回 true 表示已拉起安装器。 */
    suspend fun install(context: Context, meta: UpdateMeta): Boolean {
        val apk = apkFile(context, meta)
        if (!apk.exists() || apk.length() == 0L) return false
        val uri: Uri = try {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
        } catch (_: Exception) {
            return false
        }
        return try {
            withContext(Dispatchers.Main) {
                val intent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    /** 计数输入流：统计已读字节（用于进度）。 */
    private class CountingInputStream(
        private val source: InputStream,
        private val onCount: (Long) -> Unit,
    ) : InputStream() {
        private var count = 0L
        override fun read(): Int = source.read().also { if (it >= 0) bump(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int =
            source.read(b, off, len).also { if (it > 0) bump(it) }
        override fun close() = source.close()
        private fun bump(n: Int) {
            count += n
            onCount(count)
        }
    }
}
