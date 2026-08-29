// 来源：公众号@小林coding
// 后端八股网站：xiaolincoding.com
// Agent网站：xiaolinnote.com
// 简历模版：jianli.xiaolinnote.com

package com.mewcode.compact;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;
import com.mewcode.conversation.ThinkingBlock;
import com.mewcode.conversation.ToolResultBlock;
import com.mewcode.conversation.ToolUseBlock;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.StreamEvent;
import com.mewcode.session.SessionManager;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;

/**
 * Two-layer context compaction: Layer 1 offloads and snips locally,
 * Layer 2 triggers a full LLM summary when used tokens approach the context window limit.
 */
public final class ContextCompactor {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    // AUTOCOMPACT_THRESHOLD 是旧的比率门限（仅保留作参考）。
    // 现在的实时决策使用下方的绝对令牌公式，与 Claude Code 的 autoCompact.ts 相同：当已使用令牌数 ≥ 有效窗口 − 余量时触发。
    private static final double AUTOCOMPACT_THRESHOLD = 0.80;

    // SUMMARY_OUTPUT_RESERVE 为摘要响应本身预留了空间，因此有效窗口为 contextWindow − min(model maxOutput, SUMMARY_OUTPUT_RESERVE)。
    private static final int SUMMARY_OUTPUT_RESERVE = 20_000;
    // AUTO_COMPACT_SAFETY_MARGIN 将软性自动压缩触发线设置在有效窗口下方。
    private static final int AUTO_COMPACT_SAFETY_MARGIN = 13_000;
    // MANUAL_COMPACT_SAFETY_MARGIN 用于设置硬块线：一旦已使用的令牌跨越该线
    // 当有效窗口为 MANUAL_COMPACT_SAFETY_MARGIN 时，我们强制执行压缩操作，而非依赖软触发。
    private static final int MANUAL_COMPACT_SAFETY_MARGIN = 3_000;

    private static final int SINGLE_RESULT_LIMIT = 50_000;
    private static final int MESSAGE_AGGREGATE_LIMIT = 200_000;
    private static final int MAX_CONSECUTIVE_FAILURES = 3;

    // PTL 重试：摘要请求本身超出上下文窗口时，按 API 轮次丢弃最老的消息组重试
    private static final int MAX_PTL_RETRIES = 3;
    private static final String PTL_RETRY_MARKER = "[earlier conversation truncated for compaction retry]";

    // ── messagesToKeep 窗口（与 Claude Code compact.ts 对齐）───
    // 第二层压缩不再将整个对话压缩为单一摘要，而是保留最近的完整尾部内容，并仅对较早的前缀进行总结。
    // KEEP_RECENT_TOKENS 是我们尝试保留的最低阈值，上限为 KEEP_MAX_TOKENS；
    // MIN_KEEP_MESSAGES 确保即使对话极短，也能至少保留几轮原始内容。
    private static final int KEEP_RECENT_TOKENS = 10_000;
    private static final int MIN_KEEP_MESSAGES = 5;
    private static final int KEEP_MAX_TOKENS = 40_000;

    private static final String SPILL_SUBDIR = ".mewcode/tool_results";

    /** 适用于在第二层摘要后附加的附件块的恢复限制。*/
    public static final int RECOVERY_FILE_LIMIT = 5;
    public static final int RECOVERY_TOKENS_PER_FILE = 5_000;
    public static final int RECOVERY_SKILLS_BUDGET = 25_000;
    public static final int RECOVERY_TOKENS_PER_SKILL = 5_000;
    private static final double RECOVERY_CHARS_PER_TOKEN = 3.5;
    private static final DateTimeFormatter RECOVERY_TS = DateTimeFormatter
            .ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'").withZone(ZoneOffset.UTC);

    private static final String SUMMARY_SYSTEM_PROMPT = """
            你的任务是详细总结到目前为止的对话内容，特别注意用户的明确请求以及你之前的行动。
            该摘要应全面涵盖技术细节、代码模式和架构决策，这些内容对于持续开发工作至关重要，同时又不会丢失上下文。

            在提供最终总结之前，请将分析内容用 <analysis> 标签包裹起来，以组织思路并确保涵盖所有必要要点。在分析过程中：

            1. 按时间顺序分析每条消息和对话的各个部分。对每个部分，要全面识别：
               - 用户的明确请求和意图
               - 你处理用户请求的方式
               - 关键决策、技术概念和代码模式
               - 具体细节如下：
                 - 文件名
                 - 完整代码片段
                 - 函数签名
                 - 文件修改内容
               - 你遇到的错误以及您如何解决它们
               - 特别关注你收到的具体用户反馈，尤其是当用户告诉你需要以不同方式处理时。
            2. 仔细核对技术准确性与完整性，全面涵盖每个必要要素。

            在完成分析后，请将最终摘要用 <summary> 标签包裹输出。摘要应包含以下部分：

            1. 主要请求与意图：详细记录用户的所有明确请求和意图
            2. 关键技术概念：列出所讨论的所有重要技术概念、技术和框架。
            3. 文件和代码部分：列出被检查、修改或创建的具体文件和代码段。特别关注最近的变更记录，必要时附上完整的代码片段，并简要说明该文件读取或编辑的重要性。
            4. 错误与修复：列出你遇到的所有错误以及你是如何解决的。特别关注你收到的具体用户反馈，尤其是当用户建议你采取不同的做法时。
            5. 问题解决：记录已解决的问题以及正在进行的故障排除工作。
            6. 所有用户消息：列出所有非工具结果的用户消息。这些信息对于理解用户的反馈和调整意图至关重要。
            7. 待办事项：列出你被明确要求处理的任何未完成任务。
            8. 当前工作：详细描述在本次摘要请求之前正在处理的具体内容，特别关注用户和助手的最新消息。如适用，请包含文件名和代码片段。
            9. 可选下一步：列出你接下来将采取的、与最近工作相关的下一步行动。重要提示：请确保该步骤与用户最近明确提出的要求完全一致。如果存在下一步，需包含最近对话中的直接引述，明确说明你正在处理的任务以及当前进度。
            
            输出结构：

            <analysis>
            [Your thought process]
            </analysis>

            <summary>
            1. 主要请求和意图：
               [Detailed description]

            2. 关键技术概念：
               - [Concept 1]

            3. 文件和代码部分：
               - [File and code snippet]

            4. 错误与修复：
               - [Error and fix]

            5. 问题解决：
               [Description]

            6. 所有用户消息：
               - [User message 1]

            7. 待办事项：
               - [Task 1]

            8. 当前工作：
               [Precise description]

            9. 可选下一步：
               [Next step if applicable]
            </summary>""";

    private ContextCompactor() {}

    // ── Circuit Breaker ────────────────────────────────────────────────

    public static class AutoCompactTrackingState {
        private int consecutiveFailures;

        public boolean isTripped() {
            return consecutiveFailures >= MAX_CONSECUTIVE_FAILURES;
        }

        public void recordFailure() {
            consecutiveFailures++;
        }

        public void reset() {
            consecutiveFailures = 0;
        }
    }

    // ── Public API ──────────────────────────────────────────────────────

    /**
     * 返回二层应触发的绝对已使用令牌行。
     * effectiveWindow = contextWindow − min(maxOutput, SUMMARY_OUTPUT_RESERVE)；
     * 阈值等于 effectiveWindow 减去安全裕量（硬阻塞行的手动裕量，软触发的自动裕量）。
     */
    private static int computeCompactThreshold(int contextWindow, int maxOutput, boolean manual) {
        int reserve = SUMMARY_OUTPUT_RESERVE;
        if (maxOutput > 0 && maxOutput < reserve) {
            reserve = maxOutput;
        }
        int effectiveWindow = contextWindow - reserve;
        int margin = manual ? MANUAL_COMPACT_SAFETY_MARGIN : AUTO_COMPACT_SAFETY_MARGIN;
        return effectiveWindow - margin;
    }

    /**
     * 第一层始终运行（脱载 + 剪裁）。
     * 当令牌达到自动压缩阈值（有效窗口 − 自动边距）时，第二层触发；
     * 一旦它们越过硬阻塞线（有效窗口 − 手动边距），
     * 就会强制执行压缩操作。参见 {@link #computeCompactThreshold}。
     */
    public static String manage(ConversationManager conv, LlmClient client,
                                int contextWindow, int maxOutput, String workDir,
                                AutoCompactTrackingState tracking,
                                RecoveryState recovery,
                                List<Map<String, Object>> toolSchemas) {
        return manage(conv, client, contextWindow, maxOutput, workDir, null, tracking,
                recovery, toolSchemas, null, null);
    }

    public static String manage(ConversationManager conv, LlmClient client,
                                int contextWindow, int maxOutput, String workDir,
                                AutoCompactTrackingState tracking,
                                RecoveryState recovery,
                                List<Map<String, Object>> toolSchemas,
                                UsageAnchor anchor) {
        return manage(conv, client, contextWindow, maxOutput, workDir, null, tracking,
                recovery, toolSchemas, anchor, null);
    }

    /**
     * 第一层 + 第二层管理。 {@code workDir} 和 {@code sessionId} 用于定位磁盘上的会话日志；
     * 当两者均非空时，第二层压缩还会追加一条 {@code compact_boundary} 记录（摘要 + 保留的尾部数据），以便后续恢复时能够重建压缩后的状态。
     * 对于子代理和一次性调用者，这些值为 null/空白，此时不会写入边界记录。
     */
    public static String manage(ConversationManager conv, LlmClient client,
                                int contextWindow, int maxOutput, String workDir, String sessionId,
                                AutoCompactTrackingState tracking,
                                RecoveryState recovery,
                                List<Map<String, Object>> toolSchemas,
                                UsageAnchor anchor) {
        return manage(conv, client, contextWindow, maxOutput, workDir, sessionId, tracking,
                recovery, toolSchemas, anchor, null);
    }

    /**
     * Layer 1 + Layer 2 management. {@code budgetMessages} 是经过 ToolResultBudget
     * 裁剪后的消息列表，用于更精确的 token 估算（budget 裁剪后的体积更小，能更
     * 准确判断是否需要触发 compact）。当 {@code budgetMessages} 为 null 时回退到
     * {@code conv.getMessages()}。
     */
    public static String manage(ConversationManager conv, LlmClient client,
                                int contextWindow, int maxOutput, String workDir, String sessionId,
                                AutoCompactTrackingState tracking,
                                RecoveryState recovery,
                                List<Map<String, Object>> toolSchemas,
                                UsageAnchor anchor,
                                List<Message> budgetMessages) {
        // Layer 1（工具结果裁剪）已由 ToolResultBudget.apply() 在 Agent 主循环中单独处理，
        // manage() 只负责 Layer 2（上下文压缩），避免与 ToolResultBudget 重复裁剪。
        // 当 budgetMessages 非空时，使用 budget 裁剪后的消息进行 token 估算
        List<Message> messagesForEstimate = (budgetMessages != null && !budgetMessages.isEmpty())
                ? budgetMessages : conv.getMessages();
        int tokens = currentTokens(messagesForEstimate, anchor);
        // 软触发：已用 token >= effectiveWindow − 自动安全边距
        if (tokens < computeCompactThreshold(contextWindow, maxOutput, false)) {
            return "";
        }

        // 硬触发：已用 token 逼近上下文窗口极限，强制压缩
        if (tokens >= computeCompactThreshold(contextWindow, maxOutput, true)) {
            return forceCompact(conv, client, contextWindow, workDir, sessionId, recovery, toolSchemas, budgetMessages);
        }

        if (tracking == null || !tracking.isTripped()) {
            try {
                String l2 = autoCompact(conv, client, contextWindow, workDir, sessionId, recovery, toolSchemas, budgetMessages);
                if (tracking != null) tracking.reset();
                return l2;
            } catch (Exception e) {
                if (tracking != null) tracking.recordFailure();
            }
        }
        return "";
    }

    /** Force a full auto-compact regardless of current token usage (no session boundary). */
    public static String forceCompact(ConversationManager conv, LlmClient client, int contextWindow,
                                      RecoveryState recovery, List<Map<String, Object>> toolSchemas) {
        return autoCompact(conv, client, contextWindow, null, null, recovery, toolSchemas, null);
    }

    /**
     * Force a full auto-compact, writing a compact_boundary into the session log
     * when {@code workDir}/{@code sessionId} are provided.
     */
    public static String forceCompact(ConversationManager conv, LlmClient client, int contextWindow,
                                      String workDir, String sessionId,
                                      RecoveryState recovery, List<Map<String, Object>> toolSchemas) {
        return autoCompact(conv, client, contextWindow, workDir, sessionId, recovery, toolSchemas, null);
    }

    /**
     * Force a full auto-compact with budget-reduced messages for token estimation.
     */
    public static String forceCompact(ConversationManager conv, LlmClient client, int contextWindow,
                                      String workDir, String sessionId,
                                      RecoveryState recovery, List<Map<String, Object>> toolSchemas,
                                      List<Message> budgetMessages) {
        return autoCompact(conv, client, contextWindow, workDir, sessionId, recovery, toolSchemas, budgetMessages);
    }

    /**
     * 实际API使用锚点，用于上下文窗口计费。在
     * 每次流结束时捕获：{@code baselineTokens} = 输入 + 缓存读取 + 缓存创建 + 提供程序报告的输出，以及 {@code anchorCount} = 在测量该使用情况时对话消息的数量。
     * 一切在基准线基础上，anchorCount 会逐步估算，因此当缓存命中（即实际输入远低于原始字符估计值）时，不会进一步增加压缩决策的权重。
     */
    public record UsageAnchor(int baselineTokens, int anchorCount) {}

    /**
     * 当前用于压缩决策的已使用令牌估计值。*
     * <p>使用真实用例的 {@code anchor}：{@code baselineTokens}，并仅对锚点之后（索引 >= anchorCount）添加的消息进行字符估计。
     * 如果没有锚点（冷启动，即在任何流报告使用之前），则会回退到估算所有消息，保持与旧行为一致，因此第一轮仍然有效。
     */
    public static int currentTokens(List<Message> messages, UsageAnchor anchor) {
        if (anchor == null || anchor.anchorCount() < 0
                || anchor.anchorCount() > messages.size()) {
            return estimateTokens(messages);
        }
        List<Message> appended = messages.subList(anchor.anchorCount(), messages.size());
        return anchor.baselineTokens() + estimateTokens(appended);
    }

    /** 使用简单的启发式方法估算消息列表的令牌数量。 */
    public static int estimateTokens(List<Message> messages) {
        int total = 0;
        for (Message m : messages) {
            total += (int) (safeLength(m.getContent()) / 3.5) + 4;

            if (m.getToolUses() != null) {
                for (ToolUseBlock tu : m.getToolUses()) {
                    String argsJson;
                    try {
                        argsJson = MAPPER.writeValueAsString(tu.arguments());
                    } catch (JsonProcessingException e) {
                        argsJson = "{}";
                    }
                    total += 50 + (int) (argsJson.length() / 3.5);
                }
            }

            if (m.getToolResults() != null) {
                for (ToolResultBlock tr : m.getToolResults()) {
                    total += (int) (safeLength(tr.content()) / 3.5) + 10;
                }
            }

            if (m.getThinkingBlocks() != null) {
                for (ThinkingBlock tb : m.getThinkingBlocks()) {
                    total += (int) (safeLength(tb.thinking()) / 3.5);
                }
            }
        }
        return total;
    }

    // ── Layer 1: Offload & Snip ────────────────────────────────────────

    static String offloadAndSnip(ConversationManager conv, String workDir) {
        List<Message> messages = conv.getMessagesMutable();
        if (messages.isEmpty()) return "";

        String spillDir = workDir != null
                ? Path.of(workDir, SPILL_SUBDIR).toString()
                : null;
        int spillCount = 0;
        int savedChars = 0;
        boolean changed = false;

        for (int i = 0; i < messages.size(); i++) {
            Message msg = messages.get(i);
            if (msg.getToolResults() == null) continue;

            List<ToolResultBlock> results = new ArrayList<>(msg.getToolResults());
            boolean msgChanged = false;

            // Per-result spill: single result above SINGLE_RESULT_LIMIT
            for (int j = 0; j < results.size(); j++) {
                ToolResultBlock tr = results.get(j);
                if (alreadyProcessed(tr.content()) || safeLength(tr.content()) <= SINGLE_RESULT_LIMIT) {
                    continue;
                }
                if (spillDir == null) continue;
                Path path = writeSpill(spillDir, tr.toolUseId(), tr.content());
                if (path == null) continue;

                savedChars += tr.content().length();
                results.set(j, new ToolResultBlock(
                        tr.toolUseId(),
                        String.format("[Result of %d chars saved to %s]",
                                tr.content().length(), path),
                        tr.isError()));
                spillCount++;
                msgChanged = true;
            }

            // Per-message aggregate spill
            int agg = 0;
            for (ToolResultBlock tr : results) {
                agg += safeLength(tr.content());
            }
            if (agg > MESSAGE_AGGREGATE_LIMIT && spillDir != null) {
                for (int j = 0; j < results.size(); j++) {
                    ToolResultBlock tr = results.get(j);
                    if (alreadyProcessed(tr.content()) || safeLength(tr.content()) <= 200) {
                        continue;
                    }
                    Path path = writeSpill(spillDir, tr.toolUseId(), tr.content());
                    if (path == null) continue;

                    savedChars += tr.content().length();
                    results.set(j, new ToolResultBlock(
                            tr.toolUseId(),
                            String.format("[Result of %d chars saved to %s]",
                                    tr.content().length(), path),
                            tr.isError()));
                    spillCount++;
                    msgChanged = true;
                }
            }

            if (msgChanged) {
                msg.setToolResults(results);
                changed = true;
            }
        }

        if (!changed) return "";
        rebuildConversation(conv, messages);

        if (spillCount == 0) return "";
        return String.format("spilled %d tool result(s) to disk (~%d chars freed)", spillCount, savedChars);
    }

    // ── Layer 2: Auto-compact ──────────────────────────────────────────

    /**
     * 选择“keep”尾部开始的索引位置，以反映 Claude Code 的 ToKeep 选项。
     *
     * <p>从末尾向后遍历，逐个累加每条消息的预估令牌数。
     * 当当前索引处的数据达到任一阈值（保持最近的令牌数或最少保留的消息数）时，我们停止并保留当前索引的所有内容——以先到为准。
     * 同时，累积器也有上限：如果添加一条消息会导致保留尾部超过最大令牌数，则在超出前就停止。
     *
     * <p>配对保护：携带 tool_result 块的 {@code user} 消息，
     * 绝不能在没有其来源 {@code assistant} 的 tool_use 消息的情况下保留。
     * 如果选择的边界落在此类消息上，我们将再回退一步（以包含发出 tool_use 的助手回合），
     * 因此我们永远不会保留 tool_use ↔ tool_result 对象中被遗弃的一半。
     *
     * @return 保留窗口的起始索引，如果所有内容都适合在保留窗口内（无需总结），则返回0。
     */
    static int computeKeepStartIndex(List<Message> messages) {
        int n = messages.size();
        if (n == 0) return 0;

        int accumulated = 0;
        int kept = 0;
        int keepStart = n; // exclusive walk: keepStart is the first kept index
        for (int i = n - 1; i >= 0; i--) {
            int msgTokens = estimateTokens(List.of(messages.get(i)));
            // Cap: if this message would push the kept tail past the ceiling,
            // stop now and leave it in the summarized prefix.
            if (accumulated + msgTokens > KEEP_MAX_TOKENS && kept > 0) {
                break;
            }
            accumulated += msgTokens;
            kept++;
            keepStart = i;
            // Floor: satisfied as soon as EITHER threshold is reached.
            if (accumulated >= KEEP_RECENT_TOKENS || kept >= MIN_KEEP_MESSAGES) {
                break;
            }
        }

        // Pairing protection: never start the keep window on a user message that
        // only carries tool_result blocks — that would orphan it from its
        // assistant tool_use. Move the boundary back to include the assistant
        // turn (and skip any further dangling tool_result messages).
        while (keepStart > 0 && isToolResultMessage(messages.get(keepStart))) {
            keepStart--;
        }
        return keepStart;
    }

    private static boolean isToolResultMessage(Message m) {
        return "user".equals(m.getRole())
                && m.getToolResults() != null
                && !m.getToolResults().isEmpty();
    }

    private static String autoCompact(ConversationManager conv, LlmClient client, int contextWindow,
                                      String workDir, String sessionId,
                                      RecoveryState recovery, List<Map<String, Object>> toolSchemas,
                                      List<Message> budgetMessages) {
        // 当 budgetMessages 非空时，使用 budget 裁剪后的消息进行 token 估算和摘要构建，
        // 但最终仍然重写 conv（原始对话）
        List<Message> messages = (budgetMessages != null && !budgetMessages.isEmpty())
                ? budgetMessages : conv.getMessages();
        int beforeTokens = estimateTokens(messages);

        // Keep the recent verbatim tail; only summarize the older prefix.
        int keepStartIndex = computeKeepStartIndex(messages);

        // Degenerate cases: nothing to summarize (everything is in the keep
        // window) or the prefix is too small to be worth a summary round-trip.
        // Fall back to the original behaviour of leaving the conversation as-is.
        if (keepStartIndex <= 0 || keepStartIndex < MIN_KEEP_MESSAGES) {
            return "";
        }

        List<Message> toSummarize = messages.subList(0, keepStartIndex);
        List<Message> toKeep = messages.subList(keepStartIndex, messages.size());

        // 调用 LLM 生成摘要，带 PTL 重试：摘要请求本身超出上下文窗口时，
        // 按 API 轮次从最老的开始丢弃，最多重试 MAX_PTL_RETRIES 次。
        String summaryText = requestSummaryWithPTLRetry(client, toSummarize, toolSchemas);

        // Persist a compact_boundary record so a later resume can rebuild this
        // compacted state (summary + kept tail) instead of replaying the full
        // pre-compaction transcript. Append-only: the original prefix messages
        // stay in the file but won't be replayed past this boundary. The kept tail
        // is inlined as role+content text (matching how the session log already
        // stores messages — text only, no tool blocks). The boundary stores the
        // pure summary text, not the recovery attachment, since the recovery
        // snapshots are an in-memory rebuild aid unavailable on resume. Skipped
        // when sessionId/workDir is null/blank (tests, one-shot callers).
        if (workDir != null && !workDir.isBlank() && sessionId != null && !sessionId.isBlank()) {
            List<SessionManager.KeepMessage> keepRecords = new ArrayList<>(toKeep.size());
            for (Message m : toKeep) {
                keepRecords.add(new SessionManager.KeepMessage(m.getRole(), nullSafe(m.getContent())));
            }
            SessionManager.saveCompactBoundary(workDir, sessionId, summaryText, keepRecords);
        }

        String content = "本次会话延续自之前的对话，因上下文空间不足进行了压缩。以下是早期对话的摘要：\n\n" + summaryText;
        if (!toKeep.isEmpty()) {
            content += "\n\n近期消息已原样保留。";
        }
        if (workDir != null && !workDir.isBlank() && sessionId != null && !sessionId.isBlank()) {
            content += "\n\n如果你需要压缩前的具体细节（代码片段、报错信息等），请用 ReadFile 读取完整会话记录："
                    + Path.of(workDir, ".mewcode", "sessions", sessionId + ".jsonl");
        }
        String attachment = buildRecoveryAttachment(recovery, toolSchemas);
        if (!attachment.isEmpty()) {
            content += "\n\n---\n\n" + attachment;
        }

        // Rebuild = summary (user) + recent verbatim tail (no assistant ack).
        ConversationManager compacted = new ConversationManager();
        compacted.addUserMessage(content);
        for (Message m : toKeep) {
            appendMessage(compacted, m);
        }

        replaceConversation(conv, compacted);

        int afterTokens = estimateTokens(conv.getMessages());
        return String.format("Compacted: %d -> %d estimated tokens", beforeTokens, afterTokens);
    }

    // ── Post-compact recovery attachment ───────────────────────────────

    /**
     * 渲染四个部分的恢复块，该块将被附加到摘要用户消息中。
     * 当没有需要输出的内容时返回空字符串 ""，以便调用者保持摘要简洁。
     *
     * @param state        per-agent snapshots of recent file reads + skills
     * @param toolSchemas  the schemas the agent will send on the next request
     */
    public static String buildRecoveryAttachment(RecoveryState state,
                                                 List<Map<String, Object>> toolSchemas) {
        var sb = new StringBuilder();

        if (state != null) {
            var files = state.snapshotFiles(RECOVERY_FILE_LIMIT);
            if (!files.isEmpty()) {
                sb.append("## Recently read files\n\n")
                  .append("These snapshots are what the file-reading tool last returned. ")
                  .append("Re-open with the tool if you need the current bytes.\n\n");
                for (var f : files) {
                    String body = truncateByTokens(f.content(), RECOVERY_TOKENS_PER_FILE);
                    sb.append("### ").append(f.path())
                      .append("  (read ").append(RECOVERY_TS.format(f.timestamp())).append(")\n\n")
                      .append("```\n").append(body);
                    if (!body.endsWith("\n")) sb.append('\n');
                    sb.append("```\n\n");
                }
            }
        }

        if (state != null) {
            var skills = state.snapshotSkills();
            if (!skills.isEmpty()) {
                var section = new StringBuilder();
                section.append("## Active skills\n\n")
                       .append("These skills were invoked earlier in the session. ")
                       .append("Continue to follow each SOP when its triggering condition applies.\n\n");
                int used = 0;
                boolean emitted = false;
                for (var sk : skills) {
                    String body = truncateByTokens(sk.body(), RECOVERY_TOKENS_PER_SKILL);
                    int tokens = approxTokens(body) + approxTokens(sk.name()) + 8;
                    if (used + tokens > RECOVERY_SKILLS_BUDGET) break;
                    used += tokens;
                    section.append("### ").append(sk.name()).append("\n\n")
                           .append(body).append("\n\n");
                    emitted = true;
                }
                if (emitted) sb.append(section);
            }
        }

        if (toolSchemas != null && !toolSchemas.isEmpty()) {
            sb.append("## Available tools\n\n")
              .append("You still have access to the following tools — call them directly when the task needs one:\n\n");
            for (var t : toolSchemas) {
                if (t == null) continue;
                Object nameObj = t.get("name");
                if (nameObj == null) continue;
                String name = nameObj.toString();
                if (name.isEmpty()) continue;
                Object descObj = t.get("description");
                String desc = descObj == null ? "" : firstLine(descObj.toString());
                if (!desc.isEmpty()) {
                    sb.append("- ").append(name).append(" — ").append(desc).append('\n');
                } else {
                    sb.append("- ").append(name).append('\n');
                }
            }
            sb.append('\n');
        }

        if (sb.length() == 0) return "";

        sb.append("## Note\n\nEverything above the divider is reconstructed context. ")
          .append("For exact code, error strings, or user-typed text, re-read the source rather than ")
          .append("guess from the summary.\n");
        return sb.toString();
    }

    private static int approxTokens(String s) {
        if (s == null || s.isEmpty()) return 0;
        return (int) (s.length() / RECOVERY_CHARS_PER_TOKEN);
    }

    private static String truncateByTokens(String s, int tokenBudget) {
        if (s == null || s.isEmpty() || tokenBudget <= 0) return s == null ? "" : s;
        if (approxTokens(s) <= tokenBudget) return s;
        int maxChars = (int) (tokenBudget * RECOVERY_CHARS_PER_TOKEN);
        if (maxChars <= 0 || maxChars >= s.length()) return s;
        return s.substring(0, maxChars) + "\n… (content truncated)";
    }

    private static String firstLine(String s) {
        if (s == null) return "";
        for (String line : s.split("\n")) {
            String trimmed = line.strip();
            if (!trimmed.isEmpty()) return trimmed;
        }
        return "";
    }

    // ── Helpers ─────────────────────────────────────────────────────────

    private static boolean alreadyProcessed(String s) {
        return s != null && s.startsWith("[Result of ");
    }

    private static Path writeSpill(String spillDir, String toolUseId, String content) {
        try {
            Path dir = Path.of(spillDir);
            Files.createDirectories(dir);
            Path file = dir.resolve(toolUseId);
            Files.writeString(file, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            return file;
        } catch (FileAlreadyExistsException e) {
            return Path.of(spillDir).resolve(toolUseId);
        } catch (IOException e) {
            return null;
        }
    }

    static String formatCompactSummary(String raw) {
        int start = raw.indexOf("<summary>");
        int end = raw.indexOf("</summary>");
        if (start >= 0 && end > start) {
            return raw.substring(start + "<summary>".length(), end).strip();
        }
        return raw.strip();
    }

    /**
     * 按 API 轮次分组：每个助手新回复开始一个新组，tool_use/tool_result 对保持在同一组。
     */
    private static List<List<Message>> groupMessagesByAPIRound(List<Message> messages) {
        List<List<Message>> groups = new ArrayList<>();
        List<Message> current = new ArrayList<>();
        boolean prevHadToolResult = false;

        for (Message m : messages) {
            if ("assistant".equals(m.getRole()) && prevHadToolResult && !current.isEmpty()) {
                groups.add(current);
                current = new ArrayList<>();
            }
            current.add(m);
            prevHadToolResult = m.getToolResults() != null && !m.getToolResults().isEmpty();
        }
        if (!current.isEmpty()) {
            groups.add(current);
        }
        return groups;
    }

    /**
     * 从最老的 API 轮次组开始丢弃，直到腾出足够 token。至少保留一组用于摘要。
     */
    private static List<Message> truncateHeadForPTL(List<Message> prefix, int tokenGap) {
        List<List<Message>> groups = groupMessagesByAPIRound(prefix);
        if (groups.size() < 2) return null;

        int dropCount;
        if (tokenGap > 0) {
            int acc = 0;
            dropCount = 0;
            for (List<Message> g : groups) {
                acc += estimateTokens(g);
                dropCount++;
                if (acc >= tokenGap) break;
            }
        } else {
            dropCount = Math.max(1, groups.size() / 5);
        }

        dropCount = Math.min(dropCount, groups.size() - 1);
        if (dropCount < 1) return null;

        List<Message> result = new ArrayList<>();
        for (int i = dropCount; i < groups.size(); i++) {
            result.addAll(groups.get(i));
        }
        if (!result.isEmpty() && !"user".equals(result.get(0).getRole())) {
            result.add(0, new Message("user", PTL_RETRY_MARKER));
        }
        return result;
    }

    /**
     * 带 PTL 重试的摘要生成：捕获 ContextTooLongException，丢弃最老轮次后重试，
     * 最多重试 MAX_PTL_RETRIES 次。
     */
    private static String requestSummaryWithPTLRetry(LlmClient client, List<Message> prefix,
                                                     List<Map<String, Object>> toolSchemas) {
        List<Message> currentPrefix = new ArrayList<>(prefix);
        for (int attempt = 0; ; attempt++) {
            String serialized = serializeForSummary(currentPrefix, 500);
            try {
                String raw = requestSummary(client, SUMMARY_SYSTEM_PROMPT + "\n\n" + serialized, toolSchemas);
                return formatCompactSummary(raw);
            } catch (RuntimeException e) {
                // 检查是否为上下文超限错误
                String msg = e.getMessage() != null ? e.getMessage().toLowerCase() : "";
                boolean isPTL = msg.contains("prompt") && msg.contains("long")
                        || msg.contains("too many") || msg.contains("context_length");
                if (!isPTL || attempt >= MAX_PTL_RETRIES) {
                    throw e;
                }
                int tokenGap = estimateTokens(currentPrefix) / 5;
                List<Message> truncated = truncateHeadForPTL(currentPrefix, tokenGap);
                if (truncated == null) {
                    throw e;
                }
                currentPrefix = truncated;
            }
        }
    }

    private static String requestSummary(LlmClient client, String prompt,
                                         List<Map<String, Object>> toolSchemas) {
        ConversationManager summaryConv = new ConversationManager();
        summaryConv.addUserMessage(prompt);

        BlockingQueue<StreamEvent> events = client.stream(summaryConv, toolSchemas);
        var summary = new StringBuilder();

        try {
            while (true) {
                StreamEvent ev = events.take();
                if (ev instanceof StreamEvent.TextDelta td) {
                    summary.append(td.text());
                } else if (ev instanceof StreamEvent.Error err) {
                    throw new RuntimeException("LLM summary failed: " + err.message());
                } else if (ev instanceof StreamEvent.StreamEnd) {
                    break;
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Summary interrupted", e);
        }

        return summary.toString();
    }

    private static String serializeForSummary(List<Message> messages, int toolResultCap) {
        var sb = new StringBuilder();
        for (Message m : messages) {
            sb.append(String.format("[%s]: %s\n", m.getRole(), nullSafe(m.getContent())));

            if (m.getToolUses() != null) {
                for (ToolUseBlock tu : m.getToolUses()) {
                    sb.append(String.format("[tool_use %s]: %s\n", tu.toolName(), tu.toolUseId()));
                }
            }
            if (m.getToolResults() != null) {
                for (ToolResultBlock tr : m.getToolResults()) {
                    String content = nullSafe(tr.content());
                    if (content.length() > toolResultCap) {
                        content = content.substring(0, toolResultCap) + "...";
                    }
                    sb.append(String.format("[tool_result]: %s\n", content));
                }
            }
        }
        return sb.toString();
    }

    private static void appendMessage(ConversationManager conv, Message m) {
        if (m.getToolUses() != null && !m.getToolUses().isEmpty()) {
            conv.addAssistantFull(m.getContent(), m.getThinkingBlocks(), m.getToolUses());
        } else if (m.getToolResults() != null && !m.getToolResults().isEmpty()) {
            conv.addToolResultsMessage(m.getToolResults());
        } else if ("user".equals(m.getRole())) {
            conv.addUserMessage(m.getContent());
        } else if ("assistant".equals(m.getRole())) {
            conv.addAssistantFull(m.getContent(), m.getThinkingBlocks(), null);
        }
    }

    private static void rebuildConversation(ConversationManager conv, List<Message> messages) {
        ConversationManager rebuilt = new ConversationManager();
        for (Message m : messages) {
            appendMessage(rebuilt, m);
        }
        replaceConversation(conv, rebuilt);
    }

    private static void replaceConversation(ConversationManager target, ConversationManager source) {
        List<Message> targetList = target.getMessagesMutable();
        targetList.clear();
        targetList.addAll(source.getMessages());
    }

    private static int safeLength(String s) {
        return s == null ? 0 : s.length();
    }

    private static String nullSafe(String s) {
        return s == null ? "" : s;
    }
}
