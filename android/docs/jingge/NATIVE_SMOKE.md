# 晶格输入法 · native 冒烟测试（真机）

> 2026-11-24 在小米 11 Pro（<DEVICE_IP>:5555，Android 16/API 36）真机验证。
> **结论：librime + librime_jni 全链路跑通**（加载、启动、部署 schema、输入、提交）。

## 验证结果（全通过）

| 项 | 结果 |
|---|---|
| `System.loadLibrary("rime_jni")` | ✅ 无崩溃（JNI_OnLoad 成功） |
| `Rime.startupRime(fullCheck=true)` | ✅ 返回 OK，部署 schema 成功 |
| `getAvailableRimeSchemaList()` | ✅ 6 个 schema（luna_pinyin/…/stroke） |
| 引擎 ready（deploy 完成） | ✅ 约 7 秒 |
| `selectRimeSchema("luna_pinyin")` | ✅ true |
| 输入 `ni` | ✅ preedit=ni, input=你 |
| 候选 | ✅ 你 / 擬 / 尼 / 泥 / 呢 |
| 空格提交 | ✅ commit=你 |

## 关键实现要点（踩坑记录）

### 1. JNI_OnLoad 需要 Rime 类上所有 proto 类 + `handleRimeMessage`
librime_jni 的 `GlobalRefSingleton` 构造时 `FindClass`/`GetMethodID`：
- `com/osfans/trime/core/Rime` 静态方法 **`handleRimeMessage(I[Ljava/lang/Object;)V`**（native→Java 消息回调，必须存在，否则 JNI_OnLoad 抛 `NoSuchMethodError` 崩溃）
- `CandidateProto(String,String,String)`、`CommitProto(String)`、`ContextProto(CompositionProto,String,Int)`、
  `CompositionProto(Int,Int,Int,Int,String,String)`、`StatusProto(String,String,Boolean×7)`、
  `RimeResponse(CommitProto,CompositionProto,Candidates,StatusProto)`、
  `Candidates$Paged(ZZZI[LCandidateProto;)`、`Candidates$Bulk(II[LCandidateProto;)`、
  `SchemaItem(String,String)`、`RimeKeyEvent(IILjava/lang/String;)`
- 类必须放在 `com.osfans.trime.core` 包（JNI 硬编码该包名）。**自研换包名需改 JNI 函数名或用 RegisterNatives 动态注册**。

### 2. `libc++_shared.so` 必须一起打包
用 `-DANDROID_STL=c++_shared` 编译 → librime_jni.so 依赖 libc++_shared.so。
从 NDK 复制：`.../sysroot/usr/lib/aarch64-linux-android/libc++_shared.so` → jniLibs/arm64-v8a/。
否则 `dlopen failed: library "libc++_shared.so" not found`。

### 3. `default.custom.yaml` 决定 deploy 的 schema_list（关键！）
rime deploy 的 schema_list **来自 `userDir/default.custom.yaml` 的 patch**，不是 shared 的 default.yaml。
不写则 `build/` 只有 default.yaml（无字典），schema 全失败（`0 success, 6 failure`）。
内容：
```yaml
patch:
  schema_list:
    - schema: luna_pinyin
    - schema: luna_pinyin_simp
    ...
```

### 4. `AssetManager.list()` 判目录用 `isNullOrEmpty()`（不是 `!= null`）
`assets.list(path)` 对**文件返回空数组（非 null）**，`!= null` 会把文件当目录递归成目录。
必须 `if (!assets.list(from).isNullOrEmpty())`。

### 5. deploy 是异步的，需等 engine ready
`startupRime` 返回后 deploy 在后台（`start_maintenance`）。立即 `selectRimeSchema` 会失败（session 未就绪）。
轮询 `getCurrentRimeSchema().isNotEmpty()` 直到非空（实测约 7 秒）。

### 6. keycode 用 ASCII char code
同文 `KeyValue.fromKeyEvent`：优先 `event.unicodeChar`。`processRimeKey('n'.code, 0)`，空格=' '.code。

### 7. 16KB 对齐警告（真机弹出的系统对话框）
Android 16 对未 16KB 对齐的 .so 弹警告。小米 11 Pro 内核 4KB，**不影响功能**（点「确定」继续）。
打包 release 时用 NDK 16KB 对齐（`-Wl,-z,max-page-size=16384` 或 `zipalign -P 16`）消除。

### 8. 签名不匹配（开发阶段）
每次构建 debug keystore 似乎不同（`INSTALL_FAILED_UPDATE_INCOMPATIBLE`）。开发阶段用卸载重装。
（排查：可能是 gradle 缓存卷 debug.keystore 问题，后续用固定签名配置。）

## 最小验证 app 结构（lattice/）

```
lattice/
├── app/
│   ├── src/main/
│   │   ├── AndroidManifest.xml        # 最小 app（MainActivity，无 IME service）
│   │   ├── jniLibs/arm64-v8a/
│   │   │   ├── librime_jni.so         # 5.1MB（stripped，原 76MB）
│   │   │   └── libc++_shared.so       # 1.8MB
│   │   ├── assets/rime/               # 同文 shared/ 解引用复制（11MB，6 schema）
│   │   └── java/
│   │       ├── com/osfans/trime/core/ # Rime.kt + proto 类（JNI 硬编码包名）
│   │       └── com/xna/lattice/       # MainActivity（冒烟测试）
│   ├── build.gradle
│   └── gradle/wrapper/
├── build.gradle / settings.gradle / gradle.properties / gradlew
└── gradle/libs.versions.toml          # AGP 8.12.2 / Kotlin 2.3 / API36
```

构建：`podman run ... -v yuyan-gradle-cache:/root/.gradle localhost/yuyan-build:latest -c './gradlew :app:assembleDebug'`
（复用国内 Maven 镜像 init.gradle，见 `ime/.cache/init.gradle`）。

## 下一步
- 自研 Java 层完整 Rime 绑定（换包名 com.xna.lattice → 需改 JNI 或 RegisterNatives）
- 九键 UI（左候选 + 右九键 3×3 + 0 键 + 功能列，照百度实测布局）
- 简体中文方案：flypy932（小鹤双拼九宫格）主推 + 米旮旯3 兼容 + T9 全拼兜底
- 移植 flypy932/migala3 schema 到 assets/rime
