# Yuki Desktop

Cross-platform desktop client for Yuki (Windows, macOS, Linux), powered by `electron-vite` and reusing `@yuki/web` + `@yuki/core` directly without duplicating UI code.

- Default backend API: `https://yuki-api.maltese.app` (configurable in-app via Server Settings or `VITE_API_BASE_URL`)
- Custom secure renderer protocol: `app://yuki`
- Deep-link OAuth callback scheme: `yuki://auth/oauth-callback`
- Encrypted session storage via Electron `safeStorage`

## Development

Run from `frontend/`:

```bash
pnpm install
pnpm --filter @yuki/desktop dev
```

## Checks & Packaging

```bash
pnpm --filter @yuki/desktop typecheck
pnpm --filter @yuki/desktop lint

# Unpacked directory smoke build
pnpm --filter @yuki/desktop build:unpack

# Platform installers
pnpm --filter @yuki/desktop build:win
pnpm --filter @yuki/desktop build:mac
pnpm --filter @yuki/desktop build:linux
```
