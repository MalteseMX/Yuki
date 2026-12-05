# yuki-persistence

jOOQ 持久化适配器。表与 Record 类由真实 PostgreSQL 17 Schema 反向生成，生成结果提交在 `src/main/java/app/maltese/yuki/persistence/jooq`。

## 重新生成

先启动本地 PostgreSQL 17 并执行 Flyway `V1__init.sql`：

```bash
docker compose up -d postgres
cd backend
./mvnw -Pjooq-codegen -pl persistence generate-sources
```

默认连接 `jdbc:postgresql://localhost:5432/yuki`（用户 `yuki` / 密码 `yukipassword`），可通过 `-Djooq.codegen.url=...`、`-Djooq.codegen.user=...`、`-Djooq.codegen.password=...` 覆盖。

## 边界

- `domain` 不依赖本模块。
- `memory`、`audit`、`execution`、`agent` 不直接依赖本模块，仅面向 `domain` 的 `*Repository` 接口编程。
- `api` 与 `worker` 装配具体的 `Jooq*Repository` 实现。
