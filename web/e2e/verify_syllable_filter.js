(async () => {
  const qa = (sel) => [...document.querySelectorAll(sel)];
  const q = (sel) => document.querySelector(sel);
  const state = () => ({
    top: q("#pinyin-bar")?.innerText.replace(/\n/g, ""),
    left: qa("#pinyin-col .py").map((e) => e.textContent),
    cand: qa("#cand-row .cand").map((e) => e.textContent),
  });
  const wait = (ms = 40) => new Promise((r) => setTimeout(r, ms));
  const digit = (d) => {
    const k = qa("#grid .grid-key").find((e) => e.querySelector(".digit")?.textContent === d);
    if (k) k.click();
  };
  const out = [];
  // 重输清空
  const res = qa("#func-col .func-key")[1];
  if (res) res.click();
  await wait();
  for (const d of ["6", "4", "4", "7"]) { digit(d); await wait(); }
  out.push({ step: "type 6447 (no picks)", ...state() });
  const ni = qa("#pinyin-col .py-btn").find((e) => e.textContent === "ni");
  if (ni) ni.click();
  await wait();
  out.push({ step: "pick ni", ...state() });
  return out;
})