// StorageDumpReceiver.kt — 存储占用自检（调试）：枚举本应用数据目录文件大小，写清单到外部 files 目录。
//   触发：adb shell am broadcast -a com.xna.lattice.STORAGE_DUMP
//   输出：/sdcard/Android/data/<pkg>/files/storage_dump.txt（shell 可读，无需 root）
//   用途：定位用户数据/缓存异常膨胀（如 cacheDir/updates 残留 APK、clipboard_imgs 堆积、prefs 超长字符串）。
//   说明：exported 接收器仅写应用自身外部目录清单（Android 11+ scoped storage 下他应用读不到），无敏感外泄。
package com.xna.lattice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class StorageDumpReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val sb = StringBuilder()
        sb.append("=== 晶格输入法 存储占用自检 ===\n")
        sb.append("time: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())).append('\n')
        var grand = 0L
        for ((label, root) in listOf(
            "dataDir" to context.dataDir,
            "externalFilesDir" to context.getExternalFilesDir(null),
        )) {
            if (root == null || !root.exists()) { sb.append("[$label] (无)\n\n"); continue }
            sb.append("[$label] ").append(root.path).append('\n')
            val files = mutableListOf<Pair<String, Long>>()
            var total = 0L
            try {
                root.walkTopDown().forEach { f ->
                    if (f.isFile) {
                        val s = try { f.length() } catch (_: Exception) { 0L }
                        total += s
                        files.add(f.path to s)
                    }
                }
            } catch (_: Exception) {
                sb.append("  (遍历中断/权限异常)\n")
            }
            grand += total
            sb.append("  合计: ").append(human(total)).append("  文件数: ").append(files.size).append('\n')
            files.sortedByDescending { it.second }.take(50).forEach { (p, s) ->
                sb.append("    ").append(human(s)).append('\t').append(p).append('\n')
            }
            sb.append('\n')
        }
        sb.append("总计: ").append(human(grand)).append('\n')
        val out = context.getExternalFilesDir(null) ?: return
        out.mkdirs()
        File(out, "storage_dump.txt").writeText(sb.toString())
        Log.i("LatticeStorage", "存储清单已写 ${File(out, "storage_dump.txt").path}（${human(grand)}）")
    }

    private fun human(b: Long): String = when {
        b >= 1L shl 30 -> "%.2f GB".format(b / 1073741824.0)
        b >= 1L shl 20 -> "%.2f MB".format(b / 1048576.0)
        b >= 1L shl 10 -> "%.2f KB".format(b / 1024.0)
        else -> "$b B"
    }

    companion object {
        const val ACTION = "com.xna.lattice.STORAGE_DUMP"
    }
}
