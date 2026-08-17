# 多协议 LLM 终端对话客户端 Plan

## 架构概览

项目采用 Java 21、JLine 3、自建轻量状态循环及 Anthropic/OpenAI 官方 Java SDK，按以下层次组织：

1. 入口层 `com.minicode.MiniCode`：加载配置、装配应用并启动终端程序。
2. 配置层 `com.minicode.config`：读取并校验 `.minicode/config.yaml`，生成 provider 配置。
3. 协议层 `com.minicode.llm`：定义协议无关的流式接口和事件，分别适配 Anthropic 与 OpenAI；OpenAI 兼容端点复用 OpenAI 适配器。
4. 会话层 `com.minicode.conversation`：保存进程内 user/assistant 文本历史并提供不可变快照。
5. TUI 运行时层 `com.minicode.tui.tea`：基于 JLine 管理 raw mode、按键、窗口变化、事件队列、定时刷新、内联重绘和终端恢复。
6. TUI 应用层 `com.minicode.tui`：管理 provider 选择、输入、会话展示、流式缓冲、计时、错误恢复和 Markdown 定型。
7. 展示资源层 `com.minicode.presentation`：提供 system prompt、猫咪横幅、样式、安全文本处理和 Markdown 渲染。

网络流在虚拟线程中阻塞消费，所有界面状态只由 TUI 主事件循环修改。后台线程只能向线程安全事件队列投递消息，不直接修改模型或绘制终端。

### 需求归属

| 需求 | 架构归属 |
|------|----------|
| F1 | 配置层、入口层 |
| F2 | TUI 应用层、协议层工厂 |
| F3–F5 | 协议层 |
| F6 | 会话层 |
| F7–F10、F12 | TUI 运行时层、TUI 应用层、展示资源层 |
| F11 | 协议层错误清洗、TUI 应用层错误恢复 |

## 核心数据结构

### 配置模型

```java
public enum ProviderProtocol {
    ANTHROPIC, OPENAI, OPENAI_COMPAT
}

public final class ProviderConfig {
    public String name();
    public ProviderProtocol protocol();
    public URI baseUrl();          // 可空
    public String apiKey();
    public String model();
    public boolean thinking();

    @Override
    public String toString();      // apiKey 必须脱敏
}

public record AppConfig(List<ProviderConfig> providers) {
    // 构造时防御性复制
}
```

`ConfigLoader.load(Path)` 返回 `AppConfig`。配置错误抛出 `ConfigException`，异常消息只包含文件或字段位置及可操作说明，不包含密钥或原始配置全文。

### 会话模型

```java
public enum Role { USER, ASSISTANT }

public record ChatMessage(Role role, String content) {}

public final class ConversationHistory {
    public void appendUser(String content);
    public void appendAssistant(String content);
    public List<ChatMessage> snapshot();
}
```

`snapshot()` 返回不可变副本。历史只存在于内存中；用户提交后立即加入历史，成功的完整助手正文在流结束后加入历史，失败不生成助手消息。

### LLM 接口

```java
public record ChatRequest(
    String systemPrompt,
    List<ChatMessage> messages
) {}

public sealed interface LlmEvent {
    record TextDelta(String text) implements LlmEvent {}
    record Completed() implements LlmEvent {}
    record Failed(String displayMessage) implements LlmEvent {}
}

public interface LlmClient extends AutoCloseable {
    void stream(ChatRequest request, Consumer<LlmEvent> sink);
    @Override void close();
}

public final class LlmClientFactory {
    public static LlmClient create(ProviderConfig provider);
}
```

`stream` 是阻塞方法，由调用方放入虚拟线程执行。Anthropic thinking 增量在适配器内部识别并丢弃，不进入统一事件接口。`OPENAI` 和 `OPENAI_COMPAT` 均创建 `OpenAiLlmClient`，区别仅在客户端端点配置。

### TUI 状态与消息

```java
public enum AppState { PROVIDER_SELECT, READY, STREAMING }

public sealed interface TuiMessage {
    record KeyPressed(KeyStroke key) implements TuiMessage {}
    record WindowResized(int width, int height) implements TuiMessage {}
    record StreamReceived(LlmEvent event) implements TuiMessage {}
    record Tick(Instant now) implements TuiMessage {}
    record QuitRequested() implements TuiMessage {}
}

public interface Model {
    Command init();
    UpdateResult update(TuiMessage message);
    String view();
}

public record UpdateResult(Model model, Command command) {}
```

`Command` 是 sealed interface，只包含本期需要的 `None`、`Batch`、`Tick`、`RunAsync`、`PrintLine` 和 `Quit`。`RunAsync` 接收事件投递器，使 TUI 应用可以在后台执行流请求，同时保持运行时层不依赖具体 LLM 类型。

### 展示接口

```java
public final class MarkdownRenderer {
    public String render(String markdown, int width);
}

public final class PromptResources {
    public String systemPrompt();
    public String banner(String version, Path workingDirectory);
}
```

## 模块设计

### `config`

**职责：** 读取 YAML、字段绑定、启动期校验和安全错误报告。

**对外接口：** `ConfigLoader.load(Path)`、`AppConfig`、`ProviderConfig`。

**校验：** providers 必须为非空列表；每项的 name、protocol、api_key、model 必填；protocol 只接受 anthropic、openai、openai-compat；非空 base_url 必须为绝对 HTTP(S) URI。任何错误转换为 `ConfigException`。

**依赖：** SnakeYAML、JDK 文件和 URI API。

### `conversation`

**职责：** 维护当前进程内的纯文本对话历史。

**对外接口：** `appendUser`、`appendAssistant`、`snapshot`。

**约束：** 不持久化、不压缩、不截断，不暴露可变内部集合。

**依赖：** 无外部依赖。

### `llm`

**职责：** 构造协议请求、消费 SDK 流、过滤 thinking、发出统一事件并清洗错误。

**Anthropic：** 使用 `AnthropicOkHttpClient`；发送 system prompt 和完整历史；`thinking=true` 时设置 1024 token 的 thinking budget；所有请求最大输出 8192 tokens；仅转发 text delta。

**OpenAI：** 使用 `OpenAIOkHttpClient` 的流式 Chat Completions；发送 system 消息和完整历史；最大输出 8192 tokens；配置 base_url 时覆盖默认端点。`thinking` 对 OpenAI 协议不产生额外请求字段。

**共同约束：** SDK `maxRetries(0)`；流响应使用 try-with-resources；客户端可关闭；捕获异常后通过 `ErrorSanitizer` 输出不含密钥的 `Failed`；一次流恰好以 `Completed` 或 `Failed` 结束。

**依赖：** Anthropic Java SDK、OpenAI Java SDK、配置层、会话消息类型。

### `presentation`

**职责：** 提供固定 system prompt、猫咪 banner、颜色样式、控制字符清理及宽度感知的 Markdown 渲染。

**安全：** 模型正文只保留换行、制表符和可打印字符，移除模型提供的 ESC/C0 控制字符；ANSI 只由本模块产生。

**依赖：** Mordant Markdown。

### `tui.tea`

**职责：** 提供单线程 Model-Update-View 运行时。

**行为：** `Program` 使用 JLine system terminal，保存原始属性后进入 raw mode；读取按键并解析方向键、Enter、`ESC + Enter`、Ctrl+C；监听 WINCH；执行 Tick、后台任务、scrollback 输出和退出命令；每次更新后内联重绘。

**退出保证：** `finally` 中关闭后台执行器、恢复信号处理器和终端属性、显示光标并刷新输出。

**依赖：** JLine 3。

### `tui`

**职责：** 实现 provider 选择和完整对话状态机。

**行为：**
- PROVIDER_SELECT：方向键移动，Enter 创建活动客户端并进入 READY。
- READY：允许编辑、`Alt+Enter` 换行、Enter 提交；修剪后的完整输入等于 `/exit` 时退出。
- STREAMING：忽略新提交，但保留滚动和 Ctrl+C；提交后立即开始计时，首个正文前显示动画，正文到达后实时追加纯文本。
- Completed：正文加入历史，按当前宽度渲染 Markdown 并写入 scrollback，固化总耗时，返回 READY。
- Failed：展示可区分错误，释放本轮状态，返回 READY。

**依赖：** `config`、`conversation`、`llm`、`presentation`、`tui.tea`。

### 入口 `MiniCode`

**职责：** 从固定路径加载配置，创建模型与 Program 并运行。

**错误行为：** 配置失败只向标准错误输出可读消息并以非零状态结束；不解析业务命令行参数。

## 模块交互

### 启动

```text
MiniCode.main
  → ConfigLoader.load(".minicode/config.yaml")
  → 失败：安全错误 + 非零退出
  → 创建 MiniCodeModel、Program
  → 单 provider：创建 LlmClient → READY
  → 多 provider：PROVIDER_SELECT → 用户选择 → 创建 LlmClient → READY
```

### 单轮成功

```text
Enter
  → 检查 READY 且输入非空
  → 清空输入、追加 user、启动计时、进入 STREAMING
  → RunAsync 在虚拟线程调用 LlmClient.stream(system prompt + 历史快照)
  → TextDelta 经事件队列返回主线程
  → 追加纯文本流式缓冲并重绘
  → Completed
  → 追加完整 assistant 历史
  → 清理控制字符并按终端宽度渲染 Markdown
  → PrintLine 写入 scrollback，显示总耗时
  → READY
```

### 失败恢复

```text
SDK/网络异常
  → ErrorSanitizer 清洗
  → Failed 经事件队列返回主线程
  → 停止计时并显示错误
  → 不追加 assistant 消息
  → 释放流资源
  → READY
```

### 输入、窗口与退出

```text
Alt+Enter → 输入缓冲插入换行
Enter     → READY 时提交；STREAMING 时忽略
/exit     → READY 时退出
Ctrl+C    → 任意状态请求退出
WINCH     → 更新宽高并重新计算布局
退出      → 关闭客户端 → 清除临时视图 → 恢复终端状态
```

## 文件组织

```text
MiniCode/
├── settings.gradle.kts
├── build.gradle.kts
├── gradlew
├── gradlew.bat
├── gradle/wrapper/
│   ├── gradle-wrapper.jar
│   └── gradle-wrapper.properties
├── .gitignore
├── .minicode/
│   └── config.yaml.example
├── src/main/java/com/minicode/
│   ├── MiniCode.java
│   ├── config/
│   │   ├── AppConfig.java
│   │   ├── ProviderConfig.java
│   │   ├── ProviderProtocol.java
│   │   ├── ConfigLoader.java
│   │   └── ConfigException.java
│   ├── conversation/
│   │   ├── Role.java
│   │   ├── ChatMessage.java
│   │   └── ConversationHistory.java
│   ├── llm/
│   │   ├── ChatRequest.java
│   │   ├── LlmEvent.java
│   │   ├── LlmClient.java
│   │   ├── LlmClientFactory.java
│   │   ├── AnthropicLlmClient.java
│   │   ├── OpenAiLlmClient.java
│   │   └── ErrorSanitizer.java
│   ├── presentation/
│   │   ├── PromptResources.java
│   │   ├── MarkdownRenderer.java
│   │   └── Styles.java
│   └── tui/
│       ├── AppState.java
│       ├── ChatEntry.java
│       ├── InputBuffer.java
│       ├── MiniCodeModel.java
│       └── tea/
│           ├── Program.java
│           ├── Model.java
│           ├── TuiMessage.java
│           ├── KeyStroke.java
│           ├── Command.java
│           └── UpdateResult.java
└── src/test/java/com/minicode/
    ├── config/ConfigLoaderTest.java
    ├── conversation/ConversationHistoryTest.java
    ├── llm/ErrorSanitizerTest.java
    ├── presentation/MarkdownRendererTest.java
    └── tui/MiniCodeModelTest.java
```

真实 `.minicode/config.yaml` 由 `.gitignore` 排除，仅提交示例配置。测试使用伪造 `LlmClient`，不需要真实密钥。

## 技术决策

| 决策点 | 选择 | 理由 |
|--------|------|------|
| Java | Java 21 toolchain | 使用虚拟线程，源码和字节码目标一致 |
| 构建 | Gradle Wrapper 9.4.1 | Java 17 可启动构建，再由 toolchain 获取/使用 JDK 21 |
| Toolchain | Foojay resolver | 当前开发机没有 JDK 21 |
| fat jar | Shadow 9.6.1，合并 service files | 与 Gradle 9.4 和 Java 17 启动环境兼容，生成可执行单 jar |
| TUI | JLine 3 + 自建轻量状态循环 | 满足 raw input、窗口信号和精确内联布局 |
| 渲染模式 | 内联渲染，不使用 alternate screen | 保留启动前输出和已完成内容的 scrollback |
| 并发 | 单 UI 线程 + 每轮一个虚拟线程 + 阻塞队列 | 网络不阻塞界面，模型无并发写入 |
| LLM 接入 | Anthropic/OpenAI 官方 Java SDK | 使用官方流式 API并隔离协议差异 |
| SDK 重试 | `maxRetries(0)` | 遵守不自动重试的范围约束 |
| OpenAI 兼容端点 | 复用 OpenAI 适配器并覆盖 baseUrl | 避免重复实现 |
| 输出上限 | 最大输出 8192；Anthropic thinking budget 1024 | 不增加配置字段，同时满足 thinking API 约束 |
| Markdown | Mordant `mordant-markdown` | 支持终端 Markdown 和宽度感知 |
| 配置 | SnakeYAML 手动绑定 | 字段校验及错误内容完全可控 |
| 输入 | raw mode；`ESC + Enter` 识别为 Alt+Enter | 与批准的快捷键一致 |
| 安全输出 | 先移除模型控制字符，再生成可信 ANSI | 防止终端控制序列注入 |
| 历史 | 进程内集合并返回不可变快照 | 满足多轮且不持久化 |
| 测试 | JUnit + 伪 LLM 状态测试 + tmux 端到端 | 覆盖逻辑、异步状态和真实终端行为 |

所有依赖在 `build.gradle.kts` 中固定具体版本，不使用动态版本。Plan 明确排除工具调用、MCP、权限/审批对话框、远程模式、非交互模式、运行时 provider 切换、流式取消及额外 slash 命令。
