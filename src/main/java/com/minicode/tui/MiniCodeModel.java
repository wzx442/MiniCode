package com.minicode.tui;

import com.minicode.config.ProviderConfig;
import com.minicode.conversation.ChatMessage;
import com.minicode.conversation.ConversationHistory;
import com.minicode.llm.ChatRequest;
import com.minicode.llm.LlmClient;
import com.minicode.llm.LlmClientFactory;
import com.minicode.llm.LlmEvent;
import com.minicode.presentation.MarkdownRenderer;
import com.minicode.presentation.PromptResources;
import com.minicode.presentation.Styles;
import com.minicode.tui.tea.Command;
import com.minicode.tui.tea.KeyStroke;
import com.minicode.tui.tea.Model;
import com.minicode.tui.tea.TuiMessage;
import com.minicode.tui.tea.UpdateResult;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

public final class MiniCodeModel implements Model {
    public static final String VERSION = "0.1.0";
    private static final Duration TICK_INTERVAL = Duration.ofMillis(200);
    private static final String[] SPINNER = {"⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏"};

    private final List<ProviderConfig> providers;
    private final Function<ProviderConfig, LlmClient> clientFactory;
    private final Clock clock;
    private final PromptResources resources;
    private final MarkdownRenderer markdown;
    private final Path workingDirectory;
    private final ConversationHistory history = new ConversationHistory();
    private final InputBuffer input = new InputBuffer();

    private AppState state;
    private int selectedProvider;
    private ProviderConfig activeProvider;
    private LlmClient client;
    private int width = 80;
    private int height = 24;
    private String pendingUser = "";
    private final StringBuilder streamBuffer = new StringBuilder();
    private Instant startedAt;
    private long elapsedSeconds;
    private int spinnerFrame;

    public MiniCodeModel(List<ProviderConfig> providers) {
        this(providers, LlmClientFactory::create, Clock.systemUTC(),
                new PromptResources(), new MarkdownRenderer(), Path.of("."));
    }

    MiniCodeModel(
            List<ProviderConfig> providers,
            Function<ProviderConfig, LlmClient> clientFactory,
            Clock clock,
            PromptResources resources,
            MarkdownRenderer markdown,
            Path workingDirectory) {
        this.providers = List.copyOf(Objects.requireNonNull(providers, "providers"));
        if (this.providers.isEmpty()) {
            throw new IllegalArgumentException("providers 不能为空");
        }
        this.clientFactory = Objects.requireNonNull(clientFactory, "clientFactory");
        this.clock = Objects.requireNonNull(clock, "clock");
        this.resources = Objects.requireNonNull(resources, "resources");
        this.markdown = Objects.requireNonNull(markdown, "markdown");
        this.workingDirectory = Objects.requireNonNull(workingDirectory, "workingDirectory");
        if (this.providers.size() == 1) {
            activateProvider(0);
        } else {
            state = AppState.PROVIDER_SELECT;
        }
    }

    @Override
    public Command init() {
        return Command.none();
    }

    @Override
    public UpdateResult update(TuiMessage message) {
        Objects.requireNonNull(message, "message");
        Command command = switch (message) {
            case TuiMessage.QuitRequested ignored -> Command.quit();
            case TuiMessage.WindowResized resized -> resize(resized);
            case TuiMessage.KeyPressed keyPressed -> handleKey(keyPressed.key());
            case TuiMessage.Tick tick -> handleTick(tick.now());
            case TuiMessage.StreamReceived received -> handleStreamEvent(received.event());
        };
        return new UpdateResult(this, command);
    }

    private Command resize(TuiMessage.WindowResized resized) {
        width = Math.max(20, resized.width());
        height = Math.max(8, resized.height());
        return Command.none();
    }

    private Command handleKey(KeyStroke key) {
        if (state == AppState.PROVIDER_SELECT) {
            return handleProviderKey(key);
        }
        if (state == AppState.STREAMING) {
            return Command.none();
        }
        return handleReadyKey(key);
    }

    private Command handleProviderKey(KeyStroke key) {
        switch (key.type()) {
            case UP -> selectedProvider = Math.floorMod(selectedProvider - 1, providers.size());
            case DOWN -> selectedProvider = (selectedProvider + 1) % providers.size();
            case ENTER -> activateProvider(selectedProvider);
            default -> { }
        }
        return Command.none();
    }

    private Command handleReadyKey(KeyStroke key) {
        return switch (key.type()) {
            case CHARACTER -> {
                input.insert(key.text());
                yield Command.none();
            }
            case BACKSPACE -> {
                input.backspace();
                yield Command.none();
            }
            case LEFT -> {
                input.moveLeft();
                yield Command.none();
            }
            case RIGHT -> {
                input.moveRight();
                yield Command.none();
            }
            case ALT_ENTER -> {
                input.insertNewline();
                yield Command.none();
            }
            case ENTER -> submit();
            default -> Command.none();
        };
    }

    private Command submit() {
        if (input.isBlank()) {
            return Command.none();
        }
        String submitted = input.takeAndClear();
        if (submitted.trim().equals("/exit")) {
            return Command.quit();
        }

        pendingUser = submitted;
        history.appendUser(submitted);
        streamBuffer.setLength(0);
        startedAt = clock.instant();
        elapsedSeconds = 0;
        spinnerFrame = 0;
        state = AppState.STREAMING;
        ChatRequest request = new ChatRequest(resources.systemPrompt(), history.snapshot());

        return Command.batch(
                Command.runAsync(sink -> client.stream(request,
                        event -> sink.accept(new TuiMessage.StreamReceived(event)))),
                nextTick());
    }

    private Command handleTick(Instant now) {
        if (state != AppState.STREAMING || startedAt == null) {
            return Command.none();
        }
        elapsedSeconds = Math.max(0, Duration.between(startedAt, now).toSeconds());
        spinnerFrame = (spinnerFrame + 1) % SPINNER.length;
        return nextTick();
    }

    private Command nextTick() {
        return Command.tick(TICK_INTERVAL, () -> new TuiMessage.Tick(clock.instant()));
    }

    private Command handleStreamEvent(LlmEvent event) {
        if (state != AppState.STREAMING) {
            return Command.none();
        }
        return switch (event) {
            case LlmEvent.TextDelta delta -> {
                streamBuffer.append(markdown.sanitize(delta.text()));
                yield Command.none();
            }
            case LlmEvent.Completed ignored -> completeStream();
            case LlmEvent.Failed failed -> failStream(failed.displayMessage());
        };
    }

    private Command completeStream() {
        String assistant = streamBuffer.toString();
        if (assistant.isBlank()) {
            return failStream("模型返回了空回复");
        }
        history.appendAssistant(assistant);
        updateElapsedFromClock();
        String rendered = markdown.render(assistant, Math.max(20, width - 4)).stripTrailing();
        String committed = renderCommittedUser()
                + "\n" + Styles.wrap(Styles.ASSISTANT, rendered)
                + "\n" + Styles.wrap(Styles.MUTED, "Completed in " + elapsedSeconds + "s");
        resetTurn();
        return Command.printLine(committed);
    }

    private Command failStream(String message) {
        updateElapsedFromClock();
        String committed = renderCommittedUser()
                + "\n" + Styles.wrap(Styles.ERROR, "Error: " + markdown.sanitize(message))
                + "\n" + Styles.wrap(Styles.MUTED, "Failed after " + elapsedSeconds + "s");
        resetTurn();
        return Command.printLine(committed);
    }

    private String renderCommittedUser() {
        return Styles.wrap(Styles.USER, "❯ " + pendingUser.replace("\n", "\n  "));
    }

    private void updateElapsedFromClock() {
        if (startedAt != null) {
            elapsedSeconds = Math.max(elapsedSeconds,
                    Math.max(0, Duration.between(startedAt, clock.instant()).toSeconds()));
        }
    }

    private void resetTurn() {
        state = AppState.READY;
        pendingUser = "";
        streamBuffer.setLength(0);
        startedAt = null;
        spinnerFrame = 0;
    }

    private void activateProvider(int index) {
        if (client != null) {
            client.close();
        }
        selectedProvider = index;
        activeProvider = providers.get(index);
        client = clientFactory.apply(activeProvider);
        state = AppState.READY;
    }

    @Override
    public String view() {
        List<String> sections = new ArrayList<>();
        sections.add(resources.banner(VERSION, workingDirectory));
        if (state == AppState.PROVIDER_SELECT) {
            sections.add(renderProviderSelection());
        } else {
            sections.add(Styles.wrap(Styles.MUTED,
                    state == AppState.READY ? "Ready for your message." : "Receiving response…"));
            if (state == AppState.STREAMING) {
                sections.add(renderStreaming());
            }
            sections.add(renderInput());
            sections.add(renderStatus());
        }
        return String.join("\n", sections);
    }

    private String renderProviderSelection() {
        StringBuilder result = new StringBuilder("Select a provider:\n");
        for (int index = 0; index < providers.size(); index++) {
            ProviderConfig provider = providers.get(index);
            result.append(index == selectedProvider ? "❯ " : "  ")
                    .append(provider.name()).append(" (").append(provider.model()).append(')');
            if (index + 1 < providers.size()) {
                result.append('\n');
            }
        }
        return result.toString();
    }

    private String renderStreaming() {
        StringBuilder result = new StringBuilder();
        result.append(Styles.wrap(Styles.USER, "❯ " + pendingUser.replace("\n", "\n  "))).append('\n');
        if (!streamBuffer.isEmpty()) {
            result.append(Styles.wrap(Styles.ASSISTANT, visibleStreamTail()));
        }
        result.append('\n').append(Styles.wrap(Styles.MUTED,
                SPINNER[spinnerFrame] + " Imagining… (" + elapsedSeconds + "s)"));
        return result.toString();
    }

    private String visibleStreamTail() {
        String[] lines = streamBuffer.toString().split("\\R", -1);
        int available = Math.max(1, height - 12);
        int start = Math.max(0, lines.length - available);
        return String.join("\n", java.util.Arrays.copyOfRange(lines, start, lines.length));
    }

    private String renderInput() {
        int innerWidth = Math.max(8, width - 2);
        String top = "┌" + "─".repeat(innerWidth) + "┐";
        String bottom = "└" + "─".repeat(innerWidth) + "┘";
        String content = input.text().isEmpty() ? "❯ Send a message..." : "❯ " + input.text();
        String[] lines = content.split("\\R", -1);
        StringBuilder box = new StringBuilder(Styles.wrap(Styles.BORDER, top));
        for (String line : lines) {
            String clipped = clip(line, Math.max(1, innerWidth - 2));
            box.append('\n').append(Styles.wrap(Styles.BORDER, "│ "))
                    .append(clipped)
                    .append(" ".repeat(Math.max(0, innerWidth - 2 - displayLength(clipped))))
                    .append(Styles.wrap(Styles.BORDER, " │"));
        }
        box.append('\n').append(Styles.wrap(Styles.BORDER, bottom));
        return box.toString();
    }

    private String renderStatus() {
        String left = activeProvider.name();
        String right = activeProvider.model();
        int spaces = Math.max(1, width - displayLength(left) - displayLength(right));
        return Styles.wrap(Styles.STATUS, left + " ".repeat(spaces) + right);
    }

    private static String clip(String value, int maxCodePoints) {
        if (displayLength(value) <= maxCodePoints) {
            return value;
        }
        int end = value.offsetByCodePoints(0, maxCodePoints);
        return value.substring(0, end);
    }

    private static int displayLength(String value) {
        return value.codePointCount(0, value.length());
    }

    AppState state() { return state; }
    int selectedProvider() { return selectedProvider; }
    ProviderConfig activeProvider() { return activeProvider; }
    String inputText() { return input.text(); }
    String streamText() { return streamBuffer.toString(); }
    long elapsedSeconds() { return elapsedSeconds; }
    List<ChatMessage> historySnapshot() { return history.snapshot(); }

    @Override
    public void close() {
        if (client != null) {
            client.close();
            client = null;
        }
    }
}
