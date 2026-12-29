# Yuki 记忆与历史上下文检索架构设计

> **范围**：本文档定义 Yuki 的长期记忆与历史上下文检索体系——由 **Agent 工具自主驱动的 Neo4j 5.x 双层时序知识图谱（`Entity` + `RELATES_TO` + `Episode`）** 与 **PostgreSQL 零分词区间回表及 `context_grep`** 共同组成。

---

## 1. 核心设计原则

1. **Agent 工具自主驱动写入**：主 Agent 运行在完整认知上下文中，最清楚什么值得长期记住、何时发生状态变更；通过图记忆工具由 Agent 自主调用，实现**零闲聊噪音、零额外后台模型调用、写入即刻可读**。
2. **双引擎清晰分工**：由 **Neo4j 5.x** 承载长期结构化记忆（语义实体、双时态关系与时间线 `Episode` 目录），由 **PostgreSQL** 承载原始上下文账本与零分词精确回表。
3. **严格区分“记忆/目录”与“原始上下文/工具输出”**：
   - 长期事实、关系与对话时间线脉络 → 查 **Neo4j**；
   - 原始对话与工具调用/工具输出细节 → 靠 Neo4j 锚点**渐进式分页回表查 PG**，或用 **零词典分词的 `context_grep`** 查找。
4. **黑白名单硬约束**：
   - **`REASONING` 与 `SYSTEM_REMINDER`**：体量巨大且为内部草稿/系统模板，**写入 `search_text` 时强制置空，任何检索与回表一律过滤**；
   - **`FUNCTION_CALL_OUTPUT`**：承载工具执行的真实硬细节（日志、代码、结果、UUID），**完整保留**，支持按锚点回表、多模式 `grep` 与按主键分段精读。
5. **严格保持 `assistant_id` 隔离与 Sub-Agent 权限边界**：所有图节点、边与回表查询强制带 `(user_id, assistant_id)`；深度 1 的 Sub-Agent 仅允许只读检索，硬禁止一切记忆写入与失效工具。

---

## 2. 分层全景

```mermaid
flowchart TB
    Agent["Main Agent Loop (L0 活跃上下文 + L1 Core Memory Delta)"]

    Agent -->|"1. 自主读写事实/关系/话题里程碑"| GraphTools["图记忆工具\nmemory_graph_search / upsert / invalidate\nmemory_record_episode"]
    Agent -->|"2. 拿锚点分页回表 / 子串正则查工具输出"| HistoryTools["上下文回表工具\ncontext_history_fetch / context_item_read\ncontext_grep"]

    GraphTools --> Neo4j[("Neo4j 5.x\n• Entity 节点 + 原生向量/精确索引\n• RELATES_TO 双时态边 (valid_at/invalid_at)\n• Episode 时间线节点 (epoch, item_id 区间)")]
    HistoryTools --> PG[("PostgreSQL 17\n• context_items (排除 reasoning/system_reminder)\n• 完整保留 user/assistant/function_call/function_call_output\n• 索引: (assistant_id, epoch, id) + (assistant_id, run_id, id) + pg_bigm")]
    Neo4j -. "返回 (epoch, start_item_id..end_item_id) / source_item_id 锚点" .-> HistoryTools
```

| 层级 | 存储 | 定位 | 写入方式 | 检索方式 |
| :--- | :--- | :--- | :--- | :--- |
| **L0 工作记忆** | PG `context_items` + `context_checkpoints` | 当前活跃 Epoch 窗口（80% 安全切分 Compact） | Agent Loop 自动写入 | 仅用于拼装当前 LLM 上下文，**不参与记忆混搜** |
| **L1 常驻热记忆** | PG `core_memory_*` | 极精简核心设定（称呼、强偏好、红线、置顶焦点） | Agent 调用 `core_memory_upsert/delete` | 按 `core_memory_rev` 做单向 Delta 注入 Prompt |
| **L2 双层时序知识图谱** | **Neo4j 5.x** | 长期实体、双时态关系边（`RELATES_TO`）+ 对话时间线里程碑（`Episode`） | Agent 自主调用 `memory_graph_*` 与 `memory_record_episode` | **多语言向量 kNN + 精确/别名子串 + 图遍历**（零词典分词） |
| **原始上下文与工具回表** | **PG `context_items`**（严格过滤黑名单） | 原始对话与 `FUNCTION_CALL` / `FUNCTION_CALL_OUTPUT` 精准溯源 | L0 原表直接复用 | **按 Neo4j 锚点区间分页回表 + 主键分段精读 + `context_grep`（`pg_bigm` + 多模式 OR）** |

---

## 3. Neo4j 图模型与索引设计

### 3.1 节点与边 Schema（双层结构）

1. **`:Entity`（实体节点）**
   - 核心属性：`id`（UUIDv7）、`user_id`、`assistant_id`、`name`、`normalized_name`（小写去空白规范名，用于确定性 `MERGE`）、`entity_type`（`person` / `project` / `organization` / `location` / `tool` / `concept` / `artifact` 等）、`aliases`（`STRING[]`）、`identifiers`（`STRING[]`，UUID/仓库名/域名/订单号/错误码等精确槽位）、`summary`、`embedding`（`FLOAT[]`）、`created_at`、`updated_at`。
2. **`:RELATES_TO`（双时态事实边）**
   - 核心属性：`id`（UUIDv7，可读 `edgeId`）、`user_id`、`assistant_id`、`predicate`、`fact`、`embedding`（`FLOAT[]`）、双时态字段 `valid_at` / `invalid_at` / `created_at` / `expired_at`、`invalidation_reason`、PG 回表锚点 `source_run_id` / `source_epoch` / `source_item_id`。
3. **`:Episode`（时间线话题/阶段节点）**
   - 核心属性：`id`（UUIDv7）、`user_id`、`assistant_id`、`title`、`summary`、`embedding`（`FLOAT[]`）、`started_at`、`ended_at`、PG 回表范围指针 `epoch` / `start_item_id` / `end_item_id` / `start_seq` / `end_seq` / `run_ids`。
   - 关系：`(:Episode)-[:NEXT]->(:Episode)` 按时间顺序串联对话脉络；`(:Episode)-[:MENTIONS]->(:Entity)` 打通里程碑与实体。

### 3.2 Neo4j 索引与融合检索策略（不依赖词典分词）

- **唯一 / 精确 Range 索引**：`:Entity` 上 `(assistant_id, normalized_name)` 与 `(assistant_id, id)`、`:RELATES_TO` 上 `(assistant_id)`、`:Episode` 上 `(assistant_id, ended_at)` 与 `(assistant_id, id)`。
- **两阶段多租户安全向量召回**：
  - **阶段 1（快路径）**：查询 Neo4j 5.11+ 原生 HNSW 向量索引（`:Entity(embedding)`、`:RELATES_TO(embedding)`、`:Episode(embedding)`，cosine 相似度），渐进扩 `k` 并按 `(user_id, assistant_id)` 与最低相似度阈值（`score >= 0.62`）过滤，直接剔除正交无关噪音；
  - **阶段 2（兜底路径）**：当全局 HNSW top-256 被其他租户占满导致当前助手命中不足 `limit` 时，自动回落至按 `assistant_id` 索引限定的单助手 `vector.similarity.cosine` 精确计算（带维度一致性校验与单助手扫描上限 `5,000`），彻底消除多租户向量召回悬崖。
- **多路 RRF 融合 + 近因加权排序**：将精确/别名/标识符匹配（精确高于子串）、两阶段向量召回、按跳数衰减的 1–3 跳图遍历（仅从高分种子实体展开）与 `:MENTIONS` 关联通过 RRF（`k=60`）统一融合，并叠加有界指数近因加权（半衰期 30 天）；纯时间线浏览（无 `query` 且无 `entityNames`）保持 `ended_at DESC` 倒序。

---

## 4. 三级渐进式 PG 回表机制

1. **第 1 级（只查 Neo4j，不回表）**：`memory_graph_search` 返回事实、关系链与 `Episode` 摘要及锚点指针。
2. **第 2 级（按范围索引 + 游标分页回 PG）**：`context_history_fetch` 命中 `(assistant_id, epoch, id ASC)` 或 `(assistant_id, run_id, id ASC)`，硬预算单次最多 20 条或 6,000 字符；超过 500 字符的 `FUNCTION_CALL_OUTPUT` 返回截断预览与 `{ itemId, toolName, truncated: true, totalChars }`。
3. **第 3 级（单条大 `FUNCTION_CALL_OUTPUT` 主键分段精读）**：`context_item_read(itemId, offset, limit, keyword?)` 按 `context_items.id` O(1) 点查分段精读。

---

## 5. 零词典分词检索：`pg_bigm` 与跨语种处理

- **写入侧**：`ContextItemCodec.extractSearchText` 对 `reasoning` 返回 `""`；`AgentLoopEngine` 持久化 `SYSTEM_REMINDER` 及记忆/回表工具的调用参数与输出时 `search_text` 写 `""`（避免检索自回声污染），单条 `search_text` 限制 32 KiB 防止超大网页快照撑肥 GIN。
- **查询侧**：所有上下文回表与 `context_grep` SQL 硬编码 `AND item_type NOT IN ('reasoning', 'system_reminder')`，完整保留 `user_message`、`assistant_message`、`function_call`、`function_call_output`；多模式 `context_grep` 按命中 pattern 数量降序优先再按时间倒序，正则模式下围绕真实正则匹配偏移截取摘要，`context_history_fetch` 自动跨页回填 `toolName`。
- **索引**：通过 `infra/postgres/Dockerfile` 在 `postgres:17` 中编译安装 `pg_bigm` 扩展，并在 `V3__memory_context_indexes.sql` 中启用 `btree_gin` 建立复合部分 GIN 索引（`(assistant_id, lower(search_text) gin_bigm_ops) WHERE item_type NOT IN ('reasoning', 'system_reminder') AND search_text <> ''`），确保 2 字中日韩词与带符号路径/代码按助手隔离直接命中 GIN 索引。
- **跨语种错配（`上海` ↔ `shanghai` / `cn-sh-01`）三层解法**：Neo4j 多语言向量 kNN + 显式多语言 `aliases`；`context_grep(patterns: string[])` 多词 OR 扩检（PG `BitmapOr`）；`Episode` 区间锚点直接回表。

---

## 6. Agent 记忆与回表工具清单

| 工具名 | 权限 | 核心参数 | 职责 |
| :--- | :--- | :--- | :--- |
| `memory_graph_search` | 主助手 + Sub-Agent | `query`, `entityNames?`, `hops(1..3)`, `includeExpired?`, `timeRange?`, `limit` | 查实体、双时态关系与 `Episode` 时间线，返回 `edgeId` 与 PG 锚点 |
| `memory_graph_upsert` | **仅主助手** | `facts: [{ subject, subjectType, subjectAliases?, subjectIdentifiers?, predicate, object, objectType, objectAliases?, objectIdentifiers?, fact, validAt?, supersedesEdgeIds? }]` | 批量写入/更新实体与事实，自动归一、软失效旧边、注入 PG 锚点 |
| `memory_graph_invalidate` | **仅主助手** | `edgeIds?`, `triples?`, `mergeEntities?: { keep, merge[] }`, `reason?` | 显式废弃过期事实（软失效）或合并重复实体 |
| `memory_record_episode` | **仅主助手** | `title`, `summary`, `mentionedEntities[]` | 记录阶段性话题/里程碑节点，自动绑定 PG 区间并连入 `:NEXT` 链 |
| `context_history_fetch` | 主助手 + Sub-Agent | `epoch?`, `startItemId?`, `endItemId?`, `cursorId?`, `runId?`, `limit?` | 按锚点区间分页回表 PG `context_items`（过滤黑名单，长工具输出吐预览） |
| `context_item_read` | 主助手 + Sub-Agent | `itemId`, `offset?`, `limit?`, `keyword?` | 按主键 O(1) 分段精读单条超长上下文/工具输出 |
| `context_grep` | 主助手 + Sub-Agent | `patterns[]`, `regex?`, `toolName?`, `epoch?`, `startItemId?`, `endItemId?`, `limit?` | 零词典分词的多模式 OR 子串/正则查找原始上下文与工具输出 |
