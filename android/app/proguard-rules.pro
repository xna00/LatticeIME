# R8 keep 规则（仅 release 生效，见 build.gradle minifyEnabled）。
#   规则尽量窄：只为「反射/JNI 按名访问」的入口做 keep，其余交给 R8 正常裁剪。

# 1) IME 服务按类名反射挂接 ViewTree owner（LatticeImeService.setViewTreeOwner）。
#    Kotlin object + @JvmStatic set(View, owner)：类名/方法名/参数类型都不能变。
-keep class androidx.lifecycle.ViewTreeLifecycleOwner { *; }
-keep class androidx.lifecycle.ViewTreeViewModelStoreOwner { *; }
-keep class androidx.savedstate.ViewTreeSavedStateRegistryOwner { *; }

# 2) ONNX Runtime：native 侧按 Java 类/方法名回调，禁止混淆。
-keep class ai.onnxruntime.** { *; }

# 3) kotlinx.serialization：@Serializable 生成的 serializer（库自带 consumer rules，这里兜底防误删）。
-keepclassmembers @kotlinx.serialization.Serializable class ** { *** Companion; }
-keepclasseswithmembers class ** { kotlinx.serialization.KSerializer serializer(...); }

# 4) 快捷回复无障碍服务：微信按类名字符串白名单匹配（contains），这三个类名不能被混淆。
#    Manifest 引用的组件 R8 默认 keep，这里显式兜底（防微信白名单匹配失效 + 反射按名）。
-keep class com.xna.lattice.QuickActionService
-keep class com.google.android.accessibility.selecttospeak.SelectToSpeakService
-keep class com.dianming.phoneapp.MyAccessibilityService
