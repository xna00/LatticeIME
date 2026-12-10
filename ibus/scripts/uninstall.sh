#!/usr/bin/env bash
# 晶格语音 IBus 引擎卸载脚本（install.sh 的逆操作）。
# 用法: ./scripts/uninstall.sh [--purge] [SUDO_PASS=...]
#   --purge    连同配置与状态一起删（~/.config/lattice-voice、~/.local/state/lattice-voice）
#   SUDO_PASS  可选：无 tty 时用 echo "$SUDO_PASS" | sudo -S；否则交互 sudo。
# 默认保留配置与状态，重装后身份（uid/did）与个人词库不丢。
set -euo pipefail

APP_DIR="$HOME/.local/libexec/lattice-voice"
LAUNCHER="$HOME/.local/libexec/ibus-engine-lattice"
COMPONENT="/usr/share/ibus/component/lattice.xml"
LEGACY_COMPONENT="$HOME/.local/share/ibus/component/lattice.xml"
CONFIG_DIR="$HOME/.config/lattice-voice"
STATE_DIR="$HOME/.local/state/lattice-voice"

PURGE=0
case "${1:-}" in
  --purge) PURGE=1 ;;
  "") ;;
  *) echo "!! 未知参数: $1（可用: --purge）" >&2; exit 2 ;;
esac

# sudo 执行器：有 SUDO_PASS 则走 stdin，否则交互
run_sudo() {
  if [ -n "${SUDO_PASS:-}" ]; then
    echo "$SUDO_PASS" | sudo -S "$@"
  else
    sudo "$@"
  fi
}

del() { # del <path> [sudo]
  if [ ! -e "$1" ]; then
    echo "    跳过（不存在）: $1"
    return 0
  fi
  if [ "${2:-}" = sudo ]; then
    if ! run_sudo rm -rf "$1"; then
      echo "!! 删除失败（需要 root）: $1" >&2
      return 1
    fi
  elif ! rm -rf "$1"; then
    echo "!! 删除失败: $1" >&2
    return 1
  fi
  echo "    已删除: $1"
}

FAIL=0

echo "==> 停止运行中的引擎"
# 只匹配 node 启动的引擎进程（更宽的模式会匹配到 cmdline 含该路径的 shell，包括本脚本的父进程）
for PID in $(pgrep -f 'node .*/lattice-voice/src/ibus/main[.]ts' || true); do
  if [ "$PID" = "$$" ] || [ "$PID" = "$PPID" ]; then continue; fi
  if kill "$PID" 2>/dev/null; then echo "    killed pid=$PID"; fi
done

echo "==> 删除 component 与文件"
del "$COMPONENT" sudo || FAIL=1
del "$LEGACY_COMPONENT" || FAIL=1
del "$LAUNCHER" || FAIL=1
del "$APP_DIR" || FAIL=1

if [ "$PURGE" = "1" ]; then
  echo "==> 删除配置与状态（--purge）"
  del "$CONFIG_DIR" || FAIL=1
  del "$STATE_DIR" || FAIL=1
else
  echo "==> 保留配置与状态（--purge 可一并删除）: $CONFIG_DIR、$STATE_DIR"
fi

echo "==> 重启 IBus"
if ! ibus restart; then
  echo "!! ibus restart 失败" >&2
  FAIL=1
fi

if [ "$FAIL" = "1" ]; then
  echo "!! 卸载未完成（见上），处理后用有 sudo 权限的账号重跑本脚本。" >&2
  echo "!! 若 GNOME 输入源列表里仍留着「晶格语音」，在 设置 → 键盘 里手动删除该条目。" >&2
  exit 1
fi
echo "==> 完成。GNOME 输入源列表里若仍留着「晶格语音」，在 设置 → 键盘 里手动删除即可。"
