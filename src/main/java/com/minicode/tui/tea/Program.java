package com.minicode.tui.tea;

import org.jline.terminal.Attributes;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.utils.InfoCmp;
import org.jline.utils.NonBlockingReader;

import java.io.IOException;
import java.io.PrintWriter;
import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

public final class Program {
    private static final Pattern ANSI = Pattern.compile("\\u001B\\[[;?0-9]*[ -/]*[@-~]");
    private static final long ESCAPE_TIMEOUT_MILLIS = 60L;

    private final BlockingQueue<TuiMessage> messages = new LinkedBlockingQueue<>();
    private final ExecutorService workers = Executors.newVirtualThreadPerTaskExecutor();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "minicode-tick");
        thread.setDaemon(true);
        return thread;
    });

    private Model model;
    private Terminal terminal;
    private boolean running;
    private int linesRendered;

    public Program(Model model) {
        this.model = Objects.requireNonNull(model, "model");
    }

    public void run() throws IOException {
        Attributes originalAttributes = null;
        Terminal.SignalHandler previousWinch = null;
        try {
            terminal = TerminalBuilder.builder().system(true).build();
            originalAttributes = terminal.enterRawMode();
            previousWinch = terminal.handle(Terminal.Signal.WINCH,
                    signal -> sendWindowSize());
            terminal.puts(InfoCmp.Capability.cursor_invisible);
            terminal.flush();

            running = true;
            workers.submit(this::readInputLoop);
            sendWindowSize();
            execute(model.init());
            renderView();

            while (running) {
                TuiMessage message = messages.take();
                UpdateResult result = model.update(message);
                model = result.model();
                execute(result.command());
                if (running) {
                    renderView();
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } finally {
            workers.shutdownNow();
            scheduler.shutdownNow();
            try {
                model.close();
            } finally {
                if (terminal != null) {
                    clearView();
                    terminal.puts(InfoCmp.Capability.cursor_visible);
                    if (previousWinch != null) {
                        terminal.handle(Terminal.Signal.WINCH, previousWinch);
                    }
                    if (originalAttributes != null) {
                        terminal.setAttributes(originalAttributes);
                    }
                    terminal.flush();
                    terminal.close();
                }
            }
        }
    }

    public void send(TuiMessage message) {
        if (message != null) {
            messages.offer(message);
        }
    }

    private void sendWindowSize() {
        Terminal current = terminal;
        if (current != null) {
            send(new TuiMessage.WindowResized(
                    Math.max(20, current.getWidth()),
                    Math.max(8, current.getHeight())));
        }
    }

    private void readInputLoop() {
        try {
            NonBlockingReader reader = terminal.reader();
            while (running && !Thread.currentThread().isInterrupted()) {
                int value = reader.read();
                if (value < 0) {
                    send(new TuiMessage.QuitRequested());
                    return;
                }
                KeyStroke key = decodeKey(reader, value);
                if (key != null) {
                    send(key.type() == KeyStroke.Type.CTRL_C
                            ? new TuiMessage.QuitRequested()
                            : new TuiMessage.KeyPressed(key));
                }
            }
        } catch (IOException ignored) {
            if (running) {
                send(new TuiMessage.QuitRequested());
            }
        }
    }

    private KeyStroke decodeKey(NonBlockingReader reader, int value) throws IOException {
        return switch (value) {
            case 3 -> KeyStroke.of(KeyStroke.Type.CTRL_C);
            case 8, 127 -> KeyStroke.of(KeyStroke.Type.BACKSPACE);
            case '\r', '\n' -> KeyStroke.of(KeyStroke.Type.ENTER);
            case 27 -> decodeEscape(reader);
            default -> {
                if (Character.isISOControl(value)) {
                    yield null;
                }
                char first = (char) value;
                if (Character.isHighSurrogate(first)) {
                    int second = reader.read(ESCAPE_TIMEOUT_MILLIS);
                    if (second >= 0 && Character.isLowSurrogate((char) second)) {
                        yield KeyStroke.character(new String(new char[]{first, (char) second}));
                    }
                }
                yield KeyStroke.character(String.valueOf(first));
            }
        };
    }

    private KeyStroke decodeEscape(NonBlockingReader reader) throws IOException {
        int second = reader.read(ESCAPE_TIMEOUT_MILLIS);
        if (second == '\r' || second == '\n') {
            return KeyStroke.of(KeyStroke.Type.ALT_ENTER);
        }
        if (second != '[') {
            return null;
        }
        int third = reader.read(ESCAPE_TIMEOUT_MILLIS);
        return switch (third) {
            case 'A' -> KeyStroke.of(KeyStroke.Type.UP);
            case 'B' -> KeyStroke.of(KeyStroke.Type.DOWN);
            case 'C' -> KeyStroke.of(KeyStroke.Type.RIGHT);
            case 'D' -> KeyStroke.of(KeyStroke.Type.LEFT);
            default -> null;
        };
    }

    private void execute(Command command) {
        switch (command) {
            case Command.None ignored -> { }
            case Command.Batch batch -> batch.commands().forEach(this::execute);
            case Command.Tick tick -> schedule(tick);
            case Command.RunAsync async -> workers.submit(() -> {
                try {
                    async.task().accept(this::send);
                } catch (RuntimeException ignored) {
                    send(new TuiMessage.QuitRequested());
                }
            });
            case Command.PrintLine printLine -> printLine(printLine.text());
            case Command.Quit ignored -> running = false;
        }
    }

    private void schedule(Command.Tick tick) {
        Duration delay = tick.delay();
        scheduler.schedule(() -> send(tick.message().get()),
                delay.toMillis(), TimeUnit.MILLISECONDS);
    }

    private void printLine(String text) {
        clearView();
        PrintWriter writer = terminal.writer();
        writer.print(text);
        if (!text.endsWith("\n")) {
            writer.println();
        }
        writer.flush();
        linesRendered = 0;
    }

    private void renderView() {
        clearView();
        String view = model.view();
        if (view == null || view.isEmpty()) {
            return;
        }
        terminal.writer().print(view);
        terminal.flush();
        linesRendered = visualLines(view, Math.max(20, terminal.getWidth()));
    }

    private void clearView() {
        if (terminal == null || linesRendered <= 0) {
            return;
        }
        PrintWriter writer = terminal.writer();
        writer.print("\r\u001B[2K");
        for (int line = 1; line < linesRendered; line++) {
            writer.print("\u001B[1A\r\u001B[2K");
        }
        writer.flush();
        linesRendered = 0;
    }

    static int visualLines(String value, int width) {
        String plain = ANSI.matcher(value).replaceAll("");
        String[] logicalLines = plain.split("\\R", -1);
        int total = 0;
        for (String line : logicalLines) {
            int codePoints = line.codePointCount(0, line.length());
            total += Math.max(1, (codePoints + width - 1) / width);
        }
        return total;
    }
}
