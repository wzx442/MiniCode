# 多协议 LLM 终端对话客户端 Checklist

> 每项必须通过运行命令或观察实际终端行为验证。真实端到端测试使用专用测试密钥，任何证据均不得记录密钥值。

## 实现完整性

- [ ] 合法单 provider YAML 能被加载并直接进入 READY 对话界面。（验证：以仅含一个 provider 的 `.minicode/config.yaml` 启动 fat jar，期望不出现选择列表并显示输入框；AC1/F1/F2）
- [ ] 合法多 provider YAML 能被加载并进入选择界面。（验证：配置两个 provider 后启动，期望出现两项 name/model；AC2/F1/F2）
- [ ] 文件缺失、破损 YAML、空 providers、缺少 name/protocol/api_key/model、非法 protocol、非法 base_url 均显示字段明确的单条错误并非零退出。（验证：运行 `./gradlew.bat test --tests '*ConfigLoaderTest'`，并各抽取一个缺文件与缺密钥场景启动 jar；期望无堆栈；AC1/N4）
- [ ] provider 选择支持上/下方向键和 Enter，选中后状态栏左侧为 provider 名、右侧为模型名。（验证：tmux 中选择第二项并抓取 pane，期望状态栏与第二项一致；AC2/F2）
- [ ] Anthropic 和 OpenAI 均通过统一 `LlmClient` 产生 TextDelta/Completed/Failed，OpenAI 兼容协议复用同一适配器并覆盖 base_url。（验证：运行 `./gradlew.bat compileJava`，再分别执行三个真实协议场景；期望上层界面行为一致；AC3/F3/N3）
- [ ] 请求包含固定 system prompt 和当前完整 user/assistant 历史。（验证：`MiniCodeModelTest` 断言伪客户端收到 system prompt 和多轮消息快照；真实两轮追问能引用首轮信息；AC4/AC6/F4/F6）
- [ ] Anthropic `thinking: true` 使用 1024 budget，最大输出 8192；thinking/signature 增量不进入界面，只显示正文。（验证：编译时确认 SDK 参数可用；真实 thinking 模型回复期间抓取 pane，期望没有思考正文；AC4/AC5/F4/F5）
- [ ] OpenAI 请求最大输出 8192，`thinking` 不产生额外 OpenAI 请求字段。（验证：检查构造路径并运行 OpenAI 真实场景，期望请求成功；F3/F4）
- [ ] 文本增量到达时逐步追加纯文本，流结束后才把完整助手正文加入历史。（验证：伪客户端分三次投递 delta，逐步调用 update/view；期望中间帧依次增长且 Completed 后历史增加一条 assistant；AC5/F5/F6/F8）
- [ ] 回复完成后代码块、列表和强调按当前终端宽度渲染为 Markdown。（验证：运行 `./gradlew.bat test --tests '*MarkdownRendererTest'`，并在 tmux 请求含三类结构的回复；期望完成帧样式正确；AC8/F8/N6）
- [ ] Alt+Enter 插入换行、Enter 提交并清空；STREAMING 状态下 Enter 不产生第二个请求。（验证：`MiniCodeModelTest` 检查状态和请求次数；tmux 发送 `ESC`+Enter 后输入第二行并提交，期望模型收到两行；AC9/F9）
- [ ] `/exit` 在 READY 状态退出，Ctrl+C 在 READY 和 STREAMING 状态均退出。（验证：三个 tmux 会话分别执行 `/exit`、空闲 Ctrl+C、生成中 Ctrl+C；期望进程退出且 shell 可继续使用；AC10/F10/N7）
- [ ] 鉴权、限流、网络和模型不存在错误以错误样式显示，不含堆栈，随后恢复 READY。（验证：伪客户端分别投递四类 Failed；真实错误密钥或错误模型触发一次失败；期望可再次提交；AC11/F11）
- [ ] 提交后立即出现 spinner 和 `Imagining… (0s)`，秒数持续递增，首个 delta 前后都不停止，Completed/Failed 后固化总耗时。（验证：可控 Clock 单测 0s/1s/5s；tmux 观察一次慢回复；AC12/F12/N2）
- [ ] 启动画面包含 ASCII 猫、MiniCode 名称、版本、当前工作目录、就绪提示、对话区、带 `❯` 和占位文字的边框输入框、provider/model 状态栏。（验证：80×24 tmux pane 截图或 capture-pane；逐项核对；AC7/F7）

## 集成与架构

- [ ] TUI 状态只在主事件循环线程修改，SDK 流在虚拟线程运行并通过线程安全队列投递。（验证：流式状态测试记录 update 线程，期望单一线程；长回复期间 Tick 和窗口事件持续被处理；AC13/N1）
- [ ] 一次流恰好以 Completed 或 Failed 之一结束，异常路径不追加 assistant 消息且能开始下一轮。（验证：`MiniCodeModelTest` 分别模拟成功、失败及迟到 Tick，检查历史和状态；F6/F11）
- [ ] 失败后保留先前完整上下文，下一轮请求仍包含此前成功轮次。（验证：伪客户端先成功、再失败、再成功，检查第三次请求历史；F6/F11）
- [ ] 完成内容通过 PrintLine 进入 scrollback，临时 view 不重复历史，不使用 clear-screen/home/alternate-screen。（验证：tmux 中先输出标记再启动并完成多轮，capture-pane -S 查看标记和每条回复各出现一次；N1/N7）
- [ ] 调整终端到 120×40、80×24、50×16 后，输入框、状态栏、流式文本和 Markdown 均重新排版，无越界或残留字符。（验证：tmux `resize-window` 后逐尺寸抓取 pane；N6）
- [ ] 模型返回 ESC/C0 控制字符时不会移动光标、清屏或改变终端模式。（验证：`MarkdownRendererTest` 输入含 ANSI 注入文本，期望危险序列被移除且可打印内容保留；N5/N7）
- [ ] API 密钥不会出现在对象字符串、异常、对话区、标准输出、标准错误或测试报告中。（验证：运行 `./gradlew.bat test`；用唯一假密钥触发配置和请求错误后运行 `rg -F '<唯一假密钥>' build/`，期望无命中；N5）
- [ ] SDK 自动重试被禁用，客户端和每个流响应均会关闭。（验证：检查两个客户端构造均设置 `maxRetries(0)`；单元/集成退出后无遗留 MiniCode Java 进程；符合范围边界）
- [ ] 程序不实现工具调用、MCP、权限、持久化、额外 slash 命令、运行时切换、自动重试、token/费用展示或多模态输入。（验证：检查 TUI 无相应入口；运行 `rg -n 'ToolCall|MCP|PlanApproval|AskUser|--remote|token cost' src`，期望无实现命中；符合“不做的事”）

## 编译与测试

- [ ] Gradle Wrapper 固定为 9.4.1，Java 编译/测试/运行使用 Java 21 toolchain。（验证：运行 `./gradlew.bat --version` 和 `./gradlew.bat javaToolchains`，期望版本与 toolchain 匹配。）
- [ ] 所有依赖为固定版本且可解析。（验证：运行 `./gradlew.bat dependencies`，期望退出码 0；检查构建文件无 `+`、`latest` 或版本区间。）
- [ ] 全部自动化测试通过。（验证：运行 `./gradlew.bat clean test`，期望退出码 0 且无失败/跳过的需求测试。）
- [ ] fat jar 构建成功并包含入口与合并后的 SDK service files。（验证：运行 `./gradlew.bat shadowJar` 和 `jar tf build/libs/minicode.jar`，期望退出码 0、包含 `com/minicode/MiniCode.class` 和 `META-INF/services/`。）
- [ ] fat jar 可直接启动；缺配置时安全失败。（验证：在没有 `.minicode/config.yaml` 的临时工作目录运行 `java -jar <绝对路径>/build/libs/minicode.jar`，期望非零退出、单条可读错误、无堆栈。）
- [ ] 项目没有已配置的 lint 任务时不虚构 lint 结果。（验证：运行 `./gradlew.bat tasks --all`；若存在 lint/checkstyle 任务则必须运行并通过，否则记录“不适用”。）

## 端到端场景

- [ ] 场景 1——Anthropic thinking 多轮：单 Anthropic provider、`thinking: true` 启动 → 发送“记住代号为青猫，并用 Markdown 列表回答” → 观察流式与计时 → 追问代号 → 正确回答“青猫” → `/exit`；期望 thinking 不显示、Markdown 定型、多轮上下文正确、退出后 shell 正常。（覆盖 AC1、AC4–AC10、AC12、AC13）
- [ ] 场景 2——OpenAI 流式：单 OpenAI provider 启动 → 请求包含代码块、列表和强调的长回复 → 生成期间调整窗口并尝试再次 Enter → 完成后 Ctrl+C；期望增量实时、重复提交被拒、Markdown 自适应、终端恢复。（覆盖 AC3、AC5、AC8–AC10、AC12、AC13）
- [ ] 场景 3——兼容端点与多 provider：配置至少两个 provider，其中一个为 openai-compat + base_url → 方向键选中兼容端点 → 完成一轮对话；期望状态栏 name/model 正确且兼容端点正常收发。（覆盖 AC2、AC3、AC7）
- [ ] 场景 4——错误恢复：用错误密钥或不存在模型启动 → 提交后出现可区分错误且程序保持 READY → 使用有效测试配置重启并正常完成一轮；同时用伪客户端自动化覆盖限流和网络中断。（覆盖 AC11、N4、N5）
- [ ] 场景 5——多行与 scrollback：启动前在 tmux pane 输出唯一标记 → Alt+Enter 输入两行并提交长回复 → 完成三轮 → 向上滚动/capture-pane；期望标记仍存在、两行请求保持换行、所有消息各出现一次且无重绘残影。（覆盖 AC9、AC13、N1、N6、N7）
- [ ] 场景 6——重启无历史：完成一轮包含唯一代号的对话并退出 → 重新启动后询问该代号；期望界面没有旧消息，模型无法从会话历史得知代号。（覆盖 AC6/F6）

## 2026-08-17 验收记录

- 自动化：`gradlew.bat --no-daemon clean test shadowJar tasks --all` 通过，共 20 项测试，无失败或跳过；项目未配置 lint/checkstyle 任务。
- 可执行包：`build/libs/minicode.jar` 包含入口类、Main-Class 和 7 个 service 条目；Java 21 下缺配置退出码为 1，仅输出一行安全错误。
- 静态约束：禁用功能与 clear-screen/alternate-screen 模式均无实现命中；唯一测试密钥未进入 `build/`。
- tmux 3.4 + 本地 OpenAI 兼容 SSE 端点：已验证多 provider 选择、状态栏、多行输入、流式计时、Markdown 定型、两轮历史、重复提交抑制、模拟 401 后恢复、50×16/120×40 重排、`/exit`、READY/STREAMING Ctrl+C 和退出后 shell 回显。
- 待验收：工作区尚无 `.minicode/config.yaml`，因此依赖用户测试配置的真实 Anthropic thinking、真实 OpenAI、真实兼容端点及真实错误密钥场景尚未执行；本地 mock 结果不冒充真实云端模型回复。
