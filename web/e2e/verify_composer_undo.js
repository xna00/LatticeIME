(async () => {
  const qa = (sel) => [...document.querySelectorAll(sel)];
  const state = () => ({
    top: document.querySelector("#pinyin-bar")?.innerText.replace(/\n/g, ""),
    picked: qa("#pinyin-bar .pbar-picked").map((e) => e.textContent),
    left: qa("#pinyin-col .py").map((e) => e.textContent),
  });
  const wait = (ms = 30) => new Promise((r) => setTimeout(r, ms));
  const digit = (d) => {
    const k = qa("#grid .grid-key").find((e) => e.querySelector(".digit")?.textContent === d);
    if (k) k.click();
  };
  const leftClick = (t) => {
    const b = qa("#pinyin-col .py-btn").find((e) => e.textContent === t);
    if (b) b.click();
  };
  const bs = () => {
    const b = qa("#func-col .func-key")[0];
    if (b) b.click();
  };
  const out = [];
  for (const d of ["6", "4", "4", "7"]) { digit(d); await wait(); }
  out.push({ step: "type 6447", ...state() });
  leftClick("ni"); await wait();
  out.push({ step: "pick ni", ...state() });
  leftClick("hao"); await wait();
  out.push({ step: "pick hao", ...state() });
  bs(); await wait();
  out.push({ step: "backspace1 → undo hao", ...state() });
  bs(); await wait();
  out.push({ step: "backspace2 → undo ni", ...state() });
  return out;
})