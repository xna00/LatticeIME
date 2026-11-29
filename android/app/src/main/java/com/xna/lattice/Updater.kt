// Updater.kt — 应用内自动更新（仅 release 构建生效）：联网查 GitHub Pages metadata.json，
//   发现新 versionCode 则下载 APK（cacheDir/updates/）并调系统安装器（FileProvider 分享）。
//   站点 = https://xna00.github.io/LatticeIME/（CI 构建时写 metadata.json + downloads/<fileName>）。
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
    private const val DOWNLOAD_URL = "$BASE/downloads/"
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
     * 返回 true 表示已拉起安装器；false 表示下载/启动失败。
     */
    suspend fun downloadAndInstall(context: Context, meta: UpdateMeta): Boolean {
        val uri: Uri = try {
            // 下载在 IO 线程；startActivity 切回主线程执行。
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apk = File(dir, meta.fileName)
            val conn = URL(DOWNLOAD_URL + meta.fileName).openConnection() as HttpURLConnection
            conn.run {
                connectTimeout = 15000
                readTimeout = 15000
            }
            conn.inputStream.use { input ->
                apk.outputStream().use { out -> input.copyTo(out) }
            }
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
}
