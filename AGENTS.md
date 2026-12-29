# AGENTS.md

本文件面向在本仓库工作的编程 Agent，包括但不限于 Claude Code、Codex、Antigravity，规定**开发前、开发中、开发后的工作流程**。

本文件只规定流程。项目范围、架构约束、技术选型、状态信息以 `docs/` 为准，不在本文件维护。

## 1. 开发前：先读文档

在修改任何代码之前：

1. 阅读 `README.md`。
2. 阅读 `docs/` 下与任务相关的文档（`docs/architecture.md`、`docs/schema-design.md`、`docs/event-contracts.md`、`docs/api-contracts.md`、`docs/memory-design.md`）；若存在 `docs/adr/`，阅读相关架构决策。
3. 阅读任务涉及的模块代码、测试、迁移脚本和配置。

要求：

- 以 `docs/` 中的范围、约束和非范围为准，不要自行扩大范围。
- `docs/` 与代码冲突时，先指出冲突并询问，不要静默选择。
- 文档缺少关键信息时，先补文档或提问；不要凭空发明协议字段、表结构、错误码。
- 协议细节以官方文档和仓库内 fixture 为准，不靠记忆硬编码。

## 2. 开发中：工作方式

- 先说明目标、计划、影响面、风险，得到确认后再改代码。
- 保持改动最小；不做与任务无关的重构、格式化、依赖升级。
- 严格遵守 `docs/architecture.md` 约定的核心模块依赖 DAG（`common` 零框架、`domain` 仅依赖 `common`、`persistence/memory/audit/execution/agent` 互不直接依赖、`runtime` 提供共享 Spring 胶水层、`api` 与 `worker` 组装）。
- 数据库 schema、事件 schema、公共 API、配置项、错误码发生变更时，同步更新 `docs/`。
- 架构级决策记录到 ADR（若项目采用 ADR）。
- 不提交密钥、token、真实凭证；使用 `.env.example` 提供安全示例。
- 不删除或覆盖他人未提交的改动；不使用破坏性 git 命令。
- 不确定就停下来问，不要猜协议、猜表结构、猜业务规则。

## 3. 开发后：交接与验证

- 阅读并遵守 `CONTRIBUTING.md`：
  - 原子化提交规范（Conventional Commits）；
  - 验证规范：测试、format、lint、`git diff --check`。
- 在最终回复或 PR 中说明：
  - 改了什么、为什么；
  - 影响面与风险；
  - 实际运行了哪些验证；
  - 哪些验证未运行及原因；
  - 如何回滚或关闭。
- 不伪造验证结果；测试失败或未运行必须如实说明。

## 4. 文档职责边界

| 文档 | 职责 |
|---|---|
| `docs/` | 项目范围、架构、约束、决策、状态信息 |
| `AGENTS.md` | 开发流程与阅读顺序 |
| `CONTRIBUTING.md` | 提交规范与验证规范 |

本文件与 `CONTRIBUTING.md` 不维护项目状态；状态变化只更新 `docs/`。
