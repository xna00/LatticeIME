#!/usr/bin/env bash
# 晶格语音 IBus 引擎安装脚本。
# 用法: ./scripts/install.sh [SUDO_PASS=...]
#   SUDO_PASS 可选：无 tty（如 AI 执行）时用 echo "$SUDO_PASS" | sudo -S；否则交互 sudo。
# 注意 ibus-daemon 只扫 /usr/share/ibus/component（内置路径，不扫 $XDG_DATA_HOME），
# 故 component 必须装到系统目录；装不上就明确失败，不做无效兜底。
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP_DIR="$HOME/.local/libexec/lattice-voice"
LAUNCHER="$HOME/.local/libexec/ibus-engine-lattice"
COMPONENT="/usr/share/ibus/component/lattice.xml"
LEGACY_COMPONENT="$HOME/.local/share/ibus/component/lattice.xml"

# sudo 执行器：有 SUDO_PASS 则走 stdin，否则交互
run_sudo() {
  if [ -n "${SUDO_PASS:-}" ]; then
    echo "$SUDO_PASS" | sudo -S "$@"
  else
    sudo "$@"
  fi
}

NODE_BIN="$(command -v node || true)"
if [ -z "$NODE_BIN" ]; then
  echo "!! 未找到 node，请先安装 Node.js（>= 22，需直接运行 .ts）" >&2
  exit 1
fi
if [ ! -d "$PROJECT_DIR/node_modules" ]; then
  echo "!! 缺少 node_modules，请先在 $PROJECT_DIR 执行 npm install" >&2
  exit 1
fi

echo "==> 安装应用目录 $APP_DIR"
mkdir -p "$APP_DIR"/src "$APP_DIR"/node_modules
rsync -a --delete "$PROJECT_DIR"/src/ "$APP_DIR"/src/
rsync -a "$PROJECT_DIR"/{session_template.json,package.json} "$APP_DIR"/
rsync -a --delete "$PROJECT_DIR"/node_modules/ "$APP_DIR"/node_modules/

echo "==> 写 launcher $LAUNCHER"
cat > "$LAUNCHER" <<EOF
#!/usr/bin/env bash
# 晶格语音 IBus 引擎 launcher（由 install.sh 生成）
export LATTICE_DATA_DIR="$APP_DIR"
# ESM 的 import 从 cwd 解析 node_modules（NODE_PATH 仅 CJS 有效），故 cd 到应用目录
cd "$APP_DIR"
LOG_DIR="\$HOME/.local/state/lattice-voice"
mkdir -p "\$LOG_DIR"
exec >>"\$LOG_DIR/engine.log" 2>&1
echo "--- launcher start pid=\$\$ stdin_tty=\$(tty) argv=\$* at \$(date +%H:%M:%S) ---"
trap 'echo "launcher EXIT code=\$? at \$(date +%H:%M:%S)"' EXIT
exec "$NODE_BIN" "$APP_DIR/src/ibus/main.ts"
EOF
chmod 755 "$LAUNCHER"

echo "==> 安装 component 到系统目录（需要 sudo）"
TMP_XML="$(mktemp)"
trap 'rm -f "$TMP_XML"' EXIT
sed "s|@LIBEXEC@|$(dirname "$LAUNCHER")|g" "$PROJECT_DIR"/data/lattice.xml.in > "$TMP_XML"
# install -m 而非 cp：cp 在目标已存在时保留旧模式（上次若装成 600 会一直 600），
# 而 daemon 以当前用户身份读该文件，权限不对就静默不加载。
if ! run_sudo install -m 0644 "$TMP_XML" "$COMPONENT"; then
  echo "!! 写 $COMPONENT 失败（需要 root；IBus 只扫该目录，用户目录那份不生效）" >&2
  exit 1
fi
rm -f "$LEGACY_COMPONENT" # 清旧版兜底逻辑留下的同名副本
echo "==> component 已安装到 $COMPONENT"

echo "==> 重启 IBus"
ibus restart
# 自检：daemon 只扫系统目录且以当前用户身份读文件，权限不对会静默不加载（引擎凭空消失）。
sleep 2
if ibus list-engine 2>/dev/null | grep -q 'lattice'; then
  echo "==> 自检通过：ibus list-engine 已包含 lattice"
else
  echo "!! IBus 未加载「晶格语音」引擎。" >&2
  echo "!! 请检查 $COMPONENT 权限（需 644 且当前用户可读），然后 ibus restart。" >&2
  exit 1
fi

echo "==> 完成。GNOME 设置里把「晶格语音」加入输入源（或 ibus 自动发现）。"
