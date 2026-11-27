import { defineConfig } from 'vite'
import vue from '@vitejs/plugin-vue'
import path from 'path'
import { existsSync, readFileSync, mkdirSync, openSync, closeSync } from 'node:fs'
import { spawn } from 'node:child_process'
import { get } from 'node:http'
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
      const runtime = path.join(project, '.runtime/face-local')
      mkdirSync(runtime, { recursive: true })
      let launching = false
      let nextAttempt = 0
      let stopped = false
      let child: ReturnType<typeof spawn> | undefined
      const probe = () => new Promise<'ready' | 'absent' | 'unhealthy'>(resolve => {
        const req = get('http://127.0.0.1:8091/health', { timeout: 2000 }, response => {
          let body = ''
          response.on('data', chunk => { body += chunk })
          response.on('end', () => {
            try {
              const health = JSON.parse(body)
              resolve(response.statusCode === 200 && health.status === 'ready'
                && health.modelVersion === 'yunet-sface-fivepoint-v2' ? 'ready' : 'unhealthy')
            } catch { resolve('unhealthy') }
          })
        })
        req.on('timeout', () => req.destroy())
        req.on('error', (error: NodeJS.ErrnoException) => resolve(error.code === 'ECONNREFUSED' ? 'absent' : 'unhealthy'))
      })
      const ensureReady = async () => {
        if (stopped || launching || Date.now() < nextAttempt) return
        launching = true
        try {
          const state = await probe()
          if (state === 'ready') return
          if (state === 'unhealthy') {
            server.config.logger.warn('8091 is listening but face health/version is invalid. Check .runtime/face-local.')
            nextAttempt = Date.now() + 30000
            return
          }
          if (child && child.exitCode === null && child.pid) return
          const script = path.join(project, '09-face-inference/app.py')
          const pythonFile = path.join(runtime, 'python-path.txt')
          const projectPython = path.join(project, '09-face-inference/.venv/Scripts/python.exe')
          const python = existsSync(projectPython) ? projectPython
            : existsSync(pythonFile) ? readFileSync(pythonFile, 'utf8').trim() : projectPython
          const windowlessPython = path.join(path.dirname(python), 'pythonw.exe')
          const executable = existsSync(windowlessPython) ? windowlessPython : python
          if (!existsSync(python)) {
            server.config.logger.warn('Face Python environment missing. Run 配置人脸环境.cmd.')
            nextAttempt = Date.now() + 30000
            return
          }
          const secret = readFileSync(faceConfig, 'utf8').match(/^mes\.face\.secret\s*=([^\r\n]+)/m)?.[1]?.trim()
          if (!secret || secret.length < 32) {
            server.config.logger.warn('Face service secret missing in local configuration.')
            nextAttempt = Date.now() + 30000
            return
          }
          const out = openSync(path.join(runtime, 'autostart.stdout.log'), 'a')
          const err = openSync(path.join(runtime, 'autostart.stderr.log'), 'a')
          try {
            child = spawn(executable, [script], {
              cwd: project, windowsHide: true, detached: false, stdio: ['ignore', out, err],
              env: { ...process.env, MES_FACE_SECRET: secret },
            })
          } finally { closeSync(out); closeSync(err) }
          child.once('error', error => {
            server.config.logger.warn('Face startup failed: ' + error.message)
            child = undefined
          })
          child.once('exit', code => {
            if (!stopped) server.config.logger.warn('Face process exited (' + code + '). See .runtime/face-local/autostart.stderr.log')
            child = undefined
            nextAttempt = Date.now() + 30000
          })
          child.unref()
          nextAttempt = Date.now() + 10000
          server.config.logger.info('Starting face inference; models may take a minute to load.')
        } finally { launching = false }
      }
      const timer = setInterval(() => { void ensureReady().catch(error => server.config.logger.warn(String(error))) }, 5000)
      timer.unref()
      void ensureReady().catch(error => server.config.logger.warn(String(error)))
      server.httpServer?.once('close', () => { stopped = true; clearInterval(timer) })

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
