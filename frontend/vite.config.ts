import { fileURLToPath } from 'node:url'
import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

/**
 * 八个页面 + 一个落地页,各自独立 entry(不做 SPA 大包):
 * 构建产物 dist/<page>/index.html,由 ResourceHttpServer 按资源相对路径提供。
 * dev 时 /<page>/ 由 Vite 自带的目录回退指向根级 <page>/index.html。
 */
export const PAGES = [
  'problems',
  'contest',
  'stats',
  'search',
  'problem-view',
  'submissions',
  'testcases',
  'ai-tutor',
] as const

export type PageName = (typeof PAGES)[number]

const rootDir = new URL('.', import.meta.url)

function pageInput(): Record<string, string> {
  const input: Record<string, string> = {
    index: fileURLToPath(new URL('index.html', rootDir)),
  }
  for (const page of PAGES) {
    // html 入口放在根级 <page>/ 目录(Vite 多页标准布局),
    // 产物即 dist/<page>/index.html,与 ResourceHttpServer 的 /<page>/ 路由对齐;
    // 页面逻辑(main.ts/App.vue)仍在 src/pages/<page>/ 下。
    input[page] = fileURLToPath(new URL(`${page}/index.html`, rootDir))
  }
  return input
}

export default defineConfig({
  plugins: [vue()],
  // 相对基准:页面经 http://127.0.0.1:<port>/<page>/ 提供,产物内资源引用保持相对路径
  base: './',
  build: {
    outDir: 'dist',
    emptyOutDir: true,
    rollupOptions: {
      input: pageInput(),
      output: {
        entryFileNames: 'assets/[name]-[hash].js',
        chunkFileNames: 'assets/chunk-[hash].js',
        assetFileNames: 'assets/[name]-[hash][extname]',
      },
    },
  },
})
