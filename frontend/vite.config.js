import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

// 开发服务器：5173；/api 代理到 Spring Boot 8080（含 SSE 流式）
export default defineConfig({
  plugins: [vue()],
  server: {
    port: 5173,
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
})
