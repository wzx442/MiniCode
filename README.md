# MiniCode — 从零构建一个 Coding Agent

MiniCode 是一个用 Java 21 实现的**终端 AI 编程助手**（Coding Agent），对标 Claude Code、CodeBuddy Code 等产品。它不是一个简单的 LLM 封装，而是一个完整的 **Agent 操作系统**——包含对话引擎、工具系统、记忆层、权限防御、多 Agent 协作等基础设施。


---

## 快速开始

```bash
# 构建
./gradlew shadowJar

# 运行
java -jar build/libs/minicode-all.jar

# 配置文件
cp .minicode/config.yaml.example .minicode/config.yaml
# 编辑 .minicode/config.yaml，填入你的 LLM API Key
```

**前置条件**: Java 21+

---

## 五层架构总览

MiniCode 采用分层架构，由外到内共五层：

```
┌─────────────────────────────────────────┐
│  交互层 (Interaction)                    │
│  JLine TUI · Slash Command · Markdown    │
├─────────────────────────────────────────┤
│  引擎层 (Engine)                         │
│  Agent Loop · ReAct · Plan Mode          │
├─────────────────────────────────────────┤
│  工具层 (Tools)                          │
│  File I/O · Bash · Grep · Glob · MCP    │
├─────────────────────────────────────────┤
│  记忆层 (Memory)                         │
│  MEOWCODE.md · 会话持久化 · 上下文压缩    │
├─────────────────────────────────────────┤
│  安全层 (Security)                       │
│  权限门控 · 沙箱隔离 · Worktree · HITL   │
└─────────────────────────────────────────┘
```

---

## 章节导航

### 第一部分：Agent 核心 (第 1–4 章)


---

### 第 1 章 · 什么是 Coding Agent？

**核心命题**: Agent = LLM + Tools + Loop + Feedback

一个 Agent 不是单纯的 LLM 调用，而是让 LLM 在**循环**中自主决策、调用工具、观察结果、再决策的系统。

**Agent 四要素**:
| 要素 | 含义 | MiniCode 实现 |
|------|------|-------------|
| LLM | 推理大脑 | `llm/` — AnthropicClient / OpenAiClient |
| Tools | 手和脚 | `tool/` — ReadFile / WriteFile / Bash / Grep 等 |
| Loop | 循环决策 | `MiniCode.java` 主循环 |
| Feedback | 观察-修正 | 工具结果回传 LLM |

**为什么选 Coding Agent 来学习？** 因为编程领域的 Agent 有最明确的工具边界（文件系统、Shell）、最清晰的反馈信号（代码是否编译通过、测试是否通过）、以及最丰富的开源参考。

> 📂 源码入口: `src/main/java/com/minicode/MiniCode.java`

---

### 第 2 章 · LLM API 与对话管理器

**核心命题**: LLM 的 Messages API 是 Agent 的呼吸——每轮对话都在 messages 数组中累积。

**关键概念**:
- **Messages API**: 用 `system` / `user` / `assistant` 三种角色构建对话上下文
- **流式响应 (SSE)**: 实时逐 token 返回，提升用户体验
- **Token 管理**: 每个模型有最大 context window，超限需要压缩
- **多轮对话**: 历史消息按顺序累积，形成"记忆"

**MiniCode 实现**:
- `conversation/ConversationManager.java` — 管理消息列表，构建 API 请求
- `conversation/Message.java` — 统一消息模型
- `conversation/ToolUseBlock.java` / `ToolResultBlock.java` — 工具调用和结果的对话块
- `conversation/ThinkingBlock.java` — 模型的思考过程（CoT）
- `llm/LlmClient.java` — LLM 客户端抽象接口
- `llm/StreamEvent.java` — 流式事件模型

**不同 LLM 提供方**: MiniCode 支持 Anthropic、OpenAI、以及 OpenAI 兼容接口（如 DeepSeek、通义千问），通过 `llm/ModelResolver.java` 自动路由。

> 📂 源码: `src/main/java/com/minicode/conversation/`, `src/main/java/com/minicode/llm/`

---

### 第 3 章 · Function Calling 与工具系统

**核心命题**: Function Calling 是 LLM 与外部世界交互的桥梁——LLM 输出工具调用，Agent 执行并回传结果。

**MiniCode 内置 12 个工具**:

| 工具 | 用途 | 实现类 |
|------|------|--------|
| `ReadFile` | 读取文件 | `tool/impl/ReadFileTool.java` |
| `WriteFile` | 写入文件 | `tool/impl/WriteFileTool.java` |
| `EditFile` | 精确文本替换 | `tool/impl/EditFileTool.java` |
| `Bash` | 执行 Shell 命令 | `tool/impl/BashTool.java` |
| `Glob` | 文件名模式匹配 | `tool/impl/GlobTool.java` |
| `Grep` | 代码内容搜索 (ripgrep) | `tool/impl/GrepTool.java` |
| `AskUser` | 向用户提问 | `tool/impl/AskUserTool.java` |
| `ToolSearch` | 搜索 MCP 工具 | `tool/impl/ToolSearchTool.java` |
| `InstallSkill` | 安装 Skill 包 | `tool/impl/InstallSkillTool.java` |
| `EnterWorktree` | 进入 Git Worktree | `tool/impl/EnterWorktreeTool.java` |
| `ExitWorktree` | 退出 Git Worktree | `tool/impl/ExitWorktreeTool.java` |
| `ExitPlanMode` | 退出计划模式 | `tool/impl/ExitPlanModeTool.java` |

**工具注册与描述**:
- 每个工具实现 `Tool` 接口，提供 `getName()`、`getDescription()`、`getParameters()` (JSON Schema)、`execute()` 方法
- `tool/ToolRegistry.java` 管理所有工具的注册和查找
- **工具描述即 Prompt Engineering**：LLM 根据工具的描述和参数 Schema 决定调用哪个工具，因此描述的质量直接影响 Agent 的决策能力

> 📂 源码: `src/main/java/com/minicode/tool/`

---

### 第 4 章 · ReAct 范式与 Agent Loop

**核心命题**: ReAct (Reasoning + Acting) 是 Agent Loop 的标准范式——思考 → 行动 → 观察 → 再思考，循环直到任务完成。

**Agent Loop 流程**:
```
while (未完成) {
    1. 构建 messages（system prompt + 历史 + 工具定义）
    2. 调用 LLM，获取响应
    3. 如果 LLM 输出文本 → 展示给用户，检查是否结束
    4. 如果 LLM 输出 tool_use → 执行工具，将结果追加到 messages
    5. 检查终止条件（达到最大轮次 / LLM 输出 stop_reason）
}
```

**关键设计决策**:
- **Stop 条件**: 最大轮次限制（防止死循环）+ LLM 自身的 stop_reason
- **AgentEvent 流**: 将循环中的每个事件（thinking、tool_use、tool_result、text）抽象为统一的事件流，TUI 层订阅渲染
- **Plan Mode（计划模式）**: 在执行前先生成计划，用户审核通过后再执行——对应 `plan/PlanFile.java` 和 `prompt/PlanModePrompt.java`
- **并行工具调用**: 当多个工具调用相互独立时，并行执行以提升效率

> 📂 源码: `src/main/java/com/minicode/MiniCode.java`（主循环）, `src/main/java/com/minicode/plan/`

---

### 第二部分：系统设计 (第 5–8 章)

这四个章节涉及 Agent 操作系统的核心基础设施。

---

### 第 5 章 · System Prompt 如何设计？

**核心命题**: System Prompt 是 Agent 的"灵魂"——它定义了 Agent 的行为边界、工作模式和个性。

**System Prompt 的七大模块**:
1. **身份定义** — "你是谁？"（如 WorkBuddy / Claude Code 的身份表述）
2. **核心能力** — "你能做什么？"（研究、写作、编程、数据分析等）
3. **行为约束** — "你不能做什么？"（内容安全、隐私保护、文件操作规则）
4. **工作模式** — Craft / Plan / Ask 三种模式的切换规则
5. **工具使用指南** — 如何使用工具，什么情况优先用什么工具
6. **输出格式** — Markdown 渲染、代码块、文件展示等格式约定
7. **环境信息** — 操作系统、Shell、工作目录等动态注入的信息

**MiniCode 实现**: `prompt/PromptBuilder.java` 负责按模块组装 System Prompt，并注入 `system-reminder`（包含当前工作目录、日期时间、用户信息等动态内容）。

> 📂 源码: `src/main/java/com/minicode/prompt/`

---

### 第 6 章 · 五层纵深权限防御

**核心命题**: Coding Agent 拥有执行任意 Shell 命令和读写文件的能力，安全不是可选项，而是生存底线。

**威胁模型**:
- 恶意 Prompt 注入（让 Agent 执行 `rm -rf /`）
- LLM 幻觉导致误删文件
- 通过符号链接逃逸工作目录

**五层防御体系**:

| 层级 | 名称 | 机制 |
|------|------|------|
| L1 | 黑名单 | 拦截危险命令（如 `rm -rf /`、`curl | sh`） |
| L2 | 沙箱 | macOS Seatbelt / Linux Bubblewrap / Windows AppContainer + Job Object 进程隔离 |
| L3 | 规则引擎 | 基于文件路径、命令模式的细粒度规则 |
| L4 | 模式控制 | Plan Mode（先计划再执行）、Ask Mode（只读）|
| L5 | HITL (人在回路) | 高风险操作弹窗要求用户确认 |

**MiniCode 实现**:
- `permission/PermissionChecker.java` — 统一的权限检查入口
- `permission/PermissionMode.java` — 三种权限模式（Craft / Plan / Ask）
- `permission/PermissionResponse.java` — 权限决策结果
- `sandbox/` — Sandbox 接口 + BwrapSandbox / SeatbeltSandbox / WindowsSandbox 实现
- **符号链接保护**: 文件操作前检查真实路径，防止通过 symlink 逃逸

> 📂 源码: `src/main/java/com/minicode/permission/`, `src/main/java/com/minicode/sandbox/`

#### OS 级沙箱配置

沙箱在 Windows、macOS、Linux 上都是可选功能，并且**默认关闭**。可在配置文件中显式开启：

```yaml
sandbox:
  enabled: true
  autoAllow: true
  networkEnabled: false
```

运行中可使用 `/sandbox 1` 开启“沙箱 + 自动放行”、`/sandbox 2` 开启“沙箱 + 常规权限”，或使用 `/sandbox 3` 关闭。显式请求开启但平台能力不可用时，BashTool 会拒绝执行并返回带失败阶段的明确错误，不会降级为裸命令。

Windows 实现要求 Windows 10/11、Java 21、Git Bash，以及支持 Windows ACL 的 NTFS/ReFS 项目卷。它使用每条命令独立的 classic AppContainer 身份与 kill-on-close Job Object：项目和显式授权根可写，受保护路径以显式 deny ACE 优先，项目外目标不可访问；`networkEnabled: false` 不授予网络能力，开启时仅授予 `internetClient` 出站公网能力，不授予 localhost/私网、入站或监听能力。运行不依赖管理员权限、WSL、Windows Sandbox、Docker、驱动或后台服务。

```powershell
.\gradlew.bat test --console=plain
.\gradlew.bat windowsSandboxIntegrationTest --console=plain
.\gradlew.bat shadowJar --console=plain
```

Windows 原生集成测试必须在安装了 Git Bash 的标准用户环境运行；前置条件不满足时会显示明确的 skipped 原因。

---

### 第 7 章 · MCP 协议与开放工具生态

**核心命题**: MCP (Model Context Protocol) 让 Agent 的工具能力从"内置"扩展到"任意第三方提供"。

**MCP 协议核心**:
- **JSON-RPC 2.0**: MCP 基于 JSON-RPC，客户端和服务端通过标准化的请求/响应通信
- **三大原语**: `tools/list`（列出工具）、`tools/call`（调用工具）、`resources/list`（列出资源）
- **传输层**: 支持 stdio（子进程通信）和 HTTP SSE（网络通信）

**MCP 的价值**: 将工具提供方（MCP Server）和工具消费方（Agent）解耦。社区可以为任意服务编写 MCP Server，Agent 无需任何代码修改即可使用。

**MiniCode 实现**: `mcp/McpManager.java` 负责 MCP 客户端生命周期管理——启动/停止 MCP Server 进程，维护 JSON-RPC 连接，将 MCP 工具注入到工具注册表中。

> 📂 源码: `src/main/java/com/minicode/mcp/`, `src/main/java/com/minicode/config/McpServerConfig.java`

---

### 第 8 章 · 上下文压缩与 Token 管理

**核心命题**: 上下文窗口有限（通常 128K-200K tokens），但对话可以无限增长——压缩是必然需求。

**两层策略**:

1. **大结果落盘 (Disk Offloading)**: 当工具返回结果超过阈值（如 10K tokens），将完整结果写入磁盘文件，只将摘要注入上下文。LLM 需要详细信息时可以再读取。

2. **自动压缩 (Auto-Compaction)**: 当对话 tokens 接近模型 context window 上限时，自动对历史消息进行摘要压缩——保留关键决策和文件修改，丢弃冗余的工具调用和结果。

**MiniCode 实现**:
- `compact/ContextCompactor.java` — 自动压缩引擎，检测 token 用量并触发压缩
- `compact/RecoveryState.java` — 压缩后的恢复状态，确保压缩不丢失关键上下文
- `toolresult/ToolResultBudget.java` — 工具结果预算管理
- `toolresult/ContentReplacementState.java` / `ContentReplacementRecord.java` — 大结果的磁盘替换生命周期

**设计要点**: 工具结果是上下文膨胀的首要元凶（一个 `grep` 可能返回数万行），所以工具结果管理是压缩系统的第一道防线。

> 📂 源码: `src/main/java/com/minicode/compact/`, `src/main/java/com/minicode/toolresult/`

---

### 第三部分：扩展能力 (第 9–15 章)

这些章节构建 Agent 的高级能力——记忆、命令、技能、Hook、子 Agent、Worktree、多 Agent 协作。

---

### 第 9 章 · 跨会话记忆与会话持久化

**核心命题**: Agent 默认是"失忆"的——每次启动都是空白。记忆系统让 Agent 跨越会话边界，形成长期经验。

**三层记忆架构**:

| 层级 | 存储位置 | 作用域 | 机制 |
|------|---------|--------|------|
| L1 · 指令文件 | `.minicode/MEWCODE.md` | 项目级 | 用户手动维护的项目规范、偏好 |
| L2 · 会话持久化 | `.minicode/sessions/xxx.jsonl` | 会话级 | 完整会话记录的 JSONL 存储，可恢复 |
| L3 · 自动记忆 | `.minicode/memory/` | 项目级 | Agent 自动提取的重要决策和知识点 |

**MiniCode 实现**:
- `memory/MemoryManager.java` — 记忆系统总控
- `memory/MemoryScanner.java` — 扫描 `.minicode/` 目录加载指令和配置
- `memory/InstructionLoader.java` — 加载 MEWCODE.md 等指令文件
- `memory/MemoryRecall.java` — 记忆召回，将相关记忆注入 System Prompt
- `history/HistoryStore.java` — 会话历史 JSONL 读写

**记忆治理**: 自动记忆需要摘要和去重机制，避免无限制膨胀。记忆按年龄分级（`memory/MemoryAge.java`），过期记忆自动淘汰。

> 📂 源码: `src/main/java/com/minicode/memory/`, `src/main/java/com/minicode/history/`

---

### 第 10 章 · Slash Command 命令框架

**核心命题**: Slash Command 是用户与 Agent 交互的快捷方式——`/help`、`/clear`、`/memory` 等，让用户用最短的输入触发最常用的操作。

**命令框架设计**:
- `Command` 接口（`getName()`、`getDescription()`、`execute(CommandContext)`）
- `CommandRegistry` — 命令注册表
- `CommandLoader` — 扫描并加载内置命令
- `CommandContext` — 命令执行的上下文（当前对话、会话状态等）

**命令类型**:
- **系统命令**: `/help`、`/clear`、`/exit`
- **会话命令**: `/memory`、`/compact`、`/status`
- **模式切换**: `/plan`、`/ask`、`/craft`

**设计考量**: 命令框架不依赖 LLM——用户输入以 `/` 开头时，优先匹配命令而非交给 LLM，减少不必要的 API 调用。

> 📂 源码: `src/main/java/com/minicode/command/`

---

### 第 11 章 · Skill 可复用技能包

**核心命题**: Skill 是将 AI 提示和工作流"打包"成可复用的技能包——类似于给 Agent 安装"插件"。

**Skill 定义格式**: YAML 元数据 + Markdown 指令体。
```yaml
---
name: my-skill
description: 描述这个技能做什么
version: 1.0.0
---
# 技能指令内容 (Markdown)
当触发此技能时，按照以下步骤操作...
```

**MiniCode 实现**:
- `skill/SkillCatalog.java` — 技能目录，管理已安装的 Skill
- `skill/SkillInstaller.java` — Skill 安装器，从本地路径或 URL 安装
- `skill/SkillExecutor.java` — Skill 执行引擎，注入 Skill 的指令到 System Prompt
- `skill/SkillForkHost.java` — Skill Fork 模式（见第 13 章）
- `skill/BuiltinSkills.java` — 内置 Skill（如 skill-creator）
- `skill/InstallReport.java` — 安装报告

**Skill 执行模式**: 当 Skill 被触发时，将其 Markdown 指令注入到 System Prompt 中，LLM 按照指令执行。这是一种"上下文注入"模式——不需要修改 Agent 代码就能扩展能力。

**内置 Skill 示例**: `.minicode/skills/skill-creator/` 是一个帮助用户创建新 Skill 的元技能。

> 📂 源码: `src/main/java/com/minicode/skill/`

---

### 第 12 章 · Hook 生命周期钩子

**核心命题**: Hook 是 Agent 的可编程扩展点——在关键生命周期事件发生时自动触发用户定义的脚本或操作。

**15+ 生命周期事件**:
- 会话级: `SessionStart`、`SessionEnd`
- 用户输入: `PreToolUse`（工具调用前）、`PostToolUse`（工具调用后）
- 通知: `Notification`（任务完成提醒）
- 文件操作: `FileChange`（文件被修改后触发）

**Hook 配置 (YAML)**:
```yaml
hooks:
  - event: PostToolUse
    tool: Bash
    command: "python3 check_command.py"
  - event: FileChange
    pattern: "*.java"
    command: "./gradlew compileJava"
```

**事件-动作映射**: 每个 Hook 定义事件类型 + 触发条件（工具名、文件模式等）+ 执行动作（Shell 命令或脚本）。

**MiniCode 实现**: `hook/HookEngine.java` — Hook 引擎，负责事件匹配、条件判断、脚本调度。支持优先级系统，多个 Hook 按优先级顺序执行。

> 📂 源码: `src/main/java/com/minicode/hook/`, `src/main/java/com/minicode/config/HookConfig.java`

---

### 第 13 章 · SubAgent 子任务分发

**核心命题**: 复杂任务需要分解——将工作分发给专门的子 Agent，各自独立完成，结果汇总。

**两种创建模式**:

| 模式 | 机制 | 适用场景 |
|------|------|---------|
| Definition-based | 预定义的 Agent 配置（角色、工具集、Prompt） | 固定分工（如代码审查员、测试员） |
| Fork-based | 从当前 Agent Fork 出一个副本 | 动态任务分解（如同时搜索多个代码库） |

**RunToCompletion 原则**: 子 Agent 创建后独立运行直到完成，不反复与父 Agent 交互。这避免了"微管理"——父 Agent 只需等待结果。

**上下文隔离**: 每个子 Agent 有独立的对话上下文，不共享父 Agent 的消息历史。这既节约 token，也避免上下文污染。

**MiniCode 实现**:
- `teams/SpawnDispatcher.java` — 子 Agent 派发器
- `teams/TeammateRunner.java` — 子 Agent 运行器，管理其生命周期
- `teams/TeammateProgress.java` — 子 Agent 进度追踪

**工具过滤**: 子 Agent 的工具集可以被限制——比如代码审查员只有只读工具（ReadFile、Grep、Glob），没有写入工具。这是安全的重要一环。

> 📂 源码: `src/main/java/com/minicode/teams/SpawnDispatcher.java`, `src/main/java/com/minicode/teams/TeammateRunner.java`

---

### 第 14 章 · Git Worktree 并行隔离

**核心命题**: Git Worktree 让多个 Agent 在同一个仓库的不同分支上并行工作，互不干扰——这是并行任务隔离的基础设施。

**Worktree 操作**:
- `git worktree add <path> <branch>` — 创建新 worktree
- `git worktree remove <path>` — 删除 worktree
- `git worktree list` — 列出所有 worktree

**MiniCode 实现**:
- `worktree/WorktreeManager.java` — Worktree 生命周期管理（创建、切换、合并、清理）
- `worktree/AgentWorktree.java` — Agent 视角的 Worktree 抽象
- `worktree/SlugValidator.java` — 分支名合法性校验
- `worktree/StaleCleanup.java` — 过期 Worktree 自动清理
- `worktree/WorktreeChanges.java` — 变更追踪
- `worktree/WorktreeSession.java` — 会话绑定
- `worktree/WorktreeSessionStore.java` — 会话持久化

**生命周期管理**: 创建时从主分支 fork，任务完成后合并回主分支并清理 worktree，确保不留下"僵尸"目录。

**安全考量**: Worktree 结合沙箱使用——Agent 被限制在 worktree 目录内，不能访问主仓库或其他 worktree。

> 📂 源码: `src/main/java/com/minicode/worktree/`

---

### 第 15 章 · 多 Agent 团队协作

**核心命题**: 单一 Agent 有其能力边界——复杂项目需要多个专业 Agent 组成团队，通过消息传递和任务协调完成工作。

**Agent Team 结构**:
```
Team Lead (协调员)
├── PM Agent (需求分析)
├── FE Agent (前端开发)
├── BE Agent (后端开发)
└── QA Agent (测试审查)
```

**三种执行后端**:

| 后端 | 机制 | 特点 |
|------|------|------|
| tmux | 在独立 tmux 窗口中运行 | 真实进程隔离，可观察 |
| iTerm2 | 在独立 iTerm2 标签中运行 | macOS 原生体验 |
| In-Process | 在当前进程内 Fork | 最轻量，适合简单任务 |

**协作机制**:
- **SendMessage**: Agent 间通过消息系统通信，支持定向发送和广播
- **Task 协调**: `teams/SharedTaskStore.java` 实现共享任务板，Team Lead 分配任务，成员认领执行
- **文件邮箱**: `teams/FileMailBox.java` 通过文件系统传递结构化消息（IPC）
- **冲突预防**: `Coordinator Mode` 下，文件写入操作需要协调员批准，防止多个 Agent 同时修改同一文件

**MiniCode 实现**:
- `teams/TeamManager.java` — 团队生命周期管理（创建、解散）
- `teams/Coordinator.java` — 协调员 Agent，负责任务分配和冲突仲裁
- `teams/TeamTools.java` — 团队协作工具（SendMessage、TaskCreate 等）
- `teams/AgentNameRegistry.java` — Agent 名称注册与解析
- `teams/Transcript.java` — 团队协作转录记录

> 📂 源码: `src/main/java/com/minicode/teams/`

---

### 第 16 章 · 回顾与展望

**我们已经构建了什么**:
一个完整的 Coding Agent 操作系统——从 LLM 对话到多 Agent 团队，从文件操作到权限防御，从记忆系统到 MCP 扩展。

**核心设计原则回顾**:
1. **正交性** — 每一层关注自己的事，层与层之间通过清晰接口交互
2. **渐进增强** — 不是一次性实现所有功能，而是逐层叠加
3. **安全内建** — 安全不是事后补丁，而是从第 6 章就嵌入架构
4. **可扩展性** — MCP、Skill、Hook 三个扩展机制，让 Agent 能力无限生长

**未来方向**:
- VLM (视觉语言模型) 集成 — 让 Agent 能"看懂"截图、设计稿
- 浏览器自动化 — 让 Agent 能操作网页、填写表单
- 更强的推理能力 — 利用 o1/o3 等推理模型处理复杂问题
- IDE 深度集成 — 不仅是终端工具，而是 IDE 的"副驾驶"

---

## 源码包结构速查

| 包 | 职责 | 对应章节 |
|----|------|---------|
| `llm/` | LLM 客户端（Anthropic/OpenAI） | 第 2 章 |
| `conversation/` | 对话管理与消息模型 | 第 2 章 |
| `tool/` | 工具系统（12 个内置工具） | 第 3 章 |
| `prompt/` | System Prompt 构建 | 第 5 章 |
| `permission/` | 权限门控与模式控制 | 第 6 章 |
| `sandbox/` | 沙箱隔离（Bwrap/Seatbelt/AppContainer） | 第 6 章 |
| `mcp/` | MCP 协议客户端 | 第 7 章 |
| `compact/` | 上下文压缩 | 第 8 章 |
| `toolresult/` | 工具结果预算管理 | 第 8 章 |
| `memory/` | 跨会话记忆系统 | 第 9 章 |
| `history/` | 会话历史持久化 | 第 9 章 |
| `command/` | Slash Command 框架 | 第 10 章 |
| `skill/` | Skill 可复用技能包 | 第 11 章 |
| `hook/` | Hook 生命周期钩子 | 第 12 章 |
| `teams/` | 多 Agent 团队协作 | 第 13, 15 章 |
| `worktree/` | Git Worktree 并行隔离 | 第 14 章 |
| `session/` | CLI 会话管理 | — |
| `config/` | YAML 配置加载 | — |
| `remote/` | Web 远程模式（Javalin） | — |
| `print/` | 打印模式 | — |
| `filehistory/` | 文件历史追踪 | — |

---

## 技术栈

| 组件 | 技术 | 用途 |
|------|------|------|
| 语言 | Java 21 | — |
| 构建 | Gradle (Kotlin DSL) + Shadow Plugin | Uber JAR |
| 终端 | JLine 3.28 | 终端 I/O |
| TUI | Mordant 3.0 | 富文本渲染 & Markdown |
| LLM | Anthropic Java SDK / OpenAI Java SDK | AI 对话 |
| MCP | MCP SDK 1.1.3 (io.modelcontextprotocol) | 工具协议 |
| Web | Javalin 6.6 | 远程 Web 模式 |
| 配置 | SnakeYAML 2.2 | YAML 解析 |
| JSON | Jackson 2.21 | JSON 序列化 |
| Windows 原生 API | JNA 5.19.1 | AppContainer、Job Object 与进程启动 |
| 测试 | JUnit Jupiter 5.11 | 单元测试 |

---

## 许可证

本项目为学习性质的个人项目。
