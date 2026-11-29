(async () => {
  // 逐键 AI 重排验证：空上文不动（LM 先验不可靠），有上文才按上文重排。
  const qa = (sel) => [...document.querySelectorAll(sel)];
  const q = (sel) => document.querySelector(sel);
  const wait = (ms = 50) => new Promise((r) => setTimeout(r, ms));
  const gridKey = (d) => qa("#grid .grid-key").find((e) => e.querySelector(".digit")?.textContent === d);
  const aiBtn = () => qa("#icon-row .icon-btn").find((e) => e.textContent === "AI");
  const resetAll = () => { const r = qa("#func-col .func-key")[1]; if (r) r.click(); if (q("#editor")) q("#editor").innerText = ""; };
  const setAi = (on) => { const a = aiBtn(); if ((a?.getAttribute("aria-pressed") === "true") !== on) a?.click(); };
  const typeCode = async (code) => { for (const d of code) { gridKey(d)?.click(); await wait(); } };
  const candRow = () => qa("#cand-row .cand").map((e) => e.textContent).slice(0, 6);
  const out = {};
  setAi(true);
  // ① 空上文：86(shui) 应保持 DP 原序（首位 谁）
  resetAll(); await wait();
  await typeCode("86"); await wait(80);
  qa("#pinyin-col .py-btn").find((e) => e.textContent === "shui")?.click(); await wait(800);
  out.emptyContext = candRow();
  // ② 上文「我」：86(shui) 应顶「睡」（我睡）
  resetAll(); await wait();
  await typeCode("96"); await wait(100);
  qa("#cand-row .cand")[0]?.click(); await wait(150);
  await typeCode("86"); await wait(80);
  qa("#pinyin-col .py-btn").find((e) => e.textContent === "shui")?.click(); await wait(800);
  out.withContext = { ctx: q("#editor")?.innerText.replace(/\n/g, ""), cand: candRow() };
  return out;
})()
