import { protocol, net } from 'electron'
import { existsSync, statSync } from 'node:fs'
import { join, normalize, resolve } from 'node:path'
import { pathToFileURL } from 'node:url'

export const APP_SCHEME = 'app'
export const APP_HOST = 'yuki'
export const APP_ORIGIN = `${APP_SCHEME}://${APP_HOST}`

/**
 * Must be called synchronously BEFORE `app.whenReady()` so `BrowserRouter`,
 * IndexedDB, `crypto.randomUUID()`, and Clipboard API treat `app://yuki` as a
 * standard secure origin.
 */
export function registerAppSchemePrivileges(): void {
  protocol.registerSchemesAsPrivileged([
    {
      scheme: APP_SCHEME,
      privileges: {
        standard: true,
        secure: true,
        supportFetchAPI: true,
        corsEnabled: true,
        stream: true
      }
    }
  ])
}

/**
 * Serves built renderer assets from `rendererDir` with path-traversal protection
 * and automatic SPA fallback to `index.html`.
 */
export function registerAppProtocol(rendererDir: string): void {
  const rootDir = resolve(rendererDir)
  const indexFile = join(rootDir, 'index.html')

  protocol.handle(APP_SCHEME, async (request) => {
    try {
      const url = new URL(request.url)
      if (url.hostname !== APP_HOST) {
        return new Response('Forbidden', { status: 403 })
      }

      const rawPath = decodeURIComponent(url.pathname || '/')
      const cleanRel = normalize(rawPath).replace(/^([/\\])+/, '')
      const candidate = resolve(rootDir, cleanRel)

      let targetFile = indexFile
      if (candidate.startsWith(rootDir) && existsSync(candidate) && statSync(candidate).isFile()) {
        targetFile = candidate
      }

      return await net.fetch(pathToFileURL(targetFile).toString())
    } catch {
      return new Response('Not Found', { status: 404 })
    }
  })
}
