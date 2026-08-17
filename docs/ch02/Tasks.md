# 多协议 LLM 终端对话客户端 Tasks

> 顶层包：`com.minicode`。所有命令从项目根目录执行；Windows 使用 `./gradlew.bat`。

## 文件清单

| 操作 | 文件 | 职责 |
|------|------|------|
| 新建 | `settings.gradle.kts` | 项目名及 Foojay toolchain resolver |
| 新建 | `build.gradle.kts` | Java 21、依赖、测试、application、Shadow 配置 |
| 新建 | `gradlew`、`gradlew.bat`、`gradle/wrapper/*` | Gradle 9.4.1 Wrapper |
| 新建 | `.gitignore`、`.minicode/config.yaml.example` | 忽略密钥/构建产物及提供配置示例 |
| 新建 | `src/main/java/com/minicode/MiniCode.java` | 入口装配和启动错误处理 |
| 新建 | `src/main/java/com/minicode/config/*` | 配置模型、加载、校验和异常 |
| 新建 | `src/main/java/com/minicode/conversation/*` | 角色、消息和进程内历史 |
| 新建 | `src/main/java/com/minicode/llm/*` | 统一流接口、错误清洗和两个 SDK 适配器 |
| 新建 | `src/main/java/com/minicode/presentation/*` | prompt、banner、样式、文本清理和 Markdown |
| 新建 | `src/main/java/com/minicode/tui/tea/*` | 终端事件循环、消息、命令和内联渲染 |
| 新建 | `src/main/java/com/minicode/tui/*` | 输入缓冲、展示项和对话状态机 |
| 新建 | `src/test/java/com/minicode/config/ConfigLoaderTest.java` | 配置正常及异常路径测试 |
| 新建 | `src/test/java/com/minicode/conversation/ConversationHistoryTest.java` | 历史顺序和不可变快照测试 |
| 新建 | `src/test/java/com/minicode/llm/ErrorSanitizerTest.java` | 密钥和敏感字段清洗测试 |
| 新建 | `src/test/java/com/minicode/presentation/MarkdownRendererTest.java` | Markdown、宽度和控制字符测试 |
| 新建 | `src/test/java/com/minicode/tui/MiniCodeModelTest.java` | provider、输入、流式、计时和错误状态测试 |

## T1：建立 Gradle Wrapper 与构建定义

**文件：** `settings.gradle.kts`、`build.gradle.kts`、`gradlew`、`gradlew.bat`、`gradle/wrapper/gradle-wrapper.jar`、`gradle/wrapper/gradle-wrapper.properties`

**依赖：** 无

**步骤：**
1. 建立 Gradle 9.4.1 Wrapper，并将 distribution URL 固定为官方 `gradle-9.4.1-bin.zip`。
2. 在 settings 中设置项目名 `minicode`，应用 Foojay resolver convention 1.0.0。
3. 应用 `java`、`application`、Shadow 9.6.1；声明 Java 21 toolchain 和 `com.minicode.MiniCode` 主类。
4. 固定依赖：JLine 3.30.7（`jline-terminal` + `jline-terminal-jni`）、Anthropic Java 2.52.0、OpenAI Java 4.45.0、SnakeYAML 2.5、Mordant Markdown 3.0.2、JUnit 6.0.2。
5. 测试启用 JUnit Platform；Shadow jar 固定为 `build/libs/minicode.jar`，设置 `duplicatesStrategy=INCLUDE` 并 `mergeServiceFiles()`。

**验证：** 运行 `./gradlew.bat --version`，期望 Gradle 9.4.1 启动成功并能发现或下载 Java 21 toolchain；运行 `./gradlew.bat dependencies`，期望依赖解析成功且无动态版本。

## T2：实现配置领域模型

**文件：** `src/main/java/com/minicode/config/ProviderProtocol.java`、`ProviderConfig.java`、`AppConfig.java`、`ConfigException.java`

**依赖：** T1

**步骤：**
1. 实现三个协议枚举值及 YAML 字符串到枚举的严格转换。
2. 实现不可变 `ProviderConfig`，构造时保存 name、protocol、baseUrl、apiKey、model、thinking。
3. 覆盖 `toString()`，只显示非敏感字段并把密钥固定显示为 `[REDACTED]`。
4. `AppConfig` 对 providers 做非空检查和防御性复制。
5. `ConfigException` 仅承载安全的用户可读错误。

**验证：** 运行 `./gradlew.bat compileJava`，期望退出码 0。

## T3：实现 YAML 加载与校验

**文件：** `src/main/java/com/minicode/config/ConfigLoader.java`

**依赖：** T2

**步骤：**
1. 用 SnakeYAML `SafeConstructor` 和受限 `LoaderOptions` 解析根映射，禁止任意类型构造。
2. 严格读取 providers 列表和每个允许字段；拒绝根类型错误、provider 非映射及未知协议。
3. 校验 name、protocol、api_key、model 非空；可选 base_url 为空时保存 null，非空时校验为绝对 HTTP(S) URI。
4. 把文件缺失、读取失败、YAML 格式错误和字段错误统一包装为带字段路径的 `ConfigException`。
5. 所有错误路径不得拼接配置对象、原始 YAML 或 api_key 值。

**验证：** 运行 `./gradlew.bat compileJava`，期望退出码 0。

## T4：补齐配置测试、示例和忽略规则

**文件：** `src/test/java/com/minicode/config/ConfigLoaderTest.java`、`.minicode/config.yaml.example`、`.gitignore`

**依赖：** T3

**步骤：**
1. 测试单/多 provider、三种协议、thinking 布尔值及合法 base_url。
2. 测试文件缺失、破损 YAML、空列表、缺少每个必填字段、非法协议和非法 URI。
3. 断言异常和 `ProviderConfig.toString()` 不含测试密钥。
4. 示例配置包含一个 Anthropic provider 和注释形式的 OpenAI/兼容端点示例，不放真实密钥。
5. 忽略 `.minicode/config.yaml`、`build/`、`.gradle/`、`.idea/` 和常见本地文件。

**验证：** 运行 `./gradlew.bat test --tests '*ConfigLoaderTest'`，期望全部测试通过；运行 `Select-String -Path .gitignore -Pattern '^\.minicode/config\.yaml$'`，期望命中一行。

## T5：实现会话历史

**文件：** `src/main/java/com/minicode/conversation/Role.java`、`ChatMessage.java`、`ConversationHistory.java`、`src/test/java/com/minicode/conversation/ConversationHistoryTest.java`

**依赖：** T1

**步骤：**
1. 定义仅含 USER、ASSISTANT 的 Role 和非空文本 ChatMessage。
2. 实现追加 user/assistant 和按插入顺序返回不可变快照。
3. 测试多轮顺序、快照不可修改、旧快照不受后续追加影响。

**验证：** 运行 `./gradlew.bat test --tests '*ConversationHistoryTest'`，期望全部测试通过。

## T6：实现统一 LLM 契约

**文件：** `src/main/java/com/minicode/llm/ChatRequest.java`、`LlmEvent.java`、`LlmClient.java`

**依赖：** T5

**步骤：**
1. `ChatRequest` 保存非空 system prompt 和不可变消息快照。
2. `LlmEvent` 只定义 TextDelta、Completed、Failed，不暴露 thinking 或工具事件。
3. `LlmClient.stream` 使用 `Consumer<LlmEvent>`，接口继承 `AutoCloseable`。
4. 用构造器约束阻止空 delta 和空错误显示消息。

**验证：** 运行 `./gradlew.bat compileJava`，期望退出码 0。

## T7：实现错误清洗

**文件：** `src/main/java/com/minicode/llm/ErrorSanitizer.java`、`src/test/java/com/minicode/llm/ErrorSanitizerTest.java`

**依赖：** T6

**步骤：**
1. 接收 Throwable 和活动密钥，生成简短的用户可读错误。
2. 保留 HTTP 状态、异常类别和安全消息；移除 Bearer token、`api_key` 字段、活动密钥及多行堆栈内容。
3. 对空消息提供稳定的兜底文本。
4. 测试密钥、Bearer、JSON 错误体、多行异常和空消息。

**验证：** 运行 `./gradlew.bat test --tests '*ErrorSanitizerTest'`，期望全部测试通过且断言输出不含秘密值。

## T8：实现提示词、横幅和样式

**文件：** `src/main/java/com/minicode/presentation/PromptResources.java`、`Styles.java`

**依赖：** T1

**步骤：**
1. 提供固定的纯文本对话 system prompt，不声明工具、MCP、权限或记忆能力。
2. 生成包含 ASCII 猫、`MiniCode`、版本号和规范化当前工作目录的 banner。
3. 集中定义用户、助手、错误、边框、弱化文字和状态栏 ANSI 样式。
4. 样式 API 不接受或输出 API 密钥。

**验证：** 运行 `./gradlew.bat compileJava`，期望退出码 0；运行 `rg -n 'tool|MCP|permission' src/main/java/com/minicode/presentation/PromptResources.java`，期望 system prompt 中无能力声明命中。

## T9：实现安全 Markdown 渲染

**文件：** `src/main/java/com/minicode/presentation/MarkdownRenderer.java`、`src/test/java/com/minicode/presentation/MarkdownRendererTest.java`

**依赖：** T8

**步骤：**
1. 在渲染前移除 ESC 和除换行/制表符外的 C0 控制字符。
2. 用 Mordant Markdown widget 按传入宽度渲染代码块、列表和强调。
3. 对过小或非法宽度设置安全最小值，避免布局异常。
4. 测试 Markdown 结构、宽度约束、Unicode 和控制序列清理。

**验证：** 运行 `./gradlew.bat test --tests '*MarkdownRendererTest'`，期望全部测试通过。

## T10：实现 Anthropic 请求构造

**文件：** `src/main/java/com/minicode/llm/AnthropicLlmClient.java`

**依赖：** T6、T7

**步骤：**
1. 用 `AnthropicOkHttpClient.builder()` 设置 apiKey、可选 baseUrl、`maxRetries(0)`。
2. 把 ChatRequest 的 system prompt 和完整 user/assistant 历史映射为 `MessageCreateParams`。
3. 固定 `maxTokens(8192)`；thinking 开启时设置 budget 1024。
4. 客户端实现幂等 close。

**验证：** 运行 `./gradlew.bat compileJava`，期望当前 SDK 2.52.0 API 下编译通过。

## T11：实现 Anthropic 流式事件过滤

**文件：** `src/main/java/com/minicode/llm/AnthropicLlmClient.java`

**依赖：** T10

**步骤：**
1. 用 try-with-resources 打开 `createStreaming` 返回的流。
2. 只把 text delta 转成 `LlmEvent.TextDelta`；thinking/signature/ping 等事件不向上层发送。
3. 正常 message stop 后发送一次 Completed。
4. 异常时发送一次经 ErrorSanitizer 清洗的 Failed，且不再发送 Completed。

**验证：** 运行 `./gradlew.bat compileJava`，期望退出码 0；运行 `rg -n 'ThinkingDelta|ToolCall' src/main/java/com/minicode/llm`，期望无命中。

## T12：实现 OpenAI 适配器

**文件：** `src/main/java/com/minicode/llm/OpenAiLlmClient.java`

**依赖：** T6、T7

**步骤：**
1. 用 `OpenAIOkHttpClient.builder()` 设置 apiKey、可选 baseUrl、`maxRetries(0)`。
2. 把 system prompt 和全部 user/assistant 历史映射为 Chat Completions 消息，模型使用配置字符串，最大输出 8192。
3. try-with-resources 消费流，遍历所有 choices 的 content delta 并发送 TextDelta。
4. 正常结束发送一次 Completed；异常发送一次清洗后的 Failed；close 幂等。
5. `thinking` 不添加 OpenAI 请求字段。

**验证：** 运行 `./gradlew.bat compileJava`，期望当前 SDK 4.45.0 API 下编译通过。

## T13：实现客户端工厂

**文件：** `src/main/java/com/minicode/llm/LlmClientFactory.java`

**依赖：** T11、T12

**步骤：**
1. ANTHROPIC 创建 AnthropicLlmClient。
2. OPENAI 和 OPENAI_COMPAT 均创建 OpenAiLlmClient；后者必须要求非空 base_url。
3. 工厂异常使用不含密钥的配置错误文本。

**验证：** 运行 `./gradlew.bat compileJava`，期望退出码 0；检查工厂只有两个适配器构造分支。

## T14：实现 TUI 消息与命令契约

**文件：** `src/main/java/com/minicode/tui/tea/Model.java`、`TuiMessage.java`、`Command.java`、`UpdateResult.java`

**依赖：** T1、T6

**步骤：**
1. 按 Plan 定义 Model、UpdateResult 和五类 TuiMessage。
2. Command 仅实现 None、Batch、Tick、RunAsync、PrintLine、Quit。
3. Batch 对空列表归一为 None；Tick 要求非负延迟；RunAsync 只通过事件投递器与主循环通信。

**验证：** 运行 `./gradlew.bat compileJava`，期望退出码 0。

## T15：实现按键与输入缓冲

**文件：** `src/main/java/com/minicode/tui/tea/KeyStroke.java`、`src/main/java/com/minicode/tui/InputBuffer.java`、`src/test/java/com/minicode/tui/MiniCodeModelTest.java`

**依赖：** T14

**步骤：**
1. KeyStroke 表示字符、方向键、Enter、Alt+Enter、Backspace、Ctrl+C 和滚动键。
2. InputBuffer 维护 Unicode 文本和光标，支持插入、退格、左右移动、Alt+Enter 插入换行、提交后清空。
3. 渲染方法按终端宽度折行，并为 `❯` 和占位文字保留空间。

**验证：** 在 `MiniCodeModelTest` 中先加入输入缓冲用例；运行 `./gradlew.bat test --tests '*MiniCodeModelTest'`，期望插入、换行、删除、移动及清空用例通过。

## T16：实现 Program 终端生命周期与按键读取

**文件：** `src/main/java/com/minicode/tui/tea/Program.java`

**依赖：** T14、T15

**步骤：**
1. 用 `TerminalBuilder.system(true)` 创建终端，保存原 Attributes 后进入 raw mode。
2. 注册 WINCH 并向事件队列投递当前宽高；读取字符并把常见 ANSI 序列映射为 KeyStroke。
3. 将 `ESC` 后紧邻的 Enter 映射为 Alt+Enter，将 Ctrl+C 映射为 QuitRequested。
4. 在 finally 中恢复原 Attributes、旧信号处理器、光标和输出刷新；关闭终端资源。

**验证：** 运行 `./gradlew.bat compileJava`，期望退出码 0；终端生命周期的真实行为在依赖完整入口的 T25 中验证。

## T17：实现 Program 命令执行与异步队列

**文件：** `src/main/java/com/minicode/tui/tea/Program.java`

**依赖：** T16

**步骤：**
1. 主循环串行处理输入、WINCH、Tick 和后台 StreamReceived 消息。
2. RunAsync 使用 `Executors.newVirtualThreadPerTaskExecutor()`，后台任务只能调用事件投递器。
3. Tick 使用调度器在指定延迟后投递消息；退出时关闭执行器，不实现流式取消逻辑。
4. 捕获后台未处理异常并转换为安全的可见失败消息或终止当前命令，不让主循环崩溃。

**验证：** 运行 `./gradlew.bat compileJava`，期望退出码 0；运行 `./gradlew.bat test`，期望现有测试无回归；事件线程行为在 T25 的流式场景中验证。

## T18：实现内联重绘与 scrollback

**文件：** `src/main/java/com/minicode/tui/tea/Program.java`

**依赖：** T17

**步骤：**
1. 记录上一帧占用的视觉行数，使用 cursor-up/clear-line 覆写，仅重绘临时 view。
2. PrintLine 先清除临时 view，再输出永久内容到 scrollback，随后重绘。
3. 不发送 clear-screen/home 或 alternate-screen 序列。
4. 宽度变化后重算视觉行数，避免旧字符残留。

**验证：** 运行 `./gradlew.bat compileJava`，期望退出码 0；运行 `rg -n 'clear_screen|\\033\\[H|enter_ca_mode|exit_ca_mode' src/main/java/com/minicode/tui/tea/Program.java`，期望无命中；scrollback 行为在 T25 验证。

## T19：实现展示项与 provider 选择状态

**文件：** `src/main/java/com/minicode/tui/AppState.java`、`ChatEntry.java`、`MiniCodeModel.java`、`src/test/java/com/minicode/tui/MiniCodeModelTest.java`

**依赖：** T13、T14、T8

**步骤：**
1. 定义三种 AppState 和用户/助手/错误 ChatEntry。
2. 单 provider 构造后直接初始化客户端并进入 READY；多 provider 初始为 PROVIDER_SELECT。
3. 选择状态支持上下键和 Enter，界面列出 name/model，选择后状态栏显示活动 provider 与模型。
4. view 渲染 banner、就绪提示、对话区、带边框输入框和底部状态栏，并按当前宽度裁切/折行。

**验证：** 在 `MiniCodeModelTest` 中用伪工厂验证单 provider 直进、多 provider 移动/选择及状态栏；运行 `./gradlew.bat test --tests '*MiniCodeModelTest'`，期望相关用例通过。

## T20：实现 READY 输入和退出行为

**文件：** `src/main/java/com/minicode/tui/MiniCodeModel.java`、`src/test/java/com/minicode/tui/MiniCodeModelTest.java`

**依赖：** T15、T19

**步骤：**
1. READY 状态把字符和编辑键交给 InputBuffer。
2. Alt+Enter 插入换行；Enter 对空白输入不发送，对普通输入提交并清空。
3. 修剪后的完整输入恰好为 `/exit` 时返回 Quit，不建立请求。
4. Ctrl+C 在任何状态返回 Quit；STREAMING 状态忽略 Enter 提交。

**验证：** 运行 `./gradlew.bat test --tests '*MiniCodeModelTest'`，期望多行、空输入、提交清空、`/exit`、Ctrl+C 和流式期拒绝重复提交用例通过。

## T21：实现流式启动与实时计时

**文件：** `src/main/java/com/minicode/tui/MiniCodeModel.java`、`src/test/java/com/minicode/tui/MiniCodeModelTest.java`

**依赖：** T20、T5、T6

**步骤：**
1. 提交时追加 user 历史、记录开始 Instant、清空流缓冲并进入 STREAMING。
2. 创建包含固定 system prompt 和完整历史快照的 ChatRequest，通过 RunAsync 调用活动客户端。
3. 从提交时立即安排 Tick；每次 Tick 更新 elapsed seconds 并继续安排下一次 Tick。
4. 首个 delta 前显示 spinner 与 `Imagining… (Ns)`；收到 delta 后继续显示递增耗时并追加纯文本。

**验证：** 用可控 Clock 和伪 LlmClient 测试 0s/1s/5s、首 delta 前后显示及请求历史；运行 `./gradlew.bat test --tests '*MiniCodeModelTest'`，期望通过。

## T22：实现流完成、Markdown 定型与错误恢复

**文件：** `src/main/java/com/minicode/tui/MiniCodeModel.java`、`src/test/java/com/minicode/tui/MiniCodeModelTest.java`

**依赖：** T21、T9

**步骤：**
1. TextDelta 只追加安全纯文本并实时 view；Completed 时把完整正文加入 assistant 历史。
2. Completed 按当前宽度 Markdown 渲染，通过 PrintLine 固化用户/助手内容和总耗时，然后回 READY。
3. Failed 以错误样式显示安全消息，不追加 assistant，清理本轮缓冲并回 READY。
4. 忽略已经结束轮次的迟到 Tick，确保每轮只有一个终态。
5. 关闭模型时关闭活动 LlmClient。

**验证：** 运行 `./gradlew.bat test --tests '*MiniCodeModelTest'`，期望流式累积、Markdown 定型、历史追加、错误恢复、迟到 Tick 和下一轮可提交用例全部通过。

## T23：实现入口装配

**文件：** `src/main/java/com/minicode/MiniCode.java`

**依赖：** T3、T18、T22

**步骤：**
1. 固定加载 `.minicode/config.yaml`，创建 MiniCodeModel 和 Program 并运行。
2. 配置异常只输出 `MiniCode: <安全消息>` 到标准错误并返回退出码 1，不打印堆栈。
3. 正常 `/exit` 或 Ctrl+C 返回退出码 0。
4. 不读取环境变量或业务命令行参数，不实现远程/非交互模式。

**验证：** 无配置运行 `./gradlew.bat run`，期望仅有一条可读错误且任务非零退出；使用合法示例配置启动，期望进入 TUI。

## T24：完成全量自动化测试与 fat jar

**文件：** `build.gradle.kts`、全部测试文件

**依赖：** T4、T5、T7、T9、T22、T23

**步骤：**
1. 补齐测试之间遗漏的边界断言，确保测试不依赖网络或真实密钥。
2. 运行全量测试并修复所有失败。
3. 构建 Shadow jar，检查 Main-Class 和 SDK service files。
4. 用缺配置场景启动 jar，确认可执行且错误安全。

**验证：** 运行 `./gradlew.bat clean test shadowJar`，期望退出码 0；运行 `jar tf build/libs/minicode.jar`，期望包含 `com/minicode/MiniCode.class`；运行 `java -jar build/libs/minicode.jar`（无配置），期望显示单行配置错误且无堆栈。

## T25：按 Checklist 执行 tmux 端到端联调

**文件：** 无实现文件；记录实际验收证据

**依赖：** T24、已获批准的 `Checklist.md`、用户提供可用测试 provider 配置

**步骤：**
1. 先执行 `wsl -- tmux -V`；若 WSL/tmux 权限或安装缺失，停止并报告环境阻塞，不用普通管道伪造 TTY 验收。
2. 在 tmux 中分别运行 Anthropic、OpenAI、自定义 base_url 和多 provider 场景。
3. 验证多轮上下文、流式正文、thinking 隐藏、计时、Markdown、Alt+Enter、错误恢复、scrollback、窗口缩放、`/exit` 和 Ctrl+C。
4. 对照 Checklist 逐项记录命令、观察结果和失败修复；任何失败修复后重跑受影响条目。

**验证：** 运行批准后的 Checklist 全部条目，期望全部通过；端到端至少包含一次真实模型回复，且终端退出后输入回显正常。

## 执行顺序

```text
T1 ─┬─ T2 → T3 → T4
    ├─ T5 → T6 → T7 ─┬─ T10 → T11 ─┐
    │                 └─ T12 ───────┼→ T13
    ├─ T8 → T9                     │
    └─ T14 → T15 → T16 → T17 → T18│
                                     ↓
T8 + T13 + T14 ─→ T19 → T20 → T21 → T22
T3 + T18 + T22 ─→ T23
T4 + T5 + T7 + T9 + T22 + T23 ─→ T24 → T25
```

可并行关系：T2/T5/T8/T14 可在 T1 后并行；T10 与 T12 可并行；T4、T7、T9 的测试可与 TUI 运行时开发并行。实际执行时，每个任务必须先运行并通过自己的验证命令，才能进入依赖它的任务。
