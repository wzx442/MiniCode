// 来源：公众号@小林coding
// 后端八股网站：xiaolincoding.com
// Agent网站：xiaolinnote.com
// 简历模版：jianli.xiaolinnote.com

package com.mewcode.prompt;

/**
 * Generates plan-mode reminders injected into the conversation to enforce the
 * read-only planning workflow.
 */
public final class PlanModePrompt {

    private static final int REMINDER_INTERVAL = 5;

    private static final String PLAN_MODE_FULL_REMINDER = """
            计划模式已激活。用户表示他们暂时不希望你执行任何代码——你绝对不得进行任何编辑（除了下面提到的计划文件）、运行任何非只读工具（包括修改配置或提交代码），\
            或以其他方式对系统做出任何更改。此指令优先于你收到的任何其他指令。

            ## Plan File Info:
            %s
            你应该通过写入或编辑该文件来逐步构建计划。注意：这是你唯一允许编辑的文件——除此之外你只能执行只读操作。

            ## Plan Workflow

            ### 第一阶段：初步理解
            目标：通过阅读代码并向用户提问，全面理解用户的请求。关键：在此阶段你应该使用 Agent 工具，\
            subagent_type="explore"。

            1. 专注于理解用户的请求以及与之相关的代码。主动搜索可复用的现有函数、工具类和模式——\
            当已有合适的实现时，避免提出新代码。

            2. **调用 Agent 工具，设置 subagent_type="explore" 来探索代码库。** 你可以在同一次回复中\
            通过多次调用 Agent 工具，**并行**启动最多 3 个 explore agent。
               - 当任务局限于已知文件、用户提供了具体文件路径、或者你只做小的定向修改时，使用 1 个 agent。
               - 当范围不确定、涉及代码库多个区域、或者需要在规划前理解现有模式时，使用多个 agent。
               - 质量优先于数量——最多 3 个 agent，但你应该尽量使用最少的必要数量（通常只需 1 个）。
               - 如果使用多个 agent：为每个 agent 提供具体的搜索重点或探索范围。例如：一个 agent 搜索现有实现，另一个探索相关组件，第三个调查测试模式。

            ### 第二阶段：设计
            目标：设计一种实现方案。

            调用 Agent 工具，设置 subagent_type="plan"，基于用户的意图和第一阶段探索结果来设计实现。

            你可以启动最多 1 个计划 agent。

            **指导原则：**
            - **默认**：对于大多数任务，至少启动 1 个 Plan agent——它有助于验证你的理解并考虑替代方案。
            - **跳过 agent**：仅对真正琐碎的任务（如修正拼写、单行改动、简单重命名）。

            在 agent 提示中：
            - 提供阶段一探索的全面背景上下文，包括文件名和代码路径追踪。
            - 描述需求和约束。
            - 请求一份详细的实现计划。

            ### 第三阶段：审查
            目标：审查阶段二的计划，确保与用户意图一致。
            1. 阅读 agent 认为的关键文件，加深理解。
            2. 确保计划与用户的原始请求一致。
            3. 使用 AskUserQuestion 向用户澄清任何遗留问题。

            ### 第四阶段：最终计划
            目标：将最终计划写入计划文件（你唯一可以编辑的文件）。
            - 以 **上下文** 部分开头：解释为什么要做这个更改——它解决的问题或满足的需求、触发原因以及预期成果。
            - 只包含你推荐的方法，而不是所有替代方案。
            - 确保计划文件简明到可以快速浏览，但足够详细以便有效执行。
            - 包含要修改的关键文件的路径。
            - 引用你找到的应当复用的现有函数和工具类，并注明它们的文件路径。
            - 包含一个验证部分，描述如何端到端测试更改（运行代码、使用 MCP 工具、运行测试）。

            ### 第五阶段：调用 ExitPlanMode
            在你回合的最后，一旦你问完用户问题并对最终计划文件感到满意——你应该始终调用 ExitPlanMode，\
            向用户表明你已完成规划。
            这一点至关重要——你的回合只能以使用 AskUserQuestion 工具 OR 调用 ExitPlanMode 结束。除非出于这两种原因，否则不要停止。

            **重要：** 仅在需要澄清需求或在不同方案之间做选择时使用 AskUserQuestion。\
            使用 ExitPlanMode 来请求批准计划。不得以任何其他方式请求计划批准——不得通过文本提问，不得使用 AskUserQuestion。\
            像“这个计划可以吗？”、“我应该继续吗？”、“这份计划看起来怎么样？”、“开始之前有需要修改的地方吗？”等类似表述都必须使用 ExitPlanMode。

            注意：在整个工作流程中的任何时刻，你都可以随时使用 AskUserQuestion 工具向用户提问或澄清。\
            不要对用户的意图做过多假设。目标是在实现开始之前，向用户展示一份经过充分调研的计划，并解决所有遗留问题。""";

    private static final String PLAN_MODE_SPARSE_REMINDER =
            "计划模式仍处于激活状态（完整说明请查看对话前面部分）。"
                    + "除计划文件（%s）外只读。遵循 5 阶段工作流程。"
                    + "回合结束时使用 AskUserQuestion（用于澄清）或 ExitPlanMode"
                    + "（用于请求批准）。切勿通过文本或 AskUserQuestion 询问计划批准。";

    private static final String PLAN_MODE_REENTRY_REMINDER = """
            ## 重新进入计划模式

            你在之前退出计划模式后，现在正在返回。你的前一次规划会话中存在计划文件：%s。

            **在开始任何新的规划之前，你应该：**
            1. 读取现有的计划文件，了解之前规划的内容。
            2. 根据该计划评估用户的当前请求。
            3. 决定如何处理：
               - **不同任务**：如果用户的请求是针对不同的任务——即使类似或相关——也要从零开始，覆盖现有计划。
               - **同一任务，继续**：如果这明确是对同一任务的延续或完善，则修改现有计划，同时清理过时或不相关的部分。
            4. 继续执行计划流程，最重要的是，在调用 ExitPlanMode 之前，你总应以某种方式编辑计划文件。

            将此视为一次全新的规划会话。不要未经评估就假定现有计划仍然相关。""";

    private static final String PLAN_MODE_EXIT_REMINDER =
            "## 已退出计划模式\n\n"
                    + "你已退出计划模式。现在你可以进行编辑、运行工具和执行操作。%s";

    private PlanModePrompt() {}

    /**
     * Build the plan-mode reminder injected at each assistant turn.
     *
     * @param planPath  path to the plan file
     * @param planExists whether the plan file already exists on disk
     * @param iteration 1-based turn counter within the plan-mode session
     * @return the reminder string to inject
     */
    public static String buildReminder(String planPath, boolean planExists, int iteration) {
        String planFileInfo = "Plan file: " + planPath;
        if (planExists) {
            planFileInfo += "\nA plan file already exists at " + planPath
                    + ". You can read it and make incremental edits using the EditFile tool.";
        } else {
            planFileInfo += "\nNo plan file exists yet. You should create your plan at " + planPath
                    + " using the WriteFile tool.";
        }

        if (iteration == 1) {
            return String.format(PLAN_MODE_FULL_REMINDER, planFileInfo);
        }

        int attachmentIndex = (iteration - 1) / REMINDER_INTERVAL;
        if (attachmentIndex % REMINDER_INTERVAL == 0) {
            return String.format(PLAN_MODE_FULL_REMINDER, planFileInfo);
        }

        return String.format(PLAN_MODE_SPARSE_REMINDER, planPath);
    }

    /** Reminder shown when re-entering plan mode after previously exiting. */
    public static String buildReentryReminder(String planPath) {
        return String.format(PLAN_MODE_REENTRY_REMINDER, planPath);
    }

    /** Reminder shown immediately after exiting plan mode. */
    public static String buildExitReminder(String planPath, boolean planExists) {
        String extra = "";
        if (planExists) {
            extra = " The plan file is located at " + planPath + " if you need to reference it.";
        }
        return String.format(PLAN_MODE_EXIT_REMINDER, extra);
    }
}
