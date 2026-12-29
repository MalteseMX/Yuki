# syntax=docker/dockerfile:1.7
FROM node:22-alpine AS builder
WORKDIR /workspace/frontend

RUN corepack enable && corepack prepare pnpm@12.30.1 --activate

COPY frontend/pnpm-workspace.yaml frontend/pnpm-lock.yaml ./
COPY frontend/shared/package.json ./shared/
COPY frontend/web/package.json ./web/
RUN pnpm install --frozen-lockfile --filter @yuki/web... --filter @yuki/core...

COPY frontend/shared ./shared
COPY frontend/web ./web

ARG VITE_API_BASE_URL=
ENV VITE_API_BASE_URL=${VITE_API_BASE_URL}
RUN pnpm --filter @yuki/web build

FROM nginx:1.27-alpine
COPY frontend/web/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder /workspace/frontend/web/dist /usr/share/nginx/html
EXPOSE 80
CMD ["nginx", "-g", "daemon off;"]
