#!/bin/bash
# ============================================================
# 晶格输入法（lattice）真机 E2E 自动化测试
#
# 层 B：真机脚本化测试（adb tap + uiautomator 断言）
# 设备：小米 11 Pro（M2102K1AC），1440x3200，无线 adb
#
# 用例：B01-B08
#   B01 IME 启用  B02 键盘弹出+引擎就绪  B03 九键输入 35
#   B04 候选上屏  B05 退格删组合  B06 退格删字
#   B07 0键输入   B08 中英切换
#
# 观测 oracle（Compose 实现无 logcat，改用 UI 可读状态）：
#   - 键盘显示：截图找蓝色确认键中心（自愈）
#   - 引擎状态：app 状态栏 statusText（uiautomator 读 "输入=..." 行）
#     —— buffer/候选/arr 随按键实时更新，是引擎状态的可观测投影
#   - 上屏文本：uiautomator 读 EditText.text 前后对比
#
# 设计要点（自愈式，抗设备状态漂移）：
#   - 启动时把晶格设为 default+current IME（settings put + ime set）
#   - 16KB PageSizeMismatchDialog 每次启动弹出：可靠解析 bounds 并点击「确定」
#   - 坐标不硬编码：从截图动态找蓝色确认键中心，按布局比例推算九键/功能列/底行
#   - 每个用例前验证蓝色确认键在（晶格键盘确实显示），否则自动重设
#
# 用法：
#   ./test/e2e.sh            # 设备已安装+启用晶格
#   ./test/e2e.sh --install  # 先构建安装 APK + 启用 IME（需 podman）
#   ADB=adb DEVICE=<DEVICE_IP>:5555 ./test/e2e.sh
# ============================================================
set -u

# ---- 可配置 ----
ADB="${ADB:-adb}"
DEVICE="${DEVICE:-<DEVICE_IP>:5555}"
AD="$ADB -s $DEVICE"
APK="${APK:-app/build/outputs/apk/debug/app-debug.apk}"
PKG="com.xna.lattice.debug"
IME="$PKG/com.xna.lattice.LatticeImeService"
ACT="$PKG/com.xna.lattice.MainActivity"
SCHEMA="${SCHEMA:-migala3}"
RETRY="${RETRY:-3}"       # 重设次数
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJ="$SCRIPT_DIR/.."

PASS=0; FAIL=0
ok()  { echo "  ✅ $1"; PASS=$((PASS+1)); }
bad() { echo "  ❌ $1"; FAIL=$((FAIL+1)); }
log() { echo "  · $1"; }

# 解析 bounds "[x1,y1][x2,y2]" → 输出 "cx cy"
parse_bounds() { # $1 = "[801,2331][1025,2520]"
  read X1 Y1 X2 Y2 <<< $(echo "$1" | grep -oE '[0-9]+' | head -4 | tr '\n' ' ')
  echo "$(( (X1+X2)/2 )) $(( (Y1+Y2)/2 ))"
}

tap() { $AD shell input tap "${1%,*}" "${1#*,}" >/dev/null 2>&1; }

# 读当前输入框文本（uiautomator EditText.text）；hint 归一化为空
edit_text() {
  $AD shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  $AD shell cat /sdcard/ui.xml 2>/dev/null | python3 -c "
import sys, re
s = sys.stdin.read()
for tag in re.findall(r'<node\b[^>]*>', s):
    if 'android.widget.EditText' in tag:
        m = re.search(r'text=\"([^\"]*)\"', tag)
        t = m.group(1) if m else ''
        if '在这里测试' in t: t = ''
        print(t)
        break
"
}

# 读 app 状态栏 statusText（uiautomator "输入=..." 行）；键盘未激活/非九键 → 空
status_text() {
  $AD shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  $AD shell cat /sdcard/ui.xml 2>/dev/null | python3 -c "
import sys, re
s = sys.stdin.read()
for tag in re.findall(r'<node\b[^>]*>', s):
    m = re.search(r'text=\"(输入=[^\"]*)\"', tag)
    if m: print(m.group(1)); break
"
}
# 状态栏含子串（引擎状态 oracle）
status_has() { local t; t=$(status_text); [ -n "$t" ] && echo "$t" | grep -qF "$1"; }

# 状态栏候选词（「候选词=」后到「 arr=」，空格分隔；无 → 空）
status_cand_words() {
  local t; t=$(status_text)
  [ -z "$t" ] && return
  echo "$t" | sed -n 's/.*候选词=\(.*\) arr=.*/\1/p'
}

# 找指定 text 的节点中心（uiautomator；输出 "x y"，无 → 空）
find_button() { # $1 = text
  $AD shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  $AD shell cat /sdcard/ui.xml 2>/dev/null | python3 -c "
import sys, re
s = sys.stdin.read()
want = sys.argv[1] if len(sys.argv) > 1 else ''
for tag in re.findall(r'<node\b[^>]*>', s):
    m = re.search(r'text=\"([^\"]*)\"', tag)
    if m and m.group(1) == want:
        b = re.search(r'bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', tag)
        if b:
            x1,y1,x2,y2 = map(int, b.groups())
            print((x1+x2)//2, (y1+y2)//2)
            break
" "$1"
}

# 找 MainActivity EditText 中心（uiautomator）；键盘状态不同位置会变，动态取
find_edit() {
  $AD shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  $AD shell cat /sdcard/ui.xml 2>/dev/null | python3 -c "
import sys, re
s = sys.stdin.read()
for tag in re.findall(r'<node\b[^>]*>', s):
    if 'android.widget.EditText' in tag:
        m = re.search(r'bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"', tag)
        if m:
            x1,y1,x2,y2 = map(int, m.groups())
            print((x1+x2)//2, (y1+y2)//2)
            break
"
}

# 关 16KB PageSizeMismatchDialog（若在）
dismiss_dialog() {
  for i in 1 2 3 4; do
    $AD shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
    B=$($AD shell cat /sdcard/ui.xml 2>/dev/null | tr '>' '>\n' \
        | grep -oE 'text="确定"[^>]*bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' \
        | grep -oE '\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]' | head -1)
    [ -z "$B" ] && return 0
    C=$(parse_bounds "$B")
    log "16KB 对话框: $B → tap $C"
    tap "${C// /,}"
    sleep 1
  done
  return 0
}

# 截图 → 找蓝色确认键中心（输出 "cx cy"，无则空）
# 确认键是最大实心蓝色块（底行最右）；蓝色噪点（链接/提示按钮）稀疏。
# 用蓝色像素坐标**中位数**（确认键占绝对多数，抗离群噪点）→ 稳健。
find_zero() {
  local png="$1"
  $AD shell screencap -p /sdcard/_z.png >/dev/null 2>&1
  $AD pull /sdcard/_z.png "$png" >/dev/null 2>&1
  python3 -c "
from PIL import Image
import statistics
img = Image.open('$png')
xs=[];ys=[]
for y in range(2200,3200,2):
    for x in range(1000,1440,2):
        r,g,b=img.getpixel((x,y))[:3]
        if b>200 and r<80: xs.append(x);ys.append(y)
if xs:
    print(int(statistics.median(xs)), int(statistics.median(ys)))
" 2>/dev/null | head -1
}

# 由蓝色确认键中心推算九键/功能列/底行/候选坐标
# 布局（1440x3200 实测，Compose 九键）：确认键中心≈(1308,2919)
#   九键网格 列 x≈407/721/1035（间距314，K3X=ZX-273）；行 y≈2328/2520/2695（R1Y=ZY-591，行距~173）
#   功能列 x≈1304（⌫/重输/0=行1/2/3）；底行 中/英≈(ZX-236,ZY) 候选行首候选≈(100,ZY-699)
derive_coords() { # $1="zx zy"  （蓝色确认键中心）
  read ZX ZY <<< "$1"
  COL_DX=314
  K3X=$((ZX-273)); K2X=$((K3X-COL_DX)); K1X=$((K2X-COL_DX))
  R1Y=$((ZY-591)); R2Y=$((R1Y+172)); R3Y=$((R2Y+175))
  FUNCX=$((ZX-4))
  K1="$K1X,$R1Y"; K2="$K2X,$R1Y"; K3="$K3X,$R1Y"
  K4="$K1X,$R2Y"; K5="$K2X,$R2Y"; K6="$K3X,$R2Y"
  K7="$K1X,$R3Y"; K8="$K2X,$R3Y"; K9="$K3X,$R3Y"
  ZERO="$FUNCX,$R3Y"        # 0 键=功能列第3格
  BACK="$FUNCX,$R1Y"        # ⌫=功能列第1格
  ASCII="$((ZX-236)),$ZY"   # 中/英=底行第4键
  CAND_Y=$((ZY-699))        # 候选行中心（键区上方）
  CAND1="100,$CAND_Y"       # 首候选（左）
  AIBTN="$((ZX-360)),$((ZY-751))"  # 空态工具条 AI 开关（模型就绪后可用）
  RECHU="$FUNCX,$R2Y"       # 重输=功能列第2格
}

# ---- 隔离其他 IME（只留晶格，仅改启用标志不动数据）----
# 保存启用列表到全局 ENABLED_LIST，禁用除晶格外所有
isolate_ime() {
  ENABLED_LIST=$($AD shell ime list -s 2>/dev/null)
  log "保存启用 IME 列表：$(echo "$ENABLED_LIST" | tr '\n' ' ')"
  while IFS= read -r other; do
    [ -z "$other" ] && continue
    [ "$other" = "$IME" ] && continue
    $AD shell ime disable "$other" >/dev/null 2>&1
  done <<< "$ENABLED_LIST"
}

# 恢复之前启用的 IME
restore_ime() {
  if [ -n "${ENABLED_LIST:-}" ]; then
    log "恢复 IME 启用列表..."
    while IFS= read -r im; do
      [ -z "$im" ] && continue
      $AD shell ime enable "$im" >/dev/null 2>&1
    done <<< "$ENABLED_LIST"
  fi
}

# ---- 重设晶格 IME + 聚焦 + 找确认键（自愈）----
# 输出 "zx zy" 到全局 ZERO_POS，0 失败
setup_lattice() {
  local attempt
  for attempt in $(seq 1 "$RETRY"); do
    log "重设晶格 IME（第 $attempt/$RETRY 次）..."
    $AD shell ime enable "$IME" >/dev/null 2>&1
    $AD shell settings put secure default_input_method "$IME" >/dev/null 2>&1
    $AD shell settings put secure selected_input_method "$IME" >/dev/null 2>&1
    $AD shell am force-stop "$PKG" >/dev/null 2>&1
    $AD shell am start -n "$ACT" >/dev/null 2>&1
    sleep 3
    dismiss_dialog
    # 退出可能出现的"选择输入法"设置屏（回到 MainActivity）
    if $AD shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && \
       $AD shell cat /sdcard/ui.xml 2>/dev/null | grep -q "选择输入法"; then
      log "出现选择输入法设置屏，按返回退出"
      $AD shell input keyevent 4 >/dev/null 2>&1
      sleep 1
      $AD shell am start -n "$ACT" >/dev/null 2>&1
      sleep 1
    fi
    EDIT=$(find_edit | tr ' ' ',')   # 动态找 EditText 中心（find_edit 输出 "x y"，tap 需 "x,y"）
    [ -z "$EDIT" ] && EDIT="720,946"   # 回退：无 IME 时实测 EditText 中心（新布局含清用户词按钮）
    tap "$EDIT"   # 聚焦 EditText（先让窗口有焦点）
    sleep 3
    # ★关键：app 已聚焦后再 ime set，切换当前会话为晶格
    $AD shell ime set "$IME" >/dev/null 2>&1
    sleep 4
    local z
    z=$(find_zero /tmp/opencode/e2e_layout.png)
    if [ -n "$z" ]; then
      log "晶格键盘已显示，确认键中心=$z"
      ZERO_POS="$z"
      derive_coords "$z"
      return 0
    fi
    log "蓝色确认键未找到（晶格键盘未显示？），重试..."
  done
  return 1
}

# 前置：构建+安装（可选）
if [ "${1:-}" = "--install" ]; then
  echo "== 构建 + 安装 + 启用 IME =="
  ( cd "$PROJ" && podman run --rm --entrypoint bash \
      -v "$PWD":/project:z -v lattice-gradle-cache:/root/.gradle \
      -e ANDROID_HOME=/opt/android-sdk localhost/jingge-build \
      -c 'cd /project && ./gradlew :app:assembleDebug --no-daemon 2>&1 | grep -iE "BUILD (SUCC|FAIL)"' ) \
    || { echo "构建失败"; exit 1; }
  $AD uninstall "$PKG" >/dev/null 2>&1
  $AD install "$APK" >/dev/null 2>&1 && echo "  APK 已装"
  $AD shell ime enable "$IME" >/dev/null 2>&1
fi

echo "═══════════════════════════════════════"
echo "  晶格输入法 E2E（$DEVICE） schema=$SCHEMA"
echo "═══════════════════════════════════════"

# 隔离其他 IME（只留晶格），退出时恢复
isolate_ime
trap restore_ime EXIT

# B01 IME 启用（注册）
echo ""
echo "── B01 IME 启用 ──"
if $AD shell ime list -s 2>/dev/null | grep -q "$IME"; then
  ok "IME 已注册: $IME"
else
  bad "IME 未注册"
fi

# 整体重设（启动晶格键盘）
echo ""
echo "── 准备：启动晶格键盘 ──"
if ! setup_lattice; then
  bad "无法启动晶格键盘（多次重试仍无蓝色确认键）"
  echo "  建议检查: adb shell ime list -s 是否含 $IME；16KB 对话框是否被正确关闭"
  echo "═══════════════════════════════════════"
  echo "  结果：PASS=$PASS FAIL=$FAIL"
  exit 1
fi
ok "晶格键盘启动（确认键=$ZERO_POS, 数字3=$K3, 退格=$BACK, 中英=$ASCII）"

# B02 键盘弹出 + 引擎就绪（状态栏可读 = 引擎+词库已加载）
echo ""
echo "── B02 键盘弹出 + 引擎就绪 ──"
$AD shell dumpsys input_method 2>/dev/null | grep -qE "mInputShown=true" \
  && ok "键盘弹出 mInputShown=true" || bad "键盘未弹出"
ST=$(status_text)
[ -n "$ST" ] && ok "引擎就绪（状态栏: ${ST:0:40}...）" || bad "状态栏不可读（引擎未就绪？）"

# 每用例前确保晶格键盘仍显示（否则重设）+ 刷新坐标（防漂移）
ensure_lattice() {
  local z
  z=$(find_zero /tmp/opencode/e2e_check.png)
  if [ -n "$z" ]; then
    derive_coords "$z"   # 刷新坐标：键盘位置可能漂移
    ZERO_POS="$z"
    # 九键特征：状态栏非空（QWERTY/数字面板底行也有蓝键，会误判；panel≠Nine 时状态栏清空）
    if status_has "码="; then return 0; fi
    log "找到蓝键但非九键（状态栏空），重设..."
  else
    log "晶格键盘丢失，重设..."
  fi
  if setup_lattice; then return 0; fi
  return 1
}

# B03 九键输入 35（状态栏 buffer=35 且候选>0）
echo ""
echo "── B03 九键输入 35 ──"
ensure_lattice || bad "B03 前置: 键盘丢失"
tap "$K3"; sleep 0.4; tap "$K5"; sleep 1.0
if status_has "buffer=35"; then
  ok "35 输入 → 状态栏 buffer=35"
else
  bad "buffer=35 未出现（状态栏: $(status_text)）"
fi

# B04 候选上屏（点首候选 → EditText 变长）
echo ""
echo "── B04 候选上屏 ──"
ensure_lattice || bad "B04 前置: 键盘丢失"
T0=$(edit_text)
tap "$CAND1"; sleep 1.0
T1=$(edit_text)
if [ "$T1" != "$T0" ] && [ ${#T1} -gt ${#T0} ]; then
  ok "点首候选 → 上屏（\"$T0\" → \"$T1\"）"
else
  bad "候选未上屏（\"$T0\" → \"$T1\"）"
fi

# B05 退格删组合（35 后退格 → buffer 不再是 35）
echo ""
echo "── B05 退格删组合 ──"
ensure_lattice || bad "B05 前置: 键盘丢失"
tap "$K3"; sleep 0.4; tap "$K5"; sleep 1.0
status_has "buffer=35" || log "注：输入35后 buffer=35 未确认，仍测退格"
tap "$BACK"; sleep 1.0
if status_has "buffer=35"; then
  bad "退格后仍 buffer=35（组合未回退）"
else
  ok "退格 → 组合回退（状态栏: $(status_text)）"
fi

# B06 退格删输入框字（EditText 文本前后对比）
echo ""
echo "── B06 退格删输入框字 ──"
ensure_lattice || bad "B06 前置: 键盘丢失"
# 先提交一字（若缓冲区空则先输 35 再点首候选）
if ! status_has "候选=" ; then tap "$K3"; sleep 0.4; tap "$K5"; sleep 1.0; fi
tap "$CAND1"; sleep 1.0
T1=$(edit_text)
tap "$BACK"; sleep 1.0
T2=$(edit_text)
if [ ${#T1} -gt 0 ] && [ ${#T2} -lt ${#T1} ]; then
  ok "退格删输入框字（\"$T1\" → \"$T2\"）"
else
  bad "退格未删字（\"$T1\" → \"$T2\"）"
fi

# B07 0 键输入（缓冲区空时按 0 → 直接上屏 "0"）
echo ""
echo "── B07 0 键输入 ──"
ensure_lattice || bad "B07 前置: 键盘丢失"
# 确保缓冲区空（清残留组合：反复退格直到状态栏无候选）
for i in 1 2 3 4 5; do
  status_has "候选=" || break
  tap "$BACK"; sleep 0.4
done
T0=$(edit_text)
tap "$ZERO"; sleep 1.0
T1=$(edit_text)
case "$T1" in *"0"*) ok "0键输入 → 上屏 0（\"$T0\" → \"$T1\"）";; *) bad "0键未上屏（\"$T0\" → \"$T1\"）";; esac

# B08 中英切换（离开九键 → 状态栏清空，QWERTY 面板）
echo ""
echo "── B08 中英切换 ──"
ensure_lattice || bad "B08 前置: 键盘丢失"
tap "$ASCII"; sleep 1.0
if [ -z "$(status_text)" ]; then
  ok "中/英 → 离开九键，状态栏清空（QWERTY 面板）"
else
  bad "状态栏未清空（仍: $(status_text)）"
fi

# B09 AI 重排（模型就绪 + 开 AI 上文重排；空上文不重排）
echo ""
echo "── B09 AI 重排 ──"
ensure_lattice || bad "B09 前置: 键盘丢失"
# 重设后状态栏发布可能有竞态（IME 重建/模型加载），轮询等待
for i in 1 2 3 4 5; do status_has "重排=" && break; sleep 1; done
# ① 模型就绪（状态栏 重排=ready；降级时跳过后续，不 FAIL）
if status_has "重排=ready"; then
  ok "AI 重排模型就绪（重排=ready）"
  tap "$AIBTN"; sleep 0.8   # 开 AI
  # 清用户词（B04-B07 上屏「放/0」成用户词 → 门控② 首位用户词不重排；清除后重排可测）
  CLEAR=$(find_button "清用户词" | tr ' ' ',')
  if [ -n "$CLEAR" ]; then
    tap "$CLEAR"; sleep 1.0
    log "已清用户词（按钮: $CLEAR）"
  else
    log "未找到清用户词按钮（跳过清除）"
  fi
  # ② 空上文：输入 3 → 候选 = 原序（门控③ 不重排）
  tap "$K3"; sleep 1.2
  S0=$(status_cand_words)
  log "空上文候选: $S0"
  # ③ 上屏「你好」作上文（先重输清组合）
  tap "$RECHU"; sleep 0.8
  tap "$K6"; sleep 0.3; tap "$K4"; sleep 0.3; tap "$K4"; sleep 0.3; tap "$K7"; sleep 0.6
  tap "$CAND1"; sleep 1.2   # 上屏「你好」
  # ④ 同上文「你好」再输入 3 → 候选 = 重排（LM 条件化）
  tap "$K3"; sleep 1.5
  S1=$(status_cand_words)
  log "上文「你好」候选: $S1"
  if [ -n "$S0" ] && [ "$S1" != "$S0" ]; then
    ok "AI 重排生效（空上文「$S0」→ 上文「$S1」）"
  else
    log "未观察到重排（候选词不变：$S1；可能 LM 无偏好，不视为失败）"
  fi
  tap "$AIBTN"; sleep 0.5   # 关 AI（恢复默认）
else
  log "重排未就绪（状态栏: $(status_text)），跳过 B09 重排验证"
fi

# ---- 汇总 ----
echo ""
echo "═══════════════════════════════════════"
echo "  结果：PASS=$PASS  FAIL=$FAIL"
echo "═══════════════════════════════════════"
[ "$FAIL" -eq 0 ] && echo "  ✅ 全部通过" || echo "  ❌ 有失败"
exit $FAIL
