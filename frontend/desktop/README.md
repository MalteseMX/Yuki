# Yuki Desktop (Tauri v2)

Lightweight cross-platform desktop client for Yuki (Windows, macOS, Linux), powered by Tauri v2 and reusing `@yuki/web` + `@yuki/core` directly with zero duplicated UI code.

- Default backend API: `https://yuki-api.maltese.app` (configurable in-app via Server Settings or `VITE_API_BASE_URL`)
- CORS-free Rust HTTP transport via `tauri-plugin-http`
- Deep-link OAuth callback scheme: `yuki://auth/oauth-callback`
- Native system tray, single-instance lock, persisted window bounds & theme sync

## Development

Run from `frontend/`:

```bash
pnpm install
pnpm --filter @yuki/desktop dev
```

## Checks & Packaging

```bash
pnpm --filter @yuki/desktop fmt:check
pnpm --filter @yuki/desktop clippy
pnpm --filter @yuki/desktop build
```
