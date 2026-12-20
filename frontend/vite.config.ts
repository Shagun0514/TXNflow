import { defineConfig, loadEnv } from 'vite'
import react from '@vitejs/plugin-react'

export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, '.', '')

  return {
    plugins: [react()],
    server: {
      proxy: Object.fromEntries(['/api', '/oauth2', '/login', '/logout'].map((path) => [path, {
        target: env.VITE_PROXY_TARGET || 'http://127.0.0.1:8080',
        changeOrigin: true,
      }])),
    },
  }
})
