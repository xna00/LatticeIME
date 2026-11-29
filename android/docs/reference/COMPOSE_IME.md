# Compose 软键盘（自定义 IME）参考实现

> 来源：https://medium.com/@maksymkoval1/implementation-of-a-custom-soft-keyboard-in-android-using-compose-b8522d7ed9cd
> 仓库：https://github.com/Pretorian1/Custom-Soft-Keyboard
> 用途：验证晶格 IME「Compose 生命周期 owner」挂法，并提供键面交互细节参照。

---

## 关键要点（对照 lattice 现状）

1. **IME 窗口生命周期 owner（核心）**：`InputMethodService` 同时实现
   `LifecycleOwner` + `SavedStateRegistryOwner`，在 `onCreateInputView()` 里把
   owner 挂到 `window.window.decorView`（`setViewTreeLifecycleOwner` /
   `setViewTreeSavedStateRegistryOwner`）。
   → 与 lattice `LatticeImeService` 的挂法一致（我们挂在 `onCreate()`，更早）。
   我们多挂了 `ViewModelStoreOwner`，无害。

2. **生命周期事件**：`onCreate→ON_CREATE`、`onStartInputView→ON_RESUME`、
   `onFinishInputView→ON_PAUSE`、`onDestroy→ON_DESTROY`（ON_CREATE 须最后）。
   → lattice 用 `currentState` 赋值，等价；`onFinishInputView` 我们用 CREATED，
   文章用 ON_PAUSE（STARTED），可统一用事件写法对齐。

3. **根布局不要 `fillMaxSize()`**：文章键盘根 `Column` 用 `fillMaxWidth()`
   （wrap 高度）。lattice `NineKeyKeyboard` 根用 `fillMaxSize()` → 键盘渲染在
   屏幕顶部。改 `fillMaxWidth()` 即可锚到底部。

4. **长按连续重复（退格等）**：`combinedClickable` +
   `interactionSource.collectIsPressedAsState()` + 协程 `delay(60ms)` 循环，
   松手 `cancelChildren()` 取消。

5. **按键反馈**：`view.performHapticFeedback(KEYBOARD_TAP)` +
   `audioManager.playSoundEffect(FX_KEY_CLICK)`。lattice 目前只有自定义振动，
   可换成标准 haptic + 音效。

6. **IME 动作**：`CommitText → commitText`、`Enter → sendKeyEvent(KEYCODE_ENTER)`、
   `Delete → sendKeyEvent(KEYCODE_DEL)`。与 lattice commitText/backspaceChar 一致。
