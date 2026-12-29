# CONTRIBUTING.md

本文件规定**提交规范**与**验证规范**，面向所有贡献者，包括编程 Agent。

## 1. 提交规范

### 1.1 Commit message

使用 Conventional Commits：

```text
<type>(<scope>): <subject>

<body>

<footer>
```

**type**

| type | 用途 |
|---|---|
| `feat` | 新功能 |
| `fix` | 修复缺陷 |
| `refactor` | 不改变行为的重构 |
| `perf` | 性能优化 |
| `test` | 测试相关 |
| `docs` | 文档 |
| `build` | 构建、依赖、构建配置 |
| `ci` | CI/CD |
| `chore` | 杂项维护 |
| `style` | 纯格式化（不改变逻辑） |
| `revert` | 回滚提交 |

**scope**

使用模块或领域名，例如 `common`、`migrations`、`domain`、`persistence`、`memory`、`audit`、`execution`、`agent`、`api`、`worker`、`backend`、`sandbox`、`frontend-web`、`frontend-admin`、`infra`、`docs`、`repo`。

**subject**

- 使用祈使句，例如 `add`、`fix`、`remove`，不要用 `added`、`fixes`；
- 全小写，结尾不加句号；
- 不超过 72 个字符；
- 说明“做了什么”，不要写“update files”这类无信息量内容。

**body**

- 说明为什么改、影响面、取舍；
- 每行不超过 72 个字符；
- 简单改动可省略。

**footer**

- 关联 issue：`Closes #123`、`Refs #123`；
- 破坏性变更：`BREAKING CHANGE: <说明>`；
- 不要只写 `WIP`。

示例：

```text
feat(execution): add managed workspace file system

Store directory metadata in PostgreSQL and object bytes in RustFS with
optimistic ETag concurrency control so workspace trees load without a
running browser sandbox.
```

```text
fix(agent): release credit reservation on upstream timeout

Release the TCC reservation when the Responses SSE stream times out
before the first completion event so balances stay consistent.
```

### 1.2 原子化提交粒度

- 一个提交只做一件逻辑上的事；功能、重构、格式化不要混在一起。
- 不要把多个无关模块的改动塞进同一个提交。
- 不要提交 WIP；PR 前请 squash 或整理历史。
- 依赖变更才更新 lockfile；lockfile 变更需在 body 中说明原因。
- 不提交构建产物、IDE 本地文件、日志、临时文件、密钥或真实凭证。
- 不为了“让提交通过”而禁用测试、跳过 lint 或删除断言。

### 1.3 分支与 PR

- 分支名：`feat/<scope>-<short-desc>`、`fix/<scope>-<short-desc>`、`docs/<short-desc>`、`chore/<short-desc>`。
- PR 描述至少包含：
  - 改了什么、为什么；
  - 影响的模块与行为；
  - 实际运行的验证命令与结果；
  - 风险、回滚方式；
  - 关联的 TODO / issue。
- PR 保持聚焦；不要夹带无关重构。

## 2. 验证规范

提交前和发起 PR 前必须执行与改动相关的验证。**不要提交未通过验证的代码；失败或未运行要如实说明。**

验证命令以仓库实际配置为准：`pom.xml`、`package.json`、CI 配置或项目脚本。本文只定义默认约定。

### 2.1 测试

- 后端：
  - 模块级：`cd backend && ./mvnw -q -pl <module> -am test`；
  - 多模块或公共代码改动：`cd backend && ./mvnw -q verify`。
- 前端：运行 `package.json` 中定义的测试脚本；若没有测试脚本，至少完成 lint 与构建。
- 行为变更必须补测试；缺陷修复必须有回归测试。
- 不得通过 `@Disabled`、跳过测试、删除断言等方式“通过”验证。

### 2.2 Format

- 运行仓库已配置的 formatter；具体命令以构建配置或项目脚本为准。
- 后端若配置 Spotless，可使用 `./mvnw -q spotless:apply` / `./mvnw -q spotless:check`。
- 前端若配置 Prettier 或其他 formatter，使用 `package.json` 中对应脚本。
- 不要对无关文件做整文件重排；避免产生纯格式 diff。
- 任意改动至少运行 `git diff --check`，检查空白错误和冲突标记。

### 2.3 Lint

- 前端：运行 `package.json` 中定义的 lint 脚本，例如 `pnpm lint`；构建命令会执行类型检查。
- 后端：以 Maven 编译、测试以及构建中配置的静态检查为准。
- 不要引入新的编译警告；无法消除时在 PR 中说明。

## 3. 提交前检查清单

- [ ] 已运行相关测试，结果通过；失败或未运行项已说明
- [ ] 已执行项目配置的 format；没有无关格式化 diff
- [ ] 已执行 lint / 类型检查
- [ ] `git diff --check` 通过
- [ ] 没有提交密钥、token、真实凭证、构建产物
- [ ] commit message 符合 Conventional Commits
- [ ] PR 描述包含验证命令与风险说明
