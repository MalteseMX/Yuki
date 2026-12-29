import { app, safeStorage } from 'electron'
import { existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'

interface StoredRecord {
  encrypted: boolean
  value: string
}

type StoreFile = Record<string, StoredRecord>

function storePath(): string {
  return join(app.getPath('userData'), 'secure-store.json')
}

function readAll(): StoreFile {
  const file = storePath()
  if (!existsSync(file)) return {}
  try {
    const parsed = JSON.parse(readFileSync(file, 'utf8'))
    if (parsed && typeof parsed === 'object' && !Array.isArray(parsed)) {
      return parsed as StoreFile
    }
  } catch {
    // ignore corrupt file
  }
  return {}
}

function writeAll(data: StoreFile): void {
  const file = storePath()
  mkdirSync(dirname(file), { recursive: true })
  writeFileSync(file, JSON.stringify(data, null, 2), { encoding: 'utf8', mode: 0o600 })
}

export function secureGet(key: string): string | null {
  if (!key) return null
  const entry = readAll()[key]
  if (!entry || typeof entry.value !== 'string') return null
  if (!entry.encrypted) return entry.value
  if (!safeStorage.isEncryptionAvailable()) return null
  try {
    return safeStorage.decryptString(Buffer.from(entry.value, 'base64'))
  } catch {
    return null
  }
}

export function secureSet(key: string, value: string): void {
  if (!key) return
  const data = readAll()
  if (safeStorage.isEncryptionAvailable()) {
    const cipher = safeStorage.encryptString(value)
    data[key] = { encrypted: true, value: cipher.toString('base64') }
  } else {
    data[key] = { encrypted: false, value }
  }
  writeAll(data)
}

export function secureDelete(key: string): void {
  if (!key) return
  const data = readAll()
  if (key in data) {
    delete data[key]
    writeAll(data)
  }
}
