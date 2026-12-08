# AGENTS.md — 晶格输入法（LatticeIME）

## 结构 / 数据流

- **单仓**：LatticeIME 为单一 git 仓，含 `data/`（共享真源）、`web/`（TS 蓝本，data 为 gitignored 副本）、`android/`（Kotlin 移植）。改数据只改 `data/`。
- **android 取数**：构建经 `sourceSets.main.assets.srcDir("../../data")` 原地打包（AGP 不支持 assets 外 symlink）；单测经 `lattice.assets` 读 `data/`。
- **web 取数**：`web/data/` 为 gitignored 副本（共享复制 + `gen:assoc` 重建联想）。

## 构建 / 测试

- web：`npm run dev`（vite HMR）/ `npm test`（vitest）/ `npm run gen:assoc`（重建联想）/ `npm run build`。
- android（构建镜像 `lattice-build` 自含链，见 `android/Dockerfile`；首次构建镜像：
  `podman build -t lattice-build -f android/Dockerfile .`）：

```bash
# 在 LatticeIME 仓库根执行

# 推荐：常驻构建容器（复用 gradle daemon，省每次容器+JVM 冷启动；一次建，之后 exec）。
#   源码 bind mount 固定（host 改动实时可见）；named volume 存 gradle 缓存；daemon 随容器常驻。
podman run -d --name lattice-builder \
  -v $PWD:/project:z -v lattice-gradle-cache:/root/.gradle \
  lattice-build sleep infinity

# 之后每次构建（复用热 daemon：首次 exec 起 daemon ~1m，之后 ~11s 起跳；源改时 R8 ~40s）
podman exec lattice-builder bash -c \
  'cd /project/android && gradle :app:assembleDebug :app:testDebugUnitTest --console=plain'
```

- 不用时 `podman rm -f lattice-builder`（named volume 保留缓存，重建容器不丢）；仓库路径变了需重建容器（bind mount 固定于创建时）。
- 一次性/无常驻容器兜底：`podman run --rm --entrypoint bash -v $PWD:/project:z -v lattice-gradle-cache:/root/.gradle lattice-build -c 'cd /project/android && gradle :app:assembleDebug :app:testDebugUnitTest --console=plain'`。

- 真机 E2E：`android/test/e2e.sh`（设备 `<DEVICE_IP>:5555`）。

## 工作流

- 新功能先 **web 原型验证**，通过后移植 android（见「约定 · 同步」）。
- 改动先建分支 `feat/xxx`，分支上可随意提交（WIP 允许）；验证后 `git switch master && git merge --squash <branch>` 单条提交，`git branch -d <branch>` 删分支。
- **提交后自动 push**（用户约定，2026-12-02）：`git commit` 成功即 `git push origin main`，无需再问。

## 约定

- **提交带 scope**：`类型(scope): 描述`，scope ∈ `web`/`android`/`data`/`docs`，描述 ≤20 字「动词+对象」。
  web↔android 同步改动（同一提交改两端）用双 scope：`类型(web,android): 描述`（如 `fix(web,android): 空格候选上屏防双振动`）。
- **web ↔ android 同步**：引擎逻辑以 web 为蓝本移植，语义一致；改一端须同步另一端，或注明「仅单端」。
  `git log --oneline | grep -E "\((web|android)\)"` 逐对对照，单端无对应即不同步。
- 变更与现仓风格一致。
- AI 改动先展示 `git diff`，批准后才提交。
