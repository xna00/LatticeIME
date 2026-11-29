// Updater.kt — 应用内自动更新（仅 release 构建生效）：联网查 GitHub Pages metadata.json，
//   发现新 versionCode 则从 GitHub Release 下载 APK（cacheDir/updates/）并调系统安装器（FileProvider 分享）。
//   元数据站点 = https://xna00.github.io/LatticeIME/（CI 写 metadata.json）；
//   APK 在 GitHub Release（tag = v<versionCode>），国内直连慢，下载走公共代理池，失败逐个回退。
package com.xna.lattice

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** GitHub Pages 元数据（CI 生成）：versionCode 单调递增（epoch 秒），fileName = lattice-<code>.apk。 */
@Serializable
data class UpdateMeta(
    val versionCode: Long,
    val versionName: String,
    val fileName: String,
)

object Updater {
    private const val BASE = "https://xna00.github.io/LatticeIME"
    private const val META_URL = "$BASE/metadata.json"
    private const val RELEASE = "https://github.com/xna00/LatticeIME/releases/download"

    /** APK 下载前缀池：公共 gh 代理（整条 URL 拼在后面），最后回退直连。按序尝试。 */
    private val PROXY_PREFIXES =
        listOf("https://gh-proxy.com/", "https://ghfile.geekertao.top/", "")
    private val json = Json { ignoreUnknownKeys = true }

    /** 当前已装版本 code（longVersionCode，minSdk 29 ≥ API 28 可用）。 */
    private fun currentVersionCode(context: Context): Long =
        context.packageManager.getPackageInfo(context.packageName, 0).longVersionCode

    /**
     * 检查更新：GET metadata.json，返回 versionCode 更大者；无更新/网络失败/解析失败返回 null。
     * 仅 release：debug 构建直接跳过（不联网、不打扰）。
     */
    suspend fun checkForUpdate(context: Context): UpdateMeta? = withContext(Dispatchers.IO) {
        if (BuildConfig.DEBUG) return@withContext null
        val current = currentVersionCode(context)
        try {
            val meta = json
                .decodeFromString<UpdateMeta>(URL(META_URL).openConnection().let { c ->
                    (c as HttpURLConnection).run {
                        requestMethod = "GET"
                        connectTimeout = 8000
                        readTimeout = 8000
                        inputStream.bufferedReader().use { it.readText() }
                    }
                })
            if (meta.versionCode > current) meta else null
        } catch (_: Exception) {
            null // 离线/站点不可达/格式异常：静默，不打扰用户
        }
    }

    /**
     * 下载 APK 到 cacheDir/updates/，然后用系统安装器安装（ACTION_VIEW + FileProvider）。
     * 下载地址 = GitHub Release asset，按 PROXY_PREFIXES 顺序逐个尝试，全失败返回 false。
     * 返回 true 表示已拉起安装器；false 表示下载/启动失败。
     */
    suspend fun downloadAndInstall(context: Context, meta: UpdateMeta): Boolean {
        val uri: Uri = try {
            // 下载在 IO 线程；startActivity 切回主线程执行。
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apk = File(dir, meta.fileName)
            if (apk.length() == 0L) apk.delete() // 清掉上次失败的空文件
            if (!apk.exists() && !downloadApk(meta, apk)) return false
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

    /** 按代理池顺序下载 .br 并解压为 APK；任一源成功即返回 true，全失败删除残留并返回 false。 */
    private suspend fun downloadApk(meta: UpdateMeta, apk: File): Boolean =
        withContext(Dispatchers.IO) {
            val asset = "$RELEASE/v${meta.versionCode}/${meta.fileName}.br"
            for (prefix in PROXY_PREFIXES) {
                try {
                    val conn = URL(prefix + asset).openConnection() as HttpURLConnection
                    conn.run {
                        connectTimeout = 15000
                        readTimeout = 15000
                    }
                    conn.inputStream.use { input ->
                        apk.outputStream().use { out ->
                            org.brotli.dec.BrotliInputStream(input).copyTo(out)
                        }
                    }
                    return@withContext true
                } catch (_: Exception) {
                    apk.delete() // 清残留，换下一个源
                }
            }
            false
        }
}
