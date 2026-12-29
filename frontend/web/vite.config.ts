import path from 'node:path';
import tailwindcss from '@tailwindcss/vite';
import react from '@vitejs/plugin-react';
import { defineConfig } from 'vite';

const apiProxyTarget = process.env.VITE_API_PROXY_TARGET ?? 'http://127.0.0.1:8080';
const browserGatewayTarget = process.env.VITE_BROWSER_GATEWAY_TARGET ?? 'http://127.0.0.1:8085';

export default defineConfig({
  devtools: {
    apply: 'serve',
  },
  plugins: [react(), tailwindcss()],
  resolve: {
    alias: {
      '@': path.resolve(import.meta.dirname, './src'),
    },
  },
  server: {
    host: true,
    port: 5173,
    proxy: {
      '/api/v1/ws': {
        target: apiProxyTarget,
        changeOrigin: true,
        ws: true,
      },
      '/api': {
        target: apiProxyTarget,
        changeOrigin: true,
      },
      '/healthz': {
        target: apiProxyTarget,
        changeOrigin: true,
      },
      '/ws/rfb': {
        target: browserGatewayTarget,
        changeOrigin: true,
        ws: true,
      },
      '/ws/control': {
        target: browserGatewayTarget,
        changeOrigin: true,
        ws: true,
      },
    },
  },
});
