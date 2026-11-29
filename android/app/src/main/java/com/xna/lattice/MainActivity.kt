// MainActivity.kt — 启动页（Compose）：引导启用输入法 + IME 测试输入框 + app 状态栏。
//   旧 librime 冒烟壳已废弃。状态栏（IME 引擎状态，web 顶栏 status 线）经 ImeStatusBus 订阅，
//   显示在 app 而非键盘里（web 蓝本同：状态线在 editor 上方）。
package com.xna.lattice

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { AppScreen() }
    }
}

@Composable
fun AppScreen() {
    val context = LocalContext.current
    MaterialTheme {
        Column(
            Modifier.fillMaxSize().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text("晶格输入法\n（九键双拼 · Compose 复刻）", fontSize = 18.sp)
            Button(
                onClick = { context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("启用 / 切换输入法") }
            Button(
                onClick = { ImeStatusBus.resetUser.value++ },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("清用户词") }
            // 左下角「切换输入法」按钮开关（持久化，默认关；键盘 nav 空白区显示）。
            // 进程内可观察状态：IME 窗口（LatticeImeRoot）同订阅，改动即时响应、无需重开键盘。
            LatticeImeService.showImeSwitch(context)  // 幂等初始化（首读 prefs）
            val showImeSwitch by LatticeImeService.showImeSwitchState
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("显示键盘切换按钮", fontSize = 14.sp)
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = showImeSwitch,
                    onCheckedChange = { LatticeImeService.setShowImeSwitch(context, it) },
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
        }
    }
}
