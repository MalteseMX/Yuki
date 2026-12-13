# Yuki 管理后台（`frontend/admin`）

基于 Vite 8 + React 19 + TypeScript 7 + Tailwind CSS v4 + shadcn/ui（`base-rhea` / `@base-ui/react`）构建的运营管理控制台。

## 本地开发

```bash
pnpm install
pnpm dev
```

开发服务器默认监听 `http://localhost:5174`，通过 Vite 代理将 `/api` 与 `/healthz` 转发至 `VITE_API_PROXY_TARGET`（默认 `http://localhost:8080`）。

## 校验与构建

```bash
pnpm lint
pnpm build
```
