import { fileURLToPath, URL } from 'node:url'

import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'

export default defineConfig({
  plugins: [vue()],
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src', import.meta.url)),
    },
  },
  css: {
    preprocessorOptions: {
      // resume-design 的模板组件使用 SCSS；modern-compiler 避免 legacy API 警告
      scss: { api: 'modern-compiler' },
    },
  },
  server: {
    port: 5173,
    // 监听所有网卡：评审用另一台设备（同一局域网）访问 http://<本机IP>:5173/ai-demo 时可达；
    // 仅影响开发服务器，正式部署由 nginx 容器监听 80
    host: true,
    // 开发环境把 /api 请求代理到后端，避免跨域问题（代理在服务端执行，其他设备访问同样生效）
    proxy: {
      '/api': {
        target: 'http://localhost:8080',
        changeOrigin: true,
      },
    },
  },
})
