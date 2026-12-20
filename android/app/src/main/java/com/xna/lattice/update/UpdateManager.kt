// UpdateManager.kt — 应用内更新调度（IME service 驱动）：定时检查 + 后台自动下载 + 通知/弹框呈现。
//   流程：LatticeImeService.onCreate → start() 启动循环（立即 + 每 5 分钟）→ 发现新版本（未忽略/未稍后）
//   → 后台自动下载（进度写 state + 通知）→ 完成 → Ready → 发「就绪」通知（安装/稍后提醒/忽略此版本）
//   + MainActivity 观察 state 弹三按钮框。持久化：ignored_version / later_version + later_at。
//   通知无权限（Android 13+）时降级：仅 MainActivity 弹框兜底。
package com.xna.lattice.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import com.xna.lattice.MainActivity
import com.xna.lattice.R
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

object UpdateManager {
    private const val TAG = "LatticeUpdate"
    private const val PREFS = "update_prefs"
    private const val CHANNEL_ID = "lattice_update"
    private const val NOTIF_ID = 1001
    private const val CHECK_INTERVAL_MS = 5 * 60 * 1000L   // 每 5 分钟
    private const val SNOOZE_MS = 24 * 60 * 60 * 1000L     // 稍后提醒：24h 后再试
    const val EXTRA_SHOW_UPDATE = "show_update"

    /** 更新状态（Compose 观察；MainActivity 据此弹框/进度）。 */
    sealed interface State {
        data object Idle : State
        data class Downloading(val progress: Float) : State  // 0..1；负 = 未知长度
        data class Ready(val meta: UpdateMeta) : State
        data class Failed(val meta: UpdateMeta) : State
    }

    var state by mutableStateOf<State>(State.Idle)
        private set

    private var started = false
    private var job: Job? = null
    /** 进度通知/状态节流：系统按包限流 ~5 次/秒，超出的通知会被丢弃（含「已就绪」）。 */
    private var lastProgressAt = 0L

    // 独立操作作用域（通知动作/安装），不依赖 IME service 存活。
    private val opScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** 启动调度（IME service onCreate 调；幂等）。立即查一次，之后每 CHECK_INTERVAL_MS。 */
    fun start(context: Context, scope: CoroutineScope) {
        if (started) return
        started = true
        ensureChannel(context)
        job = scope.launch {
            Log.i(TAG, "更新调度启动（每 ${CHECK_INTERVAL_MS / 60000} 分钟）")
            while (isActive) {
                checkAndMaybeDownload(context)
                delay(CHECK_INTERVAL_MS)
            }
        }
    }

    /** 停止调度（IME service onDestroy 调）。 */
    fun stop() {
        job?.cancel()
        job = null
        started = false
    }

    /** 进程启动时清空 updates/ 更新缓存（App.onCreate 调；安装成功 → 新进程启动，正好清掉上次残留）。
     *  全清不过滤：误删「已下载待安装」的 APK 无妨——start() 启动即检查，发现新版本自动重下。 */
    fun cleanCache(context: Context) {
        File(context.cacheDir, "updates").listFiles()?.forEach { it.delete() }
    }

    /** 立即检查一次（debug 广播强制走通用）。 */
    suspend fun checkNow(context: Context, force: Boolean = false) = checkAndMaybeDownload(context, force)

    private suspend fun checkAndMaybeDownload(context: Context, force: Boolean = false) {
        Log.i(TAG, "检查更新 (force=$force)")
        val meta = Updater.checkForUpdate(context, force)
        if (meta == null) {
            Log.w(TAG, "checkForUpdate 返回 null")
            return
        }
        if (!force) {
            if (meta.versionCode <= ignoredVersion(context)) {
                Log.i(TAG, "跳过：v${meta.versionCode} 已忽略")
                return
            }
            if (meta.versionCode == laterVersion(context) &&
                System.currentTimeMillis() < laterAt(context) + SNOOZE_MS
            ) {
                Log.i(TAG, "跳过：v${meta.versionCode} 稍后提醒冷却中")
                return
            }
        }
        val apk = Updater.apkFile(context, meta)
        if (apk.exists() && apk.length() > 0) { ready(context, meta); return } // 已下载好
        Log.i(TAG, "开始下载 v${meta.versionCode} ${meta.fileName}")
        state = State.Downloading(0f)
        postProgress(context, meta, 0f)
        lastProgressAt = SystemClock.elapsedRealtime()
        val ok = Updater.downloadApk(meta, apk) { p ->
            // 固定 1s 一次：压缩流每读一块就回调（万级/次），逐条 notify 会触发系统包级限流并丢弃后续通知
            //   （含 ready 那条），表现为「卡在 100%、安装通知迟到」。节流后余量足够，ready 立即生效。
            val now = SystemClock.elapsedRealtime()
            if (now - lastProgressAt < 1000) return@downloadApk
            lastProgressAt = now
            state = State.Downloading(p)
            postProgress(context, meta, p)
        }
        if (ok) ready(context, meta) else fail(context, meta)
    }

    private fun ready(context: Context, meta: UpdateMeta) {
        state = State.Ready(meta)
        prefs(context).edit().remove("later_version").remove("later_at").apply()
        Log.i(TAG, "下载完成 v${meta.versionCode}，就绪")
        postReady(context, meta)
    }

    private fun fail(context: Context, meta: UpdateMeta) {
        state = State.Failed(meta)
        Log.w(TAG, "下载失败 v${meta.versionCode}")
    }

    // ---- 三按钮动作（通知 action / 弹框按钮） ----

    /** 安装：Android 8+ 需「安装未知应用」权限，未授予则引导到系统设置；否则拉起系统安装器。 */
    fun install(context: Context) {
        val meta = (state as? State.Ready)?.meta ?: return
        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
            Log.i(TAG, "未授权安装未知应用，跳系统设置")
            try {
                context.startActivity(
                    Intent(
                        android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        android.net.Uri.parse("package:${context.packageName}"),
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {}
            return
        }
        opScope.launch {
            Log.i(TAG, "点安装 v${meta.versionCode}")
            val ok = Updater.install(context, meta)
            if (ok) {
                state = State.Idle
                cancelNotification(context)
            } else {
                Log.w(TAG, "拉起安装器失败")
            }
        }
    }

    /** 稍后提醒：记录版本 + 时间戳，24h 后再自动下载。 */
    fun snooze(context: Context) {
        val meta = (state as? State.Ready)?.meta ?: return
        prefs(context).edit()
            .putLong("later_version", meta.versionCode)
            .putLong("later_at", System.currentTimeMillis())
            .apply()
        state = State.Idle
        cancelNotification(context)
        Log.i(TAG, "稍后提醒 v${meta.versionCode}（24h 后再试）")
    }

    /** 忽略此版本：以后检查跳过该 versionCode（出新版本会再提示）。 */
    fun ignore(context: Context) {
        val meta = (state as? State.Ready)?.meta ?: return
        prefs(context).edit().putLong("ignored_version", meta.versionCode).apply()
        state = State.Idle
        cancelNotification(context)
        Log.i(TAG, "忽略 v${meta.versionCode}")
    }

    // ---- 持久化 ----

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun ignoredVersion(context: Context) = prefs(context).getLong("ignored_version", 0L)
    private fun laterVersion(context: Context) = prefs(context).getLong("later_version", 0L)
    private fun laterAt(context: Context) = prefs(context).getLong("later_at", 0L)

    // ---- 通知 ----

    private fun ensureChannel(context: Context) {
        nm(context).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "应用更新", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private fun canNotify(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun postProgress(context: Context, meta: UpdateMeta, progress: Float) {
        if (!canNotify(context)) return
        val pct = if (progress >= 0f) (progress * 100).toInt().coerceIn(0, 100) else null
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_update)
            .setContentTitle("正在下载更新")
            .setContentText(if (pct != null) "新版本 v${meta.versionName} · $pct%" else "新版本 v${meta.versionName}")
            .setOngoing(true)
            .setOnlyAlertOnce(true) // 进度更新不重复响铃/振动（1s 一条仍可能触发，部分机型会吵）
            .setProgress(if (pct != null) 100 else 0, pct ?: 0, pct == null)
            .build()
        try { nm(context).notify(NOTIF_ID, notif) } catch (_: Exception) {}
    }

    private fun postReady(context: Context, meta: UpdateMeta) {
        if (!canNotify(context)) return
        val body = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                putExtra(EXTRA_SHOW_UPDATE, true)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notes = meta.releaseNotes?.takeIf { it.isNotBlank() } ?: "点击安装，或稍后提醒"
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_update)
            .setContentTitle("新版本 v${meta.versionName} 已就绪")
            .setContentText(notes)
            .setStyle(NotificationCompat.BigTextStyle().bigText(notes))
            .setContentIntent(body)
            .setAutoCancel(true)
            .addAction(0, "安装", action(context, UpdateReceiver.ACTION_INSTALL))
            .addAction(0, "稍后提醒", action(context, UpdateReceiver.ACTION_LATER))
            .addAction(0, "忽略此版本", action(context, UpdateReceiver.ACTION_IGNORE))
            .build()
        try { nm(context).notify(NOTIF_ID, notif) } catch (_: Exception) {}
    }

    private fun action(context: Context, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            context, action.hashCode(),
            Intent(context, UpdateReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun cancelNotification(context: Context) {
        try { nm(context).cancel(NOTIF_ID) } catch (_: Exception) {}
    }

    private fun nm(context: Context): NotificationManager =
        context.getSystemService(NotificationManager::class.java)
}
