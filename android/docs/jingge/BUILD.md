# 晶格输入法 · librime 构建链

> 第 1 步（native 底座）完成：librime + librime_jni 编译成功。
> 产物：`jingge/native/librime_jni.so`（76MB 含 debug，未 strip）、`librime.a`（142MB）。
> **真机冒烟测试全通过**（详见 `jingge/NATIVE_SMOKE.md`）：加载/启动/部署 schema/输入 ni→候选你/提交你。
> **仅简体中文**（用户确认，schema 只保留简体拼音相关，主推 flypy932 小鹤双拼九宫格）。

## 构建链总览

```
localhost/jingge-build          # 持久镜像 = yuyan-build + NDK r26d + CMake 3.31.6
  └─ 编译 trime/app/src/main/jni/   # 同文 jni（librime + librime_jni + boost + deps）
       ├─ librime/               # librime 本体 + deps(glog/leveldb/yaml-cpp/marisa-trie/opencc)
       ├─ librime_jni/           # JNI 封装（30+ Rime API，Java_com_osfans_trime_core_Rime_*）
       ├─ boost/                 # boost 源码（692MB，仓库内已有）
       └─ cmake/Boost.cmake      # ★ 已修改：跳过联网下载，直接用本地 boost/
```

## 构建命令（可复现）

```bash
# 1. configure（NDK toolchain + Ninja，arm64-v8a / android-34）
podman run --rm --entrypoint bash \
  -v $PWD/trime/app/src/main/jni:/jni:z \
  -v /tmp/opencode/librime-build:/build:z \
  localhost/jingge-build:latest -c "
export PATH=/opt/android-sdk/cmake/3.31.6/bin:\$PATH
cmake -S /jni -B /build -G Ninja \
  -DCMAKE_MAKE_PROGRAM=/opt/android-sdk/cmake/3.31.6/bin/ninja \
  -DCMAKE_TOOLCHAIN_FILE=/opt/android-sdk/ndk/26.3.11579264/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-34 \
  -DCMAKE_BUILD_TYPE=Release -DANDROID_STL=c++_shared"

# 2. 编译（生成 librime_jni/librime_jni.so + librime/lib/librime.a）
podman run --rm --entrypoint bash \
  -v $PWD/trime/app/src/main/jni:/jni:z \
  -v /tmp/opencode/librime-build:/build:z \
  localhost/jingge-build:latest -c "
export PATH=/opt/android-sdk/cmake/3.31.6/bin:\$PATH
cd /build && ninja rime_jni"
```

## 已踩的坑（记录备查）

1. **Boost.cmake 联网下载卡死**：原逻辑按 cwd 找 `boost-1.92.0.tar.xz`，找不到就 `file(DOWNLOAD)` GitHub（被墙卡死）。已改为**直接用仓库内 boost/ 源码**（`trime/app/src/main/jni/cmake/Boost.cmake`）。
2. **ninja 容器必须挂 `/jni`**：CMake 缓存记录 source=/jni，GLOB mismatch 触发 re-run，缺挂载报 `source directory /jni does not exist`。
3. **镜像无 make**：用 `-G Ninja`（SDK 自带 ninja）。
4. **.so 未 strip（76MB）**：release 需用 NDK `llvm-strip` 瘦身（预计 →15MB 左右），后续步骤处理。

## 自研 native 底座

- `jingge/native/librime_jni.so`：完整 Rime API（startupRime/processRimeKey/commitRimeComposition/getRimeContext/selectRimeCandidate/selectRimeSchema 等 30+ 函数）。
- JNI 命名空间为 **com.osfans.trime**（同文包名）。自研用自己包名时，需改 JNI 函数名或用 `RegisterNatives` 动态注册。
- 下一步：Java/Kotlin 绑定（用同文 `Rime.kt`/`RimeApi.kt` 蓝本）+ 自研九键 UI（左候选+右九键+0键）。
