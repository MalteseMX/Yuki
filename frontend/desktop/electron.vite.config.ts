import { resolve } from 'path'
import tailwindcss from '@tailwindcss/vite'
import react from '@vitejs/plugin-react'
import { defineConfig } from 'electron-vite'

export default defineConfig({
  main: {},
  preload: {},
  renderer: {
    root: resolve('../web'),
    publicDir: resolve('../web/public'),
    build: {
      outDir: resolve('out/renderer'),
      emptyOutDir: true,
      rollupOptions: {
        input: resolve('../web/index.html')
      }
    },
    resolve: {
      alias: {
        '@': resolve('../web/src')
      }
    },
    plugins: [react(), tailwindcss()]
  }
})
