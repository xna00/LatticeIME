// Toolbar.tsx — 顶栏：标题 + 重置/复制/刷新按钮。

export function Toolbar({ onReset, onCopy }: { onReset: () => void; onCopy: () => void }) {
  return (
    <div className="flex items-center justify-between gap-2 shrink-0">
      <span className="text-[13px] text-[#888] font-semibold tracking-[0.5px]">晶格输入法 · 网页版</span>
      <div className="flex items-center gap-2">
        <a className="border border-[#ccc] bg-white text-[#555] text-[12px] px-2.5 py-[3px] rounded-[6px] cursor-pointer touch-manipulation active:bg-[#f0f2f7] no-underline" href="downloads/app-debug.apk" download title="下载 Android 安装包（随站点发布）">APK</a>
        <button className="border border-[#ccc] bg-white text-[#555] text-[12px] px-2.5 py-[3px] rounded-[6px] cursor-pointer touch-manipulation active:bg-[#f0f2f7]" type="button" title="清除用户词和开关等本地记录" onClick={onReset}>重置</button>
        <button className="border border-[#ccc] bg-white text-[#555] text-[12px] px-2.5 py-[3px] rounded-[6px] cursor-pointer touch-manipulation active:bg-[#f0f2f7]" type="button" title="复制状态栏内容" onClick={onCopy}>复制</button>
        <button className="border border-[#ccc] bg-white text-[#555] text-[12px] px-2.5 py-[3px] rounded-[6px] cursor-pointer touch-manipulation active:bg-[#f0f2f7]" type="button" title="刷新页面" onClick={() => location.reload()}>⟳ 刷新</button>
      </div>
    </div>
  );
}
