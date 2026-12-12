// MainActivity.kt — 启动页（Compose）：引导启用输入法 + IME 测试输入框 + app 状态栏。
//   旧 librime 冒烟壳已废弃。状态栏（IME 引擎状态，web 顶栏 status 线）经 ImeStatusBus 订阅，
//   显示在 app 而非键盘里（web 蓝本同：状态线在 editor 上方）。
//   沉浸式：品牌墨黑底延伸到系统栏（enableEdgeToEdge），内容经 statusBarsPadding 避开状态栏。
package com.xna.lattice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.xna.lattice.update.UpdateManager

// 品牌色（与应用图标一致：墨黑底 + 深色分隔 + 灰次要文字）。
private val BrandBg = Color(0xFF16181D)
private val BrandDivider = Color(0xFF2A2D33)
private val BrandGray = Color(0xFF8A8A90)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 沉浸式：品牌墨黑底延伸到状态栏/导航栏（浅色图标），内容经 inset padding 避开。
        val barColor = 0xFF16181D.toInt()
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(barColor),
            navigationBarStyle = SystemBarStyle.dark(barColor),
        )
        // 用户设置（开关等）载入总线：幂等；IME 服务 onCreate 也会调。
        ImeSettings.load(this)
        // 剪贴板同步设备表（持久化）：IME 服务未启动也能看到已发现设备。
        ClipSync.load(this)
        setContent { AppScreen() }
    }

    companion object {
        /** 从 IME 面板「编辑」跳转本页。调用方是 Service，必须 NEW_TASK；SINGLE_TOP/CLEAR_TOP 复用已有实例。 */
        fun phraseIntent(context: Context): Intent = Intent(context, MainActivity::class.java)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            )
    }
}

@Composable
fun AppScreen() {
    val context = LocalContext.current
    // 更新状态（IME service 调度）：Ready → 弹三按钮框；Downloading → 进度行。
    val updateState = UpdateManager.state
    val scheme = remember { darkColorScheme() }
    // 通知权限（Android 13+）：打开设置页申请一次，便于通知呈现「新版本就绪」。
    val notifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    MaterialTheme(scheme) {
        // 强制内容色白（本屏为深色背景；避免个别 Text 取到默认黑色 LocalContentColor）。
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Column(
                Modifier
                    .fillMaxSize()
                    .background(BrandBg)
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("晶格输入法", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("九键双拼", fontSize = 12.sp, color = BrandGray)

                SectionTitle("输入法")
                EnableImeButton(context)

                SectionTitle("设置")
                val keyVibrate by ImeStatusBus.keyVibrate
                SettingSwitchRow("按键震动", keyVibrate) { ImeSettings.setKeyVibrate(context, it) }
                val keySound by ImeStatusBus.keySound
                SettingSwitchRow("按键音", keySound) { ImeSettings.setKeySound(context, it) }
                val showImeSwitch by ImeStatusBus.showImeSwitch
                SettingSwitchRow("显示键盘切换按钮", showImeSwitch) { ImeSettings.setShowImeSwitch(context, it) }
                val keyHints by ImeStatusBus.keyHints
                SettingSwitchRow("声韵提示", keyHints) { ImeSettings.setKeyHints(context, it) }
                val aiRerank by ImeStatusBus.aiRerank
                SettingSwitchRow("AI 重排", aiRerank) { ImeSettings.setAiRerank(context, it) }
                QuickActionsRow(context)
                QuickRepliesField(context)
                CommonPhrasesField(context)
                NavHeightField(context)
                // 清用户词：用户数据重置。
                OutlinedButton(
                    onClick = { ImeStatusBus.resetUser.value++ },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("清用户词") }

                SectionTitle("剪贴板同步")
                DeviceSyncList()

                SectionTitle("测试")
                TestInputField()

                StatusLine()
                DownloadProgress(updateState)
            }
        }
        // 更新弹框（Ready）：安装 / 稍后提醒 / 忽略此版本（下载已自动完成）。
        (updateState as? UpdateManager.State.Ready)?.let { UpdateDialog(context, it) }
    }
}

/** 分区标题：小灰字 + 分隔线。 */
@Composable
private fun SectionTitle(text: String) {
    Column {
        Spacer(Modifier.height(4.dp))
        Text(text, fontSize = 12.sp, color = BrandGray)
        Spacer(Modifier.height(6.dp))
        HorizontalDivider(color = BrandDivider)
    }
}

/** 设置开关行：左文案 + 右开关。 */
@Composable
private fun SettingSwitchRow(title: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(title, fontSize = 14.sp)
        Switch(checked = checked, onCheckedChange = onToggle)
    }
}

/** 快捷回复无障碍行：开关= 内部开 且 系统已授权；未授权点按先置内部开再跳授权页，已授权则直接切。
 *  整行与开关都可点；未授权时行下小字提示。 */
@Composable
private fun QuickActionsRow(context: Context) {
    val quickEnabled by ImeStatusBus.quickActionsEnabled
    val grantedState = rememberQuickActionGranted()
    val granted by grantedState
    val toggle = {
        // 点击时读实时状态：开→关；关→开，未授权再跳授权页。
        if (ImeStatusBus.quickActionsEnabled.value && grantedState.value) {
            ImeSettings.setQuickActionsEnabled(context, false)
        } else {
            ImeSettings.setQuickActionsEnabled(context, true)
            if (!grantedState.value) openAccessibilitySettings(context)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable(onClick = toggle),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text("快捷回复", fontSize = 14.sp)
            Switch(checked = quickEnabled && granted, onCheckedChange = { toggle() })
        }
        if (!granted) {
            Text("未授权，点按去开启", fontSize = 12.sp, color = BrandGray)
        }
    }
}

/** 多行短语编辑器：每行一条，改动即落盘（onRawChange 传原始多行文本）。 */
@Composable
private fun PhrasesEditor(label: String, initial: String, hint: String, onRawChange: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = text,
            onValueChange = { s ->
                text = s
                onRawChange(s)
            },
            label = { Text(label) },
            placeholder = { Text("每行一条") },
            minLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(hint, fontSize = 11.sp, color = BrandGray)
    }
}

/** 快捷回复内容编辑：改动即落盘（服务下会话重读，改完下次进聊天页生效）。 */
@Composable
private fun QuickRepliesField(context: Context) = PhrasesEditor(
    label = "快捷回复内容",
    initial = ImeSettings.quickReplies(context).joinToString("\n"),
    hint = "每行一条，显示在微信聊天输入页",
) { ImeSettings.setQuickReplies(context, it) }

/** 常用语面板内容编辑：改动即落盘（面板打开直读）。 */
@Composable
private fun CommonPhrasesField(context: Context) = PhrasesEditor(
    label = "常用语内容",
    initial = ImeSettings.commonPhrases(context).joinToString("\n"),
    hint = "每行一条，点底部常用语按钮插入",
) { ImeSettings.setCommonPhrases(context, it) }

/** 剪贴板同步设备列表：每台已发现电脑一行（开关控制是否接收；点「删除」即删除记录）。 */
@Composable
private fun DeviceSyncList() {
    val devices by ClipSync.devices
    if (devices.isEmpty()) {
        Text(
            "尚未发现其它设备…",
            fontSize = 13.sp,
            color = BrandGray,
        )
    } else {
        devices.forEach { d ->
            val addr = if (d.host.isEmpty()) "未发现" else "${d.host}:${d.port}"
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${d.name}  $addr", modifier = Modifier.weight(1f), fontSize = 14.sp)
                Switch(checked = d.enabled, onCheckedChange = { ClipSync.setEnabled(d.name, it) })
                TextButton(onClick = { ClipSync.remove(d.name) }) {
                    Text("删除", fontSize = 13.sp, color = BrandGray)
                }
            }
        }
    }
    TextButton(onClick = { ClipSync.refresh() }) {
        Text("重新发现", fontSize = 13.sp)
    }
}

/** 已启用 → 弹输入法切换器（同键盘切换按钮）；未启用 → 跳系统设置启用。 */
@Composable
private fun EnableImeButton(context: Context) {
    Button(
        onClick = {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            if (imm.enabledInputMethodList.any { it.packageName == context.packageName }) {
                imm.showInputMethodPicker()
            } else {
                context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        },
        modifier = Modifier.fillMaxWidth(),
    ) { Text("启用 / 切换输入法") }
}

/** 键盘底部 nav 空白高度：留空 = 跟随系统；填 dp 覆盖，键盘即时重组并持久化。 */
@Composable
private fun NavHeightField(context: Context) {
    val navHeight by ImeStatusBus.navHeightDp
    var navText by rememberSaveable { mutableStateOf(fmtDp(navHeight)) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = navText,
            onValueChange = { s ->
                // 只收数字与小数点（过滤粘贴/输入法带出的其它字符）。
                val t = s.filter { it.isDigit() || it == '.' }
                navText = t
                // 非法输入（如两个小数点）不落盘，保留上次有效值。
                val v = t.toFloatOrNull()
                if (t.isBlank() || v != null) ImeSettings.setNavHeightDp(context, v ?: 0f)
            },
            label = { Text("nav 高度 (dp)") },
            placeholder = { Text("空 = 系统值") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = {
            navText = ""
            ImeSettings.setNavHeightDp(context, 0f)
        }) { Text("自动") }
    }
}

/** 状态栏：IME 引擎状态（web 顶栏 status 线；IME 九键经 ImeStatusBus 发布，空则隐藏）。 */
@Composable
private fun StatusLine() {
    val status = ImeStatusBus.text.value
    if (status.isNotEmpty()) {
        Text(status, fontSize = 11.sp, color = BrandGray, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** 九键双拼测试输入框。 */
@Composable
private fun TestInputField() {
    var text by rememberSaveable { mutableStateOf("") }
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        placeholder = { Text("在这里测试九键双拼输入") },
        modifier = Modifier.fillMaxWidth(),
    )
}

/** 下载中进度（后台自动下载；非阻塞提示）。 */
@Composable
private fun DownloadProgress(updateState: UpdateManager.State) {
    val dl = updateState as? UpdateManager.State.Downloading ?: return
    Column(Modifier.fillMaxWidth()) {
        if (dl.progress >= 0f) {
            LinearProgressIndicator(progress = { dl.progress }, modifier = Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        }
        Spacer(Modifier.height(6.dp))
        Text(
            if (dl.progress >= 0f) "正在下载更新 ${(dl.progress * 100).toInt()}%…" else "正在下载更新…",
            fontSize = 13.sp,
            color = BrandGray,
        )
    }
}

/** 更新弹框：安装 / 稍后提醒 / 忽略此版本。 */
@Composable
private fun UpdateDialog(context: Context, ready: UpdateManager.State.Ready) {
    val cur = remember { currentVersionName(context) }
    AlertDialog(
        onDismissRequest = { UpdateManager.snooze(context) }, // 点外/返回 = 稍后提醒
        title = { Text("发现新版本 v${ready.meta.versionName}") },
        text = {
            Column {
                Text("当前 v$cur，最新 v${ready.meta.versionName}。")
                ready.meta.releaseNotes?.takeIf { it.isNotBlank() }?.let {
                    Spacer(Modifier.height(8.dp))
                    Text("更新内容：", fontSize = 13.sp, color = BrandGray)
                    Text(it, fontSize = 13.sp, color = BrandGray)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { UpdateManager.install(context) }) { Text("安装") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { UpdateManager.snooze(context) }) { Text("稍后提醒") }
                TextButton(onClick = { UpdateManager.ignore(context) }) { Text("忽略此版本") }
            }
        },
    )
}

/** dp 值显示：0/负 = 空串（跟随系统）；整数不带小数点，否则保留一位。 */
private fun fmtDp(v: Float): String = when {
    v <= 0f -> ""
    v == v.toInt().toFloat() -> v.toInt().toString()
    else -> String.format(java.util.Locale.US, "%.1f", v)
}

/** 当前已装版本名（读不到时返回空串）。 */
private fun currentVersionName(context: Context): String = try {
    context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: ""
} catch (_: Exception) {
    ""
}
