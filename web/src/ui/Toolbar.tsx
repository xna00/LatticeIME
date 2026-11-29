// Toolbar.tsx — 顶栏：标题 + APK 下载（动态算 URL）+ 重置/复制/刷新按钮。
//   APK 下载链接由 metadata.json（CI 构建时生成，随站点发布）动态计算：读 fileName/versionName，
//   href = downloads/<fileName>。站点无 metadata（本地 dev）时不显示下载按钮。

import { useEffect, useState } from "react";

type ApkMeta = { versionCode: number; versionName: string; fileName: string };

export function Toolbar({ onReset, onCopy }: { onReset: () => void; onCopy: () => void }) {
  // 动态下载元数据：加载失败（本地 dev 无 metadata.json）→ 不显示 APK 按钮。
  const [apk, setApk] = useState<ApkMeta | null>(null);
  useEffect(() => {
    fetch("metadata.json")
      .then((r) => (r.ok ? r.json() : Promise.reject(new Error(String(r.status)))))
      .then((m: ApkMeta) => setApk(m))
      .catch(() => setApk(null));
  }, []);

  return (
    <div className="flex items-center justify-between gap-2 shrink-0">
      <span className="text-[13px] text-[#888] font-semibold tracking-[0.5px]">晶格输入法 · 网页版</span>
      <div className="flex items-center gap-2">
        {apk && (
          <a className="border border-[#ccc] bg-white text-[#555] text-[12px] px-2.5 py-[3px] rounded-[6px] cursor-pointer touch-manipulation active:bg-[#f0f2f7] no-underline" href={`downloads/${apk.fileName}`} download title={`下载 Android 安装包 v${apk.versionName}`}>APK</a>
        )}
        <button className="border border-[#ccc] bg-white text-[#555] text-[12px] px-2.5 py-[3px] rounded-[6px] cursor-pointer touch-manipulation active:bg-[#f0f2f7]" type="button" title="清除用户词和开关等本地记录" onClick={onReset}>重置</button>
        <button className="border border-[#ccc] bg-white text-[#555] text-[12px] px-2.5 py-[3px] rounded-[6px] cursor-pointer touch-manipulation active:bg-[#f0f2f7]" type="button" title="复制状态栏内容" onClick={onCopy}>复制</button>
        <button className="border border-[#ccc] bg-white text-[#555] text-[12px] px-2.5 py-[3px] rounded-[6px] cursor-pointer touch-manipulation active:bg-[#f0f2f7]" type="button" title="刷新页面" onClick={() => location.reload()}>⟳ 刷新</button>
      </div>
    </div>
  );
}
