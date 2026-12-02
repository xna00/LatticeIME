// Panels.kt — 覆盖面板共享壳：面板类型枚举 + 键盘根壳（PanelShell）+ 统一 header（OverlayHeader）。
//   各覆盖面板（数字/符号/emoji/设置/光标控制/剪贴板）共用；KbPanel 切换由 LatticeImeRoot 持有。
package com.xna.lattice.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xna.lattice.ImeStatusBus

/** 键盘面板类型（web Keyboard：9keys/qwerty/num/symbols/emoji/settings；光标控制/剪贴板为 IME 面板）。 */
enum class KbPanel { Nine, Qwerty, Num, Symbols, Emoji, Settings, Cursor, Clip }

/** 百度键盘底部留白（底行下缘→屏幕底）：mars 110px/3.5≈31.4dp（9键 31.4 / 26键 30.6）。
 *  晶格默认改用此值（原系统 gesture nav 48dp 偏大），底部对齐百度。
 *  调试覆盖：ImeStatusBus.navHeightDp > 0 时改用该值（MainActivity 输入框可调）。 */
private const val BAIDU_NAV_H_DP = 31.4f

/** 键盘底部留白：默认百度对齐值（BAIDU_NAV_H_DP）；调试覆盖 ImeStatusBus.navHeightDp > 0 时用该值。
 *  IME 窗口 fitSides 不含 BOTTOM、不接收 bottom nav inset，故用百度固定值而非系统 nav（偏大）。 */
@Composable
fun navBarBottomDp(): Dp {
    val override = ImeStatusBus.navHeightDp.value
    return if (override > 0f) override.dp else BAIDU_NAV_H_DP.dp
}

/** 键盘根壳：背景 + 动态总高（百度分数链，各面板共用；纯内容，底部 nav 留白由 LatticeImeRoot 统一加）。 */
@Composable
fun PanelShell(content: @Composable ColumnScope.() -> Unit) {
    val m = kbMetrics()
    Column(
        Modifier.fillMaxWidth().background(KbColors.Bg)
            .height(m.totalH.dp),
        // 横向 padding 已下放到各键区（根容器不 pad，避免共享全宽工具条受键区间隙影响而抖动）。
        // 间距由各面板显式 Spacer 控制：候选栏→键区用 candGap（百度贴键区），键区→底行用 gapY。
        content = content,
    )
}

/** 点开面板统一 header：高 = 原工具栏行高（candH，「原来工具栏的位置是 header 的位置」），左标题 + 右返回按钮。
 *  覆盖面板（表情/设置/光标控制）顶部统一用；返回 = onBack（弹来源栈回原面板 / 关闭光标面板）。 */
@Composable
fun OverlayHeader(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, vibrate: () -> Unit = {}, center: (@Composable () -> Unit)? = null) {
    val m = kbMetrics()
    // Box 三区布局：标题左 / center 居中（如剪贴板清空）/ 返回右；Box 保证 center 严格居中。
    Box(
        modifier.fillMaxWidth().height(m.candH.dp).padding(horizontal = 25.2.dp), // 左右内边距与工具条一致（首内容对齐百度）
        contentAlignment = Alignment.Center,
    ) {
        Text(
            title, Modifier.align(Alignment.CenterStart),
            fontSize = fixedSp(16.5f), color = KbColors.CandText, fontWeight = FontWeight.SemiBold,
        )
        if (center != null) Box(Modifier.align(Alignment.Center)) { center() }
        // 返回按钮（28dp 触控盒，右对齐；内容描述供 kdump/无障碍）。
        Box(
            Modifier.align(Alignment.CenterEnd).size(28.dp)
                .clickable { vibrate(); onBack() }
                .semantics { contentDescription = "返回" },
            contentAlignment = Alignment.Center,
        ) {
            BackArrowIcon()
        }
    }
}

/** 返回箭头图标（←，左尖 + 横线；对齐工具条图标大小）。 */
@Composable
private fun BackArrowIcon(modifier: Modifier = Modifier.size(21.dp)) {
    Canvas(modifier) {
        val sw = 2.4.dp.toPx()
        val c = KbColors.CandText
        val midY = size.height / 2f
        val tipX = size.width * 0.34f
        val wing = 7.dp.toPx()
        drawLine(c, Offset(tipX, midY), Offset(tipX + wing, midY - wing * 0.72f), sw, StrokeCap.Round)
        drawLine(c, Offset(tipX, midY), Offset(tipX + wing, midY + wing * 0.72f), sw, StrokeCap.Round)
        drawLine(c, Offset(tipX, midY), Offset(tipX + wing * 1.6f, midY), sw, StrokeCap.Round)
    }
}
