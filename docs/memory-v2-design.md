# Yuki 记忆架构 V2 重构设计文档

> **状态**：实施中（Memory V2）  
> **范围**：本次仅重构**记忆与历史上下文检索体系**——**退役 Elasticsearch 与旧 L2/L3 管线**，转向 **Agent 工具自主驱动的 Neo4j 双层时序知识图谱（`Entity` + `RELATES_TO` + `Episode`）+ PostgreSQL 零分词区间回表与 `grep`**。

---

## 1. 现状问题诊断

基于对原有代码（`MemoryCurator`、`EpochSummaryService`、`ContextItemCodec`、`HybridMemoryRetriever`、`JooqContextRepository`）的核对，旧版四层记忆 + ES 方案存在五个根本性缺陷：

1. **旧 L2（`MemoryCurator`）每 Turn 触发噪音极大且存在逻辑缺口**：
   - IM 场景下大量对话为寒暄、临时问答或一次性工具调用，每轮结束调用主模型（`assistant.modelName()`）抽取记忆成本高且制造大量低价值噪音；
   - 固定截取当前 Epoch 最后 16 条 `context_items` 且无消费游标，相邻轮次反复重复提取；
   - Prompt 未注入已有旧记忆 ID，导致 `supersedes_id` 冲突覆盖实际上无法工作。
2. **旧 L3（`EpochSummaryService`）设计冗余且信噪比极低**：
   - Compact 切 Epoch 时 `ContextCompactor` 已生成过一份 `context_checkpoints` 摘要，L3 又把整个旧 Epoch 全量塞入单次 LLM 请求再次摘要切片；
   - `memory_search` 将 L2（`episodic`）与 L3（`summary`）混入同一 RRF 池，结果严重重复、互相挤占上下文窗口。
3. **上下文原文检索未过滤海量 `REASONING` 与 `SYSTEM_REMINDER`**：
   - `ContextItemCodec.extractSearchText` 将体量极大的推理摘要（`REASONING`）写入了 `search_text`，`AgentLoopEngine` 将每步注入的 `SYSTEM_REMINDER` 也写入了 `search_text`；
   - `JooqContextRepository.searchByText` 查询时未做 `item_type` 过滤，推理草稿和系统提醒会严重污染检索结果。
4. **对工具调用与工具输出做“词典分词”本质上是错误方向**：
   - Yuki 中 Agent 直接文本输出极少，主体是 `FUNCTION_CALL`（含 `send_message` 及各类工具 JSON 参数）与 `FUNCTION_CALL_OUTPUT`（命令行输出、代码、路径、URL、UUID、JSON、中/日/韩/英混排日志）；
   - 任何词典分词器（IK、jieba、Lucene `standard`）面对无语法边界的混合工具输出、代码标识符、UUID 与日韩人名必然分错。
5. **原有记忆检索链路过长**：
   - PG → Outbox → Debezium → Kafka `yuki.memory.index` → `MemoryIndexConsumer` 单线程同步调 Embedding → 写 ES，引入额外中间件运维成本、双写延迟与消费积压风险。

---

## 2. V2 核心设计原则

1. **Agent 工具自主驱动写入，彻底废除后台 `MemoryCurator`**：主 Agent 运行在完整认知上下文中，最清楚什么值得长期记住、何时发生状态变更；通过注册图记忆工具由 Agent 自主调用，实现**零闲聊噪音、零额外 Curator LLM 调用、写入即刻可读**。
2. **彻底退役 Elasticsearch 与旧 L3 Epoch 摘要切片**：由 **Neo4j 5.x** 统一承载长期结构化记忆（语义实体/双时态关系 + 时间线 `Episode` 目录），由 **PostgreSQL** 承载原始上下文账本与零分词精确回表。
3. **严格区分“记忆/目录”与“原始上下文/工具输出”**：
   - 长期事实、关系与对话时间线脉络 → 查 **Neo4j**；
   - 原始对话与工具调用/工具输出细节 → 靠 Neo4j 指针**渐进式分页回表查 PG**，或用 **零词典分词的 `context_grep`** 查找。
4. **黑白名单硬约束**：
   - **`REASONING` 与 `SYSTEM_REMINDER`**：体量巨大且为内部草稿/系统模板，**写入 `search_text` 时强制置空，任何检索与回表一律过滤**；
   - **`FUNCTION_CALL_OUTPUT`**：承载工具执行的真实硬细节（日志、代码、结果、UUID），**绝对不能过滤**，完整保留可回表、可 `grep`、可按主键分段精读。
5. **严格保持 `assistant_id` 隔离与 Sub-Agent 权限边界**：所有图节点、边与回表查询强制带 `(user_id, assistant_id)`；深度 1 的 Sub-Agent 仅允许只读检索，硬禁止一切记忆写入与失效工具。

---

## 3. V2 分层全景

```mermaid
flowchart TB
    Agent["Main Agent Loop (L0 活跃上下文 + L1 Core Memory Delta)"]

    Agent -->|"1. 自主读写事实/关系/话题里程碑"| GraphTools["图记忆工具\nmemory_graph_search / upsert / invalidate\nmemory_record_episode"]
    Agent -->|"2. 拿锚点分页回表 / 子串正则查工具输出"| HistoryTools["上下文回表工具\ncontext_history_fetch / context_item_read\ncontext_grep"]

    GraphTools --> Neo4j[("Neo4j 5.x\n• Entity 节点 + 原生向量/精确索引\n• RELATES_TO 双时态边 (valid_at/invalid_at)\n• Episode 时间线节点 (epoch, item_id 区间)")]
    HistoryTools --> PG[("PostgreSQL 17\n• context_items (排除 reasoning/system_reminder)\n• 完整保留 user/assistant/function_call/function_call_output\n• 索引: (assistant_id, epoch, id) + (assistant_id, run_id, id) + pg_trgm")]
    Neo4j -. "返回 (epoch, start_item_id..end_item_id) / source_item_id 锚点" .-> HistoryTools
```

| 层级 | 存储 | 定位 | 写入方式 | 检索方式 |
| :--- | :--- | :--- | :--- | :--- |
| **L0 工作记忆** | PG `context_items` + `context_checkpoints` | 当前活跃 Epoch 窗口（80% 安全切分 Compact） | Agent Loop 自动写入 | 仅用于拼装当前 LLM 上下文，**不参与记忆混搜** |
| **L1 常驻热记忆** | PG `core_memory_*` | 极精简核心设定（称呼、强偏好、红线、置顶焦点） | Agent 调用 `core_memory_upsert/delete` | 按 `core_memory_rev` 做单向 Delta 注入 Prompt |
| **L2 双层时序知识图谱** | **Neo4j 5.x** | 长期实体、双时态关系边（`RELATES_TO`）+ 对话时间线里程碑（`Episode`） | Agent 自主调用 `memory_graph_*` 与 `memory_record_episode` | **多语言向量 kNN + 精确/别名子串 + 图遍历**（零词典分词） |
| **原始上下文与工具回表** | **PG `context_items`**（严格过滤黑名单） | 原始对话与 `FUNCTION_CALL` / `FUNCTION_CALL_OUTPUT` 精准溯源 | L0 原表直接复用 | **按 Neo4j 锚点区间分页回表 + 主键分段精读 + `context_grep`（Trigram + 多模式 OR）** |

---

## 4. Neo4j 图模型与索引设计

### 4.1 节点与边 Schema（双层结构）

1. **`:Entity`（实体节点）**
   - 核心属性：`id`（UUIDv7）、`user_id`、`assistant_id`、`name`、`normalized_name`（小写去空白规范名，用于确定性 `MERGE`）、`entity_type`（`person` / `project` / `organization` / `location` / `tool` / `concept` / `artifact` 等）、`aliases`（`STRING[]`）、`search_aliases`（`STRING[]`，后端自动追加中文拼音等派生别名）、`identifiers`（`STRING[]`，UUID/仓库名/域名/订单号/错误码等精确槽位）、`summary`、`embedding`（`FLOAT[]`）、`created_at`、`updated_at`。
2. **`:RELATES_TO`（双时态事实边）**
   - 核心属性：`id`（UUIDv7，可读 `edgeId`）、`user_id`、`assistant_id`、`predicate`、`fact`、`embedding`（`FLOAT[]`）、双时态字段 `valid_at` / `invalid_at` / `created_at` / `expired_at`、`invalidation_reason`、PG 回表锚点 `source_run_id` / `source_epoch` / `source_item_id`。
3. **`:Episode`（时间线话题/阶段节点）**
   - 核心属性：`id`（UUIDv7）、`user_id`、`assistant_id`、`title`、`summary`、`embedding`（`FLOAT[]`）、`started_at`、`ended_at`、PG 回表范围指针 `epoch` / `start_item_id` / `end_item_id` / `start_seq` / `end_seq` / `run_ids`。
   - 关系：`(:Episode)-[:NEXT]->(:Episode)` 按时间顺序串联对话脉络；`(:Episode)-[:MENTIONS]->(:Entity)` 打通里程碑与实体。

### 4.2 Neo4j 索引策略（不依赖词典分词）

- **唯一 / 精确 Range 索引**：`(assistant_id, normalized_name)`、`(assistant_id, id)`、`(:Episode)` 上 `(assistant_id, ended_at)`。
- **原生 HNSW 向量索引**（Neo4j 5.11+）：分别建在 `:Entity(embedding)`、`:RELATES_TO(embedding)`、`:Episode(embedding)` 上（cosine 相似度），实现跨语种语义召回。

---

## 5. 三级渐进式 PG 回表机制

1. **第 1 级（只查 Neo4j，不回表）**：`memory_graph_search` 返回事实、关系链与 `Episode` 摘要及锚点指针。
2. **第 2 级（按范围索引 + 游标分页回 PG）**：`context_history_fetch` 命中 `(assistant_id, epoch, id ASC)` 或 `(assistant_id, run_id, id ASC)`，硬预算单次最多 20 条或 6,000 字符；超过 500 字符的 `FUNCTION_CALL_OUTPUT` 返回截断预览与 `{ itemId, toolName, truncated: true, totalChars }`。
3. **第 3 级（单条大 `FUNCTION_CALL_OUTPUT` 主键分段精读）**：`context_item_read(itemId, offset, limit, keyword?)` 按 `context_items.id` O(1) 点查分段精读。

---

## 6. 零词典分词检索：`pg_trgm` / `pg_bigm` 与跨语种处理

- **写入侧**：`ContextItemCodec.extractSearchText` 对 `reasoning` 返回 `""`；`AgentLoopEngine` 持久化 `SYSTEM_REMINDER` 及记忆/回表工具输出时 `search_text` 写 `""`。
- **查询侧**：所有上下文回表与 `context_grep` SQL 硬编码 `AND item_type NOT IN ('reasoning', 'system_reminder')`，完整保留 `user_message`、`assistant_message`、`function_call`、`function_call_output`。
- **索引**：初期启用标准 `postgres:17` 自带的 `pg_trgm` 部分 GIN 索引（`lower(search_text) gin_trgm_ops WHERE item_type NOT IN ('reasoning', 'system_reminder') AND search_text <> ''`），未来单助手历史达十万级且 2 字 CJK 高频检索时可平滑切换至 `pg_bigm`。
- **跨语种错配（`上海` ↔ `shanghai` / `cn-sh-01`）三层解法**：Neo4j 多语言向量 + 后端确定性拼音 `search_aliases`；`context_grep(patterns: string[])` 多词 OR 扩检（PG `BitmapOr`）；`Episode` 区间锚点直接回表。

---

## 7. Agent 记忆与回表工具清单

| 工具名 | 权限 | 核心参数 | 职责 |
| :--- | :--- | :--- | :--- |
| `memory_graph_search` | 主助手 + Sub-Agent | `query`, `entityNames?`, `hops(1..3)`, `includeExpired?`, `timeRange?`, `limit` | 查实体、双时态关系与 `Episode` 时间线，返回 `edgeId` 与 PG 锚点 |
| `memory_graph_upsert` | **仅主助手** | `facts: [{ subject, subjectType, subjectAliases?, subjectIdentifiers?, predicate, object, objectType, objectAliases?, objectIdentifiers?, fact, validAt?, supersedesEdgeIds? }]` | 批量写入/更新实体与事实，自动归一、补拼音别名、软失效旧边、注入 PG 锚点 |
| `memory_graph_invalidate` | **仅主助手** | `edgeIds?`, `triples?`, `mergeEntities?: { keep, merge[] }`, `reason?` | 显式废弃过期事实（软失效）或合并重复实体 |
| `memory_record_episode` | **仅主助手** | `title`, `summary`, `mentionedEntities[]` | 记录阶段性话题/里程碑节点，自动绑定 PG 区间并连入 `:NEXT` 链 |
| `context_history_fetch` | 主助手 + Sub-Agent | `epoch?`, `startItemId?`, `endItemId?`, `cursorId?`, `runId?`, `limit?` | 按锚点区间分页回表 PG `context_items`（过滤黑名单，长工具输出吐预览） |
| `context_item_read` | 主助手 + Sub-Agent | `itemId`, `offset?`, `limit?`, `keyword?` | 按主键 O(1) 分段精读单条超长上下文/工具输出 |
| `context_grep` | 主助手 + Sub-Agent | `patterns[]`, `regex?`, `toolName?`, `epoch?`, `startItemId?`, `endItemId?`, `limit?` | 零词典分词的多模式 OR 子串/正则查找原始上下文与工具输出 |

---

## 8. 模块对齐与存量清理清单（遵循 10 模块 DAG）

- **`common`**：移除 `KafkaTopics.MEMORY_INDEX*` / `AGGREGATE_MEMORY_INDEX`、`KafkaConsumerGroups.MEMORY_INDEXER`、`EventType.MEMORY_INDEX_*`。
- **`domain`**：新增 `MemoryGraphPort`、`GraphEntity`、`GraphEdge`、`GraphEpisode`、`GraphSearchResult` 等图记忆模型及 `ContextRepository` 区间分页/主键点查/多模式 `grep` 方法；移除旧 `EpisodicMemory*` / `EpochSummary*` / `MemorySearchPort` / `SummaryChunker` 端口，以及 `SystemSettings` 中的 `curatorModel` / `curatorReasoningEffort` / `summaryModel` / `summaryReasoningEffort`。
- **`memory`**：引入 `neo4j-java-driver` 与拼音库实现 `Neo4jMemoryGraphRepository` 与 `PinyinAliasGenerator`；移除 `ElasticsearchMemoryClient`、`HybridMemoryRetriever`、`MarkdownSummaryChunker`、`RrfRanker`。
- **`migrations` & `persistence`**：新增 `V3__context_retrieval_indexes.sql`（`pg_trgm`、清洗黑名单 `search_text`、新增 `idx_context_items_run_id` 与部分 GIN 索引）与 `V4__drop_legacy_memory_tables.sql`（删除 `episodic_memories`、`epoch_summaries`、`epoch_summary_chunks` 与废弃 `system_settings` 键）并重新生成 jOOQ 代码；在 `JooqContextRepository` 实现白名单区间分页、主键点查与多模式 `grep`。
- **`execution`**：在 `MemoryTools` 注册上述 7 个工具（移除旧 `memory_search` / `conversation_detail_search`）；在 `SpawnSubagentTool.FORBIDDEN_TOOLS` 中加入 `memory_graph_upsert`、`memory_graph_invalidate`、`memory_record_episode`。
- **`agent`**：修复 `ContextItemCodec` 与 `AgentLoopEngine`，停止向 `search_text` 写入 `REASONING`、`SYSTEM_REMINDER` 及回表工具输出；移除 `MemoryCurator`、`EpochSummaryService`。
- **`worker` & `api` & `infra`**：移除 `MemoryIndexConsumer` 与 `yuki.memory.index` 消费链，装配 Neo4j Driver 与图记忆服务；`docker-compose.yaml` 中将 `elasticsearch` / `elasticsearch-plugins` 替换为 `neo4j:5`，移除 `infra/elasticsearch/` 目录。
- **`frontend/admin`**：更新 `labels.ts` 工具展示名称映射，以及 `settings-page.tsx` / `admin.ts` 移除 `curatorModel` / `summaryModel` 配置项。
- **正式文档同步**：同步更新 `docs/architecture.md`、`docs/schema-design.md`、`docs/event-contracts.md`、`docs/api-contracts.md`、`README.md`。
