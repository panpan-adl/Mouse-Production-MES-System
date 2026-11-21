import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import path from 'path'
import { existsSync, readFileSync } from 'node:fs'
import { spawn } from 'node:child_process'
import { createConnection } from 'node:net'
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
    configureServer(server) {
      if (process.platform !== 'win32' || server.config.env.VITE_FACE_LOGIN !== '1' || !existsSync(faceConfig)) return
      if (!/^mes\.face\.enabled\s*=\s*true\s*$/m.test(readFileSync(faceConfig, 'utf8'))) return
      const connection = createConnection({ host: '127.0.0.1', port: 8091 })
      connection.once('connect', () => connection.destroy())
      connection.once('error', (error: NodeJS.ErrnoException) => {
        connection.destroy()
        if (error.code !== 'ECONNREFUSED') return
        const script = path.join(project, '09-face-inference/Start-FaceInference.ps1')
        const legacy = path.join(project, '.runtime/face-local/Start-FaceInference.ps1')
        const python = path.join(project, '09-face-inference/.venv/Scripts/python.exe')
        const launcher = !existsSync(python) && existsSync(legacy) ? legacy : script
        const child = spawn('powershell.exe', [
          '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', launcher,
        ], { cwd: project, windowsHide: true, detached: true, stdio: 'ignore' })
        child.once('error', error => server.config.logger.warn('Face inference startup failed: ' + error.message))
        child.once('exit', code => {
          if (code) server.config.logger.warn('Face inference exited. Check 09-face-inference/README.md.')
        })
        child.unref()
      })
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
