# MewCode

MewCode 是一个使用 Java 21 实现的终端 AI 编程助手。它面向本地代码库工作：读取和修改文件、执行命令、调用 MCP 工具、维护会话和长期记忆，并可把复杂任务委派给子 Agent 或 Team 成员。

项目的 Agent Runtime、工具调度、权限判断、会话持久化和终端 UI 均由 MewCode 自行实现，不依赖外部 Agent 编排框架。

> 当前版本：`0.1.0`。项目仍处于快速迭代阶段，请先在副本或版本控制下的代码库中使用。

## 目录

- [功能](#功能)
- [快速开始](#快速开始)
- [配置](#配置)
- [使用方式](#使用方式)
- [工具与权限](#工具与权限)
- [扩展机制](#扩展机制)
- [会话、记忆与数据目录](#会话记忆与数据目录)
- [架构](#架构)
- [开发与测试](#开发与测试)
- [限制与安全](#限制与安全)

## 功能

### 编程 Agent

- 多轮 Agent Loop：模型可直接回答，也可多次调用工具并根据结果继续处理。
- 文件工具：读取、写入、局部编辑、Glob 查找和内容搜索。
- 命令工具：在当前工作目录中执行系统命令，默认超时 30 秒。
- 公开执行轨迹：显示轮次、工具启动与结束、成功或失败等可观察事件。
- 上下文管理：支持手动压缩与自动压缩，压缩后保留必要的恢复信息。
- 会话持久化：可恢复历史会话，启动时自动清理超过 30 天的会话目录。

### LLM 与工具生态

- Provider 协议：`anthropic`、`openai` 与 `openai-compat`。
- MCP：支持 `stdio` 和 HTTP MCP Server，项目配置优先于用户配置。
- 基础演示工具：`calculator`、离线 `search`、实时 `weather`、会话级 `todo`。
- Skills：自动匹配本地 Skill，也可从 `skills.sh` 或 GitHub 安装。
- Hooks：可在会话、提交输入、工具调用和上下文压缩等生命周期事件上执行动作。

### 协作能力

- 内置子 Agent：通用执行、只读探索和计划角色。
- 后台任务：长任务可转入后台，主会话继续工作。
- Git Worktree：为隔离任务创建、进入、退出和删除 Worktree。
- Team：支持共享任务、消息收件箱和多 Agent 协作；根据当前终端环境使用 `tmux`、iTerm2 或同进程后端。
- Coordinator Mode：由主 Agent 按研究、汇总、实现和验证阶段协调 Team。

## 快速开始

### 前置条件

- Java 21
- 可访问已配置的 LLM API
- Git 2.5 或更高版本（使用 Worktree 时需要）
- `tmux` 或 iTerm2（使用独立 Team 终端窗格时需要）

Windows 使用 `gradlew.bat`；macOS 和 Linux 使用 `./gradlew`。

### 1. 配置 Provider

在项目根目录复制示例配置：

```powershell
Copy-Item .mewcode\config.yaml.example .mewcode\config.yaml
```

编辑 `.mewcode/config.yaml`，填入真实的模型名称和 API Key。此文件已被 `.gitignore` 忽略，不应提交。

```yaml
providers:
  - name: OpenAI
    protocol: openai
    model: gpt-5
    api_key: YOUR_OPENAI_API_KEY
    base_url: https://api.openai.com/v1
    context_window: 128000
```

### 2. 构建并启动

```powershell
.\gradlew.bat test shadowJar
java -jar build\libs\mewcode.jar
```

也可以在开发时直接运行：

```powershell
.\gradlew.bat run
```

启动后输入自然语言任务，例如：

```text
请先阅读这个项目的 README 和构建脚本，找出测试命令，并告诉我当前可用的开发入口。
```

一个包含工具调用的示例：

```text
查一下北京现在的天气，并添加一条“明天带伞”的待办。
```

模型会自行选择 `weather` 和 `todo` 工具；这些工具不是斜杠命令。

## 配置

### Provider 配置

MewCode 从 `<项目根>/.mewcode/config.yaml` 加载 Provider。`providers` 必须是非空列表；仅配置一个时会直接启用，配置多个时可在启动界面选择。

| 字段 | 必填 | 说明 |
| --- | --- | --- |
| `name` | 是 | Provider 的显示名称 |
| `protocol` | 是 | `anthropic`、`openai` 或 `openai-compat` |
| `model` | 是 | Provider 原生模型 ID |
| `api_key` | 是 | API Key |
| `base_url` | 否 | OpenAI 或兼容协议的 API 根地址 |
| `thinking` | 否 | Anthropic Provider 的思考流开关 |
| `context_window` | 否 | 上下文窗口大小，单位为 token |

Anthropic 示例：

```yaml
providers:
  - name: Claude
    protocol: anthropic
    model: claude-sonnet-4-20250514
    api_key: YOUR_ANTHROPIC_API_KEY
    thinking: true
    context_window: 200000
```

OpenAI 兼容服务示例：

```yaml
providers:
  - name: CompatibleProvider
    protocol: openai-compat
    model: YOUR_MODEL_NAME
    api_key: YOUR_API_KEY
    base_url: https://YOUR_PROVIDER_ENDPOINT/v1
    context_window: 128000
```

可选功能开关位于配置根节点：

```yaml
enable_subagent_background: true

features:
  fork_teammate: true
  coordinator_mode: true
```

`enable_subagent_background` 默认开启。`fork_teammate` 控制 Fork 子 Agent 是否可作为 Team 队员使用。Coordinator Mode 还需要设置环境变量 `MEWCODE_COORDINATOR_MODE=true`，两项条件同时满足才会启用。

### 项目指令

每轮任务都会合并以下 Markdown 指令文件，顺序从前到后：

```text
<项目根>/MEWCODE.md
<项目根>/.mewcode/MEWCODE.md
~/.mewcode/MEWCODE.md
```

指令文件支持相对路径的 `@include 路径`。为避免越界与递归问题，包含文件必须位于同一层级允许范围内，最大嵌套深度为 5。

### MCP 配置

MCP Server 从以下位置加载：

```text
~/.mewcode/config.yaml
<项目根>/.mewcode.yaml
```

两个文件均使用 `mcp_servers` 节点，项目同名 Server 会覆盖用户配置。环境变量可写成 `${VARIABLE}`，缺失变量会以空字符串展开并输出警告。

`stdio` 示例：

```yaml
mcp_servers:
  filesystem:
    type: stdio
    command: npx
    args:
      - -y
      - "@modelcontextprotocol/server-filesystem"
      - .
    env:
      LOG_LEVEL: info
```

HTTP 示例：

```yaml
mcp_servers:
  internal-tools:
    type: http
    url: https://mcp.example.com/mcp
    headers:
      Authorization: Bearer ${MCP_TOKEN}
```

配置无效或 Server 无法连接时，MewCode 会跳过对应 Server，不阻止主程序启动。

## 使用方式

### 斜杠命令

在输入框中使用以下内置命令：

| 命令 | 说明 |
| --- | --- |
| `/help` | 查看可用命令 |
| `/clear` | 清空当前会话并开启新会话 |
| `/resume` | 选择并恢复历史会话 |
| `/session` | 显示当前会话 ID 与路径 |
| `/status` | 显示模式、Token、工具数、模型和工作目录 |
| `/plan` | 切换到计划模式 |
| `/do` | 退出计划模式并开始执行 |
| `/review` | 请求模型按代码审查方式检查上下文中的改动 |
| `/compact` | 手动压缩当前上下文 |
| `/permission` | 查看当前权限模式 |
| `/memory` | 查看已加载的长期记忆文件 |
| `/skills` | 查看已加载的 Skills |
| `/hooks` | 查看已加载的 Hooks |
| `/team` | 管理 Team：`list`、`info`、`kill`、`delete` |
| `/exit` | 退出 MewCode |

### Worktree 命令

在 Git 仓库根目录启动 MewCode 后，可使用：

```text
/worktree create feature/login
/worktree list
/worktree enter feature/login
/worktree exit
/worktree exit --remove --discard
/worktree remove feature/login --discard
```

Worktree 会创建在 `.mewcode/worktrees/` 下，并使用 `worktree-<slug>` 分支。删除操作默认会保留有未提交修改的 Worktree；只有显式传入 `--discard` 才会丢弃修改。

### Team 命令

Team 主要由模型通过协作工具创建和调度，也可使用本地命令检查或干预：

```text
/team list
/team info <name>
/team kill <member>
/team delete <name>
/team delete <name> --force
```

Team 的共享任务和消息通过本地文件持久化。一个 Team 可使用 `tmux`、iTerm2 或同进程后端执行队员。

## 工具与权限

### 内置工具

模型根据每个工具的 JSON Schema 决定是否调用它们。

| 类别 | 工具 | 用途 |
| --- | --- | --- |
| 文件 | `read_file` | 读取文本文件并返回行号 |
| 文件 | `write_file` | 创建或覆盖文件 |
| 文件 | `edit_file` | 对文件执行受控替换 |
| 搜索 | `glob` | 按模式查找文件 |
| 搜索 | `grep` | 在文件中查找文本 |
| 命令 | `bash` | 在当前工作目录执行系统命令 |
| 基础 | `calculator` | 计算受限四则表达式 |
| 基础 | `search` | 查询内置的确定性演示资料 |
| 基础 | `weather` | 查询城市实时天气 |
| 基础 | `todo` | 在当前会话中新增、列出和完成待办 |
| 扩展 | MCP 工具 | 由已连接的 MCP Server 注册 |
| 协作 | `Agent` | 启动子 Agent、后台任务或 Team 队员 |
| 协作 | `TeamCreate`、`TeamDelete` | 创建和删除 Team |
| 协作 | `TaskCreate`、`TaskList`、`TaskGet`、`TaskUpdate` | 管理 Team 共享任务 |
| 协作 | `SendMessage` | 在 Team 成员之间发送消息 |
| 协作 | `TaskStop` | 停止后台任务 |
| 扩展 | `InstallSkill` | 从 skills.sh 或 GitHub 安装用户级 Skill |

`bash` 在 Windows 中通过 `cmd.exe` 执行；在 macOS 和 Linux 中通过 `sh` 执行。命令输出最多保留约 30 KB。

### 权限模式

权限引擎会把工具调用归类为读取、写入或执行，并在项目目录外的文件访问、危险命令黑名单和规则拒绝时阻止调用。

可用模式：

| 模式 | 行为 |
| --- | --- |
| `default` | 读取自动允许；写入和执行需要确认 |
| `acceptEdits` | 读取和写入自动允许；执行需要确认 |
| `plan` | 只读探索为主；写入和执行需要确认 |
| `bypassPermissions` | 自动允许所有非黑名单操作，风险最高 |

通过 SHIFT+TAB 快速切换模式

权限配置按下列顺序加载，靠前层级优先：

```text
<项目根>/.mewcode/settings.local.yaml
<项目根>/.mewcode/settings.yaml
~/.mewcode/settings.yaml
```

示例：

```yaml
defaultMode: acceptEdits

permissions:
  allow:
    - Read(src/**)
    - Write(src/**)
  deny:
    - Bash(rm -rf *)
```

`settings.local.yaml` 用于保存当前机器的本地授权，默认已被 Git 忽略。即使处于 `bypassPermissions` 模式，危险命令黑名单和项目根目录边界仍会生效。

## 扩展机制

### Skills

Skills 从以下目录发现，项目级同名 Skill 会覆盖用户级 Skill：

```text
~/.mewcode/skills/<skill-name>/
<项目根>/.mewcode/skills/<skill-name>/
```

一个 Skill 可以使用单文件 `SKILL.md`，也可以使用 `skill.yaml` 加 `prompt.md`：

```text
.mewcode/skills/release-notes/
  SKILL.md
```

```markdown
---
name: release-notes
description: 为当前改动生成结构化发布说明
when_to_use: 用户要求发布说明、更新日志或版本摘要时
tags:
  - release
  - changelog
mode: inline
---

先读取最近改动和相关测试，再生成简洁的中文发布说明。
```

`mode` 可为 `inline` 或 `fork`；`fork_context` 可为 `none`、`recent` 或 `full`。MewCode 先用 Skill 元数据进行一次受限的语义匹配，再将匹配到的 Skill 正文放入任务上下文。每个已加载的 Skill 也会注册同名斜杠命令，例如 `/release-notes`。

模型也可以通过 `InstallSkill` 从 `skills.sh`、GitHub tree URL 或 `raw.githubusercontent.com` URL 安装 Skill 到 `~/.mewcode/skills/`。

### 子 Agent

子 Agent 定义位于：

```text
~/.mewcode/agents/<name>.md
<项目根>/.mewcode/agents/<name>.md
```

项目级同名定义会覆盖用户级定义。定义使用 YAML frontmatter：

```markdown
---
name: api-reviewer
description: 只读检查 API 变更与兼容性风险
tools:
  - read_file
  - glob
  - grep
disallowedTools:
  - write_file
  - edit_file
maxTurns: 20
permissionMode: plan
model: inherit
background: false
isolation: worktree
---

检查 API 变更的调用方、序列化契约和测试覆盖；不要修改文件。
```

内置角色包括：

- `general-purpose`：用于完整的独立任务。
- `Plan`：只做需求分析和实施计划。
- `Explore`：只读检索、阅读与调用链梳理。

子 Agent 可以在前台运行、转入后台，或使用独立 Git Worktree 隔离工作目录。

### Hooks

Hooks 从以下路径加载：

```text
<项目根>/.mewcode/hooks.yaml
~/.mewcode/hooks.yaml
```

支持的事件包括：

```text
SessionStart      SessionEnd       SessionResume
UserPromptSubmit  Stop             PreUserMessage
PreToolUse        PostToolUse      PreCompact
PostCompact       Notification
```

`UserPromptSubmit` 与 `PreToolUse` 是阻塞事件，不能配置为异步。动作类型为 `shell`、`prompt`、`http` 和 `subagent`。

```yaml
hooks:
  - name: audit-write
    event: PostToolUse
    if:
      all_of:
        - field: tool.name
          match:
            type: exact
            value: write_file
    action:
      type: shell
      command: echo "file changed"
    timeout: 10s
```

每个 Hook 可设置 `only_once`、`async` 与 `timeout`。超时格式支持 `ms`、`s` 和 `m`，默认 30 秒。单条配置错误会被跳过，不影响其他 Hook 或主会话。

## 会话、记忆与数据目录

### 项目数据

```text
.mewcode/
  config.yaml                 Provider 配置，不提交
  sessions/<session-id>/      会话记录、工具结果和待办
  memory/                     项目级长期记忆
  skills/<skill-name>/        项目级 Skills
  agents/<name>.md            项目级子 Agent 定义
  hooks.yaml                  项目级 Hooks
  settings.yaml               项目级权限规则
  settings.local.yaml         本地权限授权，不提交
  worktrees/                  MewCode 创建的 Worktree，不提交
```

每个会话拥有独立目录，核心文件如下：

```text
.mewcode/sessions/<session-id>/
  conversation.jsonl
  todos.json
  tool-results/
```

`todos.json` 只属于当前会话，因此不同会话的待办不会互相影响。会话文件会自动在启动时清理 30 天前的目录。

### 长期记忆

MewCode 会同时加载项目级和用户级长期记忆：

```text
<项目根>/.mewcode/memory/
~/.mewcode/memory/
```

每层可包含 `MEMORY.md` 和其他 Markdown 笔记。两层索引合并后最多向模型注入 25 KB。长期记忆由模型异步维护，适合保存稳定的项目知识、用户偏好和已确认的约束；不要将密钥、令牌或其他敏感信息写入记忆文件。

## 架构

```mermaid
flowchart TD
    A["用户输入 / 斜杠命令"] --> B["TUI 与会话运行时"]
    B --> C{"本地命令？"}
    C -->|"是"| D["会话、权限、Worktree 等本地处理"]
    C -->|"否"| E["Agent"]
    E --> F["提示词、指令、记忆、Skills"]
    F --> G["LLM Provider"]
    G --> H{"最终回答或工具调用？"}
    H -->|"最终回答"| I["写入会话并渲染"]
    H -->|"工具调用"| J["权限引擎"]
    J --> K["内置工具 / MCP / 子 Agent / Team"]
    K --> L["工具结果与公开事件"]
    L --> E
```

核心流程如下：

1. TUI 接收用户输入并将消息写入当前会话。
2. Agent 组合会话历史、项目指令、长期记忆、Skill 上下文和工具定义。
3. LLM 返回最终文本或结构化工具调用。
4. 权限引擎判定调用，工具执行后将结构化结果回灌给模型。
5. 模型给出最终回答，或继续下一轮工具调用，直到完成、取消、发生受控错误或到达轮次上限。

模型的私有思考流不会写入会话 JSONL、终端 UI 或执行日志。可见事件只包含公开的决策与工具执行状态。

## 开发与测试

### 常用命令

```powershell
.\gradlew.bat test
.\gradlew.bat shadowJar
.\gradlew.bat run
```

Linux 或 macOS：

```bash
./gradlew test
./gradlew shadowJar
./gradlew run
```

可执行 JAR 输出为：

```text
build/libs/mewcode.jar
```

### 测试范围

测试使用 JUnit 5，覆盖：

- Provider 配置、Agent Loop、取消、工具回灌与上下文压缩。
- 文件、命令、搜索、天气、待办和权限工具行为。
- MCP 配置、连接管理与工具调用。
- Session 持久化、恢复、隔离和清理。
- 长期记忆、Skills、Hooks、子 Agent、后台任务、Team 与 Worktree。
- TUI 模型、命令分发和可执行 JAR 构建。

涉及真实模型或外部服务的行为，应在配置真实 API 后于隔离终端中验证。建议使用 `tmux` 启动 MewCode，输入真实任务，观察工具调用和最终回复，再对照对应章节的 `docs/ch*/checklist.md` 验收。

### 项目结构

```text
src/main/java/com/mewcode/
  agent/          Agent Loop、子 Agent 与会话运行时
  command/        斜杠命令
  config/         Provider 与功能开关
  hook/           Hook 加载、条件与执行
  llm/            Anthropic、OpenAI 与兼容协议客户端
  mcp/            MCP 配置、连接和工具封装
  memory/         长期记忆
  permission/     权限模式、规则与沙箱
  skill/          Skill 发现、匹配与安装
  team/           多 Agent 协作
  tool/           内置工具与注册表
  tui/            终端用户界面
  worktree/       Git Worktree 生命周期管理
src/test/java/    自动化测试
docs/             分章节规格、计划、任务与验收记录
```

## 限制与安全

- MewCode 可以执行命令和修改文件。首次使用请保持 `default` 或 `plan` 权限模式，并在 Git 仓库中工作。
- `bypassPermissions` 会自动允许写入和执行操作，适合受控自动化环境，不适合不受信任的项目或提示词。
- 本地文件工具受项目根目录围栏保护；MCP Server、Hook Shell 动作和外部服务仍需要由使用者自行审计。
- `weather` 依赖外部天气服务，网络或服务异常会以工具错误形式返回。
- `search` 是确定性的内置演示搜索，不是联网搜索引擎。
- Team 的多窗格体验依赖本机 `tmux` 或 iTerm2；缺少这些工具时会回退到同进程后端。
- 本仓库当前未包含许可证文件。分发、复用或引入第三方代码前，请先补充并确认许可证策略。

## 贡献

欢迎通过 Issue 或 Pull Request 参与。提交前请至少完成：

```powershell
.\gradlew.bat test shadowJar
```

新增或变更功能时，请同步更新相关的 `docs/ch*/spec.md`、`plan.md`、`task.md` 与 `checklist.md`，并在真实终端会话中完成端到端验收。
