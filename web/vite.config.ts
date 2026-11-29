// vite.config.ts — 晶格网页版 Vite 构建（替换自写 tools/serve.ts + esbuild）。
//   dev：vite（HMR，从根服务 data/ 静态文件）；build：vite build（tsc 前置 + 产物 dist/）。
//   data/（词库/音节/联想/重排模型 + wasm）非模块图，运行时经 URL 拉取：
//     dev 由 Vite 从项目根服务；build 后 closeBundle 复制 data/ → dist/data/。
import { defineConfig } from 'vite'
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { cpSync, realpathSync, rmSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import path from 'node:path'

const here = path.dirname(fileURLToPath(import.meta.url))

export default defineConfig({
  // 相对路径 base：产物 asset 引用为相对路径，部署到任意子路径（GitHub Pages /LatticeIME/、
  // 本地 preview）都正确，不硬编码 repo 名。data/ 本就相对路径 fetch，天然一致。
  base: './',
  plugins: [
    react(),
    tailwindcss(),
    {
      name: 'copy-data',
      closeBundle() {
        // web/data 是 → ../data 的 symlink；realpath 解析为真实目录再复制（cpSync 对顶层
        // symlink 不 dereference），产物为实体 dist/data/
        const src = realpathSync(path.join(here, 'data'))
        const dst = path.join(here, 'dist', 'data')
        rmSync(dst, { recursive: true, force: true })
        cpSync(src, dst, { recursive: true })
      },
    },
  ],
  server: { host: '::', port: 8123 },
  preview: { host: '::', port: 8123 },
  build: { outDir: 'dist', emptyOutDir: true },
})
