// MainActivity.kt — 启动页（Compose）：引导启用输入法 + IME 测试输入框 + app 状态栏。
//   旧 librime 冒烟壳已废弃。状态栏（IME 引擎状态，web 顶栏 status 线）经 ImeStatusBus 订阅，
//   显示在 app 而非键盘里（web 蓝本同：状态线在 editor 上方）。
package com.xna.lattice

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 用户设置（开关等）载入总线：幂等；IME 服务 onCreate 也会调。
        ImeSettings.load(this)
        setContent { AppScreen() }
    }
}

@Composable
fun AppScreen() {
    val context = LocalContext.current
    // 自动更新（release-only）：打开即联网检查；发现新版本弹提示，确认下载并调系统安装器。
    var updateMeta by remember { mutableStateOf<UpdateMeta?>(null) }
    var downloading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) {
        val m = Updater.checkForUpdate(context)
        if (m != null) updateMeta = m
    }
    MaterialTheme(darkColorScheme()) {
        Column(
            Modifier.fillMaxSize().background(Color.Black).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("晶格输入法\n（九键双拼 · Compose 复刻）", fontSize = 18.sp)
            Button(
                onClick = {
                    // 已启用 → 直接弹输入法切换器（同键盘切换按钮）；未启用 → 跳系统设置启用。
                    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                    if (imm.enabledInputMethodList.any { it.packageName == context.packageName }) {
                        imm.showInputMethodPicker()
                    } else {
                        context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("启用 / 切换输入法") }
            Button(
                onClick = { ImeStatusBus.resetUser.value++ },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("清用户词") }
            // 「切换输入法」图标开关（持久化，默认关；键盘 nav 空白区显示）。
            // 读写总线状态：IME 窗口（LatticeImeRoot）同订阅，改动即时响应、无需重开键盘。
            val showImeSwitch by ImeStatusBus.showImeSwitch
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("显示键盘切换按钮", fontSize = 14.sp)
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = showImeSwitch,
                    onCheckedChange = { ImeSettings.setShowImeSwitch(context, it) },
                )
            }
            Text("启用后，在任意输入框长按选择「晶格输入法」。\n下方输入框可测试九键双拼。", fontSize = 14.sp)
            // 状态栏：IME 引擎状态（web 顶栏 status 线；IME 九键经 ImeStatusBus 发布，空则隐藏）。
            if (ImeStatusBus.text.value.isNotEmpty()) {
                Text(
                    ImeStatusBus.text.value,
                    fontSize = 9.sp,
                    color = Color(0xFF8A8A90),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            var text by remember { mutableStateOf("") }
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text("在这里测试九键双拼输入") },
                modifier = Modifier.fillMaxWidth(),
            )
            // 下载中提示（系统安装器拉起后自动消失）。
            if (downloading) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在下载更新…", fontSize = 14.sp)
                }
            }
        }
        // 发现新版本：提示下载安装（release-only 才可能触发，debug 永远为 null）。
        updateMeta?.let { meta ->
            AlertDialog(
                onDismissRequest = { updateMeta = null },
                title = { Text("发现新版本") },
                text = {
                    Text("当前 v${currentVersionName(context)}，最新 v${meta.versionName}。\n下载后系统会提示安装。")
                },
                confirmButton = {
                    TextButton(onClick = {
                        // Android 8+ 需授予「安装未知应用」：未授予则引导到系统设置。
                        if (Build.VERSION.SDK_INT >= 26 && !context.packageManager.canRequestPackageInstalls()) {
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                    Uri.parse("package:${context.packageName}"),
                                )
                            )
                            updateMeta = null
                            return@TextButton
                        }
                        updateMeta = null
                        downloading = true
                        scope.launch {
                            Updater.downloadAndInstall(context, meta)
                            downloading = false
                        }
                    }) { Text("下载安装") }
                },
                dismissButton = {
                    TextButton(onClick = { updateMeta = null }) { Text("取消") }
                },
            )
        }
    }
}

/** 当前已装版本名（读不到时返回空串）。 */
private fun currentVersionName(context: Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
} catch (_: Exception) {
    ""
}
