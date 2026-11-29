# 输入法构建说明（国内镜像版）

目录：

```
ime/
├── trime/          同文 v3.3.13 基座（fork 自 osfans/trime）
├── yuyan/          语燕 v20261114 基座（fork 自 gurecn/YuyanIme）
├── .cache/         镜像用的离线资源（gradle 发行版、init.gradle、keystore 模板）
└── BUILD.md        本文件
```

## 一、镜像配置

所有工具链都走国内源。实测速度对比（本机，同一时段）：

| 资源 | 官方源 | 国内镜像 | 提升 |
|---|---|---|---|
| Gradle 发行版 | services.gradle.org ~190 KB/s | 腾讯云 2.7–3.7 MB/s | ~15× |
| Maven Central | repo1.maven.org 131 KB/s | 腾讯 maven-public 2.2 MB/s | ~17× |
| Google Maven | dl.google.com 慢 | 阿里云 google / 腾讯 public | — |
| Gradle Plugin Portal | plugins.gradle.org 慢 | 阿里云 gradle-plugin | — |
| GitHub raw（大文件） | raw.githubusercontent 8–100 KB/s | ghfast.top ~95 KB/s | ~3–10× |
| JDK | api.adoptium.net | 清华 TUNA Adoptium | — |
| Android SDK/NDK/CMake | dl.google.com | 腾讯 AndroidSDK 镜像 | — |

### 1.1 Gradle 发行版

wrapper 默认从 services.gradle.org 拉，已用腾讯镜像**预置**到 gradle 缓存卷：

```sh
curl -L -o gradle-9.8.1-bin.zip https://mirrors.cloud.tencent.com/gradle/gradle-9.8.1-bin.zip
# wrapper 的哈希目录 = MD5(distributionUrl) 转 36 进制
# 9.8.1 -> a2l6ltp3k1vth6lwipzm5p2jp
# 8.13  -> 5xuhj0ry160q40clulazy9h7d
podman run --rm -v trime-gradle-cache:/g -v $PWD/.cache/gradle:/c:z alpine \
  sh -c 'mkdir -p /g/wrapper/dists/gradle-9.8.1-bin/a2l6ltp3k1vth6lwipzm5p2jp &&
         cp /c/gradle-9.8.1-bin.zip /g/wrapper/dists/gradle-9.8.1-bin/a2l6ltp3k1vth6lwipzm5p2jp/'
```

之后 `./gradlew` 直接解压本地 zip，不再联网。

### 1.2 Maven / 插件仓库

`.cache/init.gradle` 由 init 脚本机制注入（`$GRADLE_USER_HOME/init.d/00-mirrors.gradle`），
镜像顺序：

1. `https://mirrors.cloud.tencent.com/nexus/repository/maven-public/`
2. `https://maven.aliyun.com/repository/google`
3. `https://maven.aliyun.com/repository/gradle-plugin`
4. `https://maven.aliyun.com/repository/public`

上游 `google()/mavenCentral()/gradlePluginPortal()` 自动排到镜像之后做 fallback，
镜像缺件不影响构建。已验证：全新缓存下 `--info` 显示下载全部来自
`mirrors.cloud.tencent.com`。

**jitpack 例外**：`com.github.*` 构件没有国内镜像（腾讯只代理 POM 不代理 AAR），
而 Gradle 6+ 要求元数据与构件同源，会直接报 `Could not find xxx.aar`。
init 脚本因此把 `https://jitpack.io` 放在最前，并加 `includeGroupByRegex "com\\.github\\..*"`
做内容过滤——只有 `com.github.*` 走 jitpack，其余不受影响。

### 1.3 GitHub

大文件/大仓库走 `ghfast.top` 前缀（git 和 raw 都支持）：

```sh
git -c url."https://ghfast.top/https://github.com/".insteadOf=https://github.com/ \
    clone --depth 1 <repo>
curl -L "https://ghfast.top/https://raw.githubusercontent.com/<user>/<repo>/<sha>/<path>"
```

GitHub 大文件（>20MB）单连接会被限速/截断，用 `curl -C -` 断点续传循环补齐。

### 1.4 JDK / Android SDK

- JDK 25（trime 需要）：`https://mirrors.tuna.tsinghua.edu.cn/Adoptium/25/jdk/x64/linux/`
- JDK 17（语燕需要）：thyrlian/android-sdk 镜像自带 17.0.12
- Android SDK/NDK/CMake：容器镜像里已装好，无需重复下载
  - `platforms;android-37.0`、`build-tools;37.0.0`、`cmake;4.1.2`、`ndk;30.0.16248370`

### 1.5 apt（可选）

容器内如遇 `apt-get` 慢，把 `/etc/apt/sources.list.d/ubuntu.sources` 换成
`mirrors.aliyun.com` 或 `mirrors.tuna.tsinghua.edu.cn`。

## 二、构建

### 2.1 同文 Trime（arm64）

镜像：`localhost/trime-build`（JDK 25 + SDK 37 + BT 37 + CMake 4.1.2 + NDK 30）

```sh
podman run --rm --entrypoint bash \
  -v <trime-repo>:/project:z \
  -v trime-gradle-cache:/root/.gradle \
  -v trime-android-home:/root/.android \
  -e ANDROID_HOME=/opt/android-sdk \
  localhost/trime-build -c '
    export PATH=/opt/jdk25/bin:$PATH
    cd /project && BUILD_ABI=arm64-v8a make debug'
```

产物：`trime/app/build/outputs/apk/debug/*.apk`
包名 `com.osfans.trime.debug`（debug 分支自带 `.debug` 后缀，与已装的
`com.osfans.trime` 共存，无需改 `applicationId`）。

**`trime-android-home` 卷是必须的**：AGP 的 debug 签名用 `$HOME/.android/debug.keystore`，
不挂卷的话每次 `--rm` 重建都会生成新密钥，重装就报签名不一致。卷里已放好固定 keystore
（alias `androiddebugkey` / 口令 `android`，标准 debug 参数）。

### 2.2 语燕 YuyanIme（arm64）

镜像：`localhost/yuyan-build`（JDK 17 + SDK 36 + BT 36），**不需要 NDK**
（Rime 引擎和手写引擎是预编译 `.so`）。

签名：`yuyan/keystore/keystore.properties`（自签，`ime.jks`）。

```sh
podman run --rm --entrypoint bash \
  -v <yuyan-repo>:/project:z \
  -v yuyan-gradle-cache:/root/.gradle \
  -e ANDROID_HOME=/opt/android-sdk \
  localhost/yuyan-build -c 'cd /project && ./gradlew :app:assembleDebug'
```

产物：`yuyan/app/build/outputs/apk/offline/debug/*.apk`
（包名 `com.yuyan.pinyin.offline.debug`，`flavor=offline` + `buildType=debug`）

## 三、备注

- `ime/.cache/init.gradle` 是唯一需要维护的镜像脚本，改完复制进各 gradle 卷的 `init.d/` 即可。
- 语燕的 Rime 词库大文件（`pinyin.table.bin` 68MB、`stroke.prism.bin` 41MB、
  `hw/rec.nb` 17MB）已随源码落到 `yuyan/yuyansdk/src/main/assets/`。

### 3.1 Trime 子模块 `librime-lua` 索引被清空

现象：CMake configure 报
`librime/plugins/librime-lua does not contain a CMakeLists.txt`，
`git -C .../librime-lua status` 显示整个目录都是 `D`（暂存删除）。

原因：该子模块的 git 索引被清空（0 条目），文件本身还在 git 对象里，
磁盘上只剩 `.git` 和 `thirdparty` 软链。修复：

```sh
cd <trime-repo>
GD=$PWD/.git/modules/librime-lua
WT=$PWD/app/src/main/jni/librime-lua
git --git-dir=$GD --work-tree=$WT reset --hard HEAD
ls $WT/CMakeLists.txt   # 应存在
```

注意 `git submodule update` 不一定能修（索引空时它认为已 checkout）。
修完后 `.cxx` 缓存可复用，增量重编约 1.5 分钟。

### 3.2 `patches/lua.patch` 报 "does not apply"

属正常：`make debug` 会先 `-git apply`（失败也继续），而该文件在仓库里
已经是打好补丁的内容。`librime-lua-deps` 的 `git status` 显示 `M lua5.4/liolib.c` 即为此。

### 3.3 首次安装后键盘空白

Trime 首启必须先完成部署（Rime 词典编译，约 1–2 分钟），部署期间
`TrimeInputMethodService` 打印 `ThemeScope is not ready yet; deferring input view creation`，
键盘区域是空白。跑一遍 Setup 向导（选「使用应用专属存储空间」→ 完成）会触发部署，
`logcat` 里出现 `update db entry: ...` 就是在建词典，等它刷完即可。
