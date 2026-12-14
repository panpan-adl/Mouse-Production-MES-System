import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import path from 'path'
import { existsSync, readFileSync } from 'node:fs'
import type { Plugin } from 'vite'

const project = path.resolve(__dirname, '..')
const faceConfig = path.join(project, '01-backend/config/application.properties')

function localFaceService(): Plugin {
  return {
    name: 'mouse-mes-local-face',
    config() {
      if (process.platform !== 'win32' || !existsSync(faceConfig)) return
      if (!/^mes\.face\.enabled\s*=\s*true\s*$/m.test(readFileSync(faceConfig, 'utf8'))) return
      process.env.VITE_FACE_LOGIN ??= '1'
    },

  }
}

export default defineConfig({
  plugins: [vue(), localFaceService()],
  resolve: {
    alias: {
      '@': path.resolve(__dirname, './src'),
    },
  },
  server: {
    proxy: {
      '/api': {
        target: process.env.VITE_PROXY_TARGET || 'http://localhost:8080',
        changeOrigin: true,
        ws: true,
      },
    },
  },
})
