package com.minicode.tui;

import com.minicode.config.ProviderConfig;
import com.minicode.config.ProviderProtocol;
import com.minicode.llm.ChatRequest;
import com.minicode.llm.LlmClient;
import com.minicode.llm.LlmEvent;
import com.minicode.presentation.MarkdownRenderer;
import com.minicode.presentation.PromptResources;
import com.minicode.tui.tea.Command;
import com.minicode.tui.tea.KeyStroke;
import com.minicode.tui.tea.TuiMessage;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MiniCodeModelTest {
    @Test
    void inputBufferEditsUnicodeAndMultilineText() {
        InputBuffer buffer = new InputBuffer();
        buffer.insert("青");
        buffer.insert("🐈");
        buffer.moveLeft();
        buffer.insertNewline();
        buffer.moveRight();
        buffer.backspace();

        assertEquals("青\n", buffer.text());
        assertEquals("青\n", buffer.takeAndClear());
        assertEquals("", buffer.text());
        assertEquals(0, buffer.cursor());
    }

    @Test
    void singleProviderEntersReadyAndMultiProviderCanSelect() {
        FakeClient firstClient = new FakeClient();
        MiniCodeModel single = model(List.of(provider("One", "model-1")), firstClient, Clock.systemUTC());
        assertEquals(AppState.READY, single.state());
        assertTrue(single.view().contains("One"));
        assertTrue(single.view().contains("model-1"));

        FakeClient selectedClient = new FakeClient();
        List<ProviderConfig> providers = List.of(provider("One", "model-1"), provider("Two", "model-2"));
        MiniCodeModel multi = new MiniCodeModel(providers, ignored -> selectedClient, Clock.systemUTC(),
                new PromptResources(), new MarkdownRenderer(), Path.of("."));
        assertEquals(AppState.PROVIDER_SELECT, multi.state());
        multi.update(key(KeyStroke.Type.DOWN));
        assertEquals(1, multi.selectedProvider());
        multi.update(key(KeyStroke.Type.ENTER));
        assertEquals(AppState.READY, multi.state());
        assertEquals("Two", multi.activeProvider().name());
        assertTrue(multi.view().contains("model-2"));
    }

    @Test
    void submitsMultilineRequestWithSystemPromptAndRejectsDuplicateSubmit() {
        FakeClient client = new FakeClient();
        MiniCodeModel model = model(List.of(provider("One", "model-1")), client, Clock.systemUTC());
        type(model, "第一行");
        model.update(key(KeyStroke.Type.ALT_ENTER));
        type(model, "第二行");

        Command command = model.update(key(KeyStroke.Type.ENTER)).command();

        assertEquals(AppState.STREAMING, model.state());
        assertEquals("", model.inputText());
        assertEquals("第一行\n第二行", model.historySnapshot().getFirst().content());
        assertInstanceOf(Command.None.class, model.update(key(KeyStroke.Type.ENTER)).command());

        List<TuiMessage> events = runAsync(command);
        assertEquals(1, client.requests.size());
        assertTrue(client.requests.getFirst().systemPrompt().contains("MiniCode"));
        assertEquals("第一行\n第二行", client.requests.getFirst().messages().getFirst().content());
        assertTrue(events.isEmpty());
    }

    @Test
    void accumulatesStreamingTextCompletesMarkdownAndHistory() {
        FakeClient client = new FakeClient(
                new LlmEvent.TextDelta("**你"),
                new LlmEvent.TextDelta("好**"),
                new LlmEvent.Completed());
        MiniCodeModel model = model(List.of(provider("One", "model-1")), client, Clock.systemUTC());
        type(model, "问候");
        Command start = model.update(key(KeyStroke.Type.ENTER)).command();
        List<TuiMessage> events = runAsync(start);

        Command completion = Command.none();
        for (TuiMessage event : events) {
            completion = model.update(event).command();
        }

        assertEquals(AppState.READY, model.state());
        assertEquals(2, model.historySnapshot().size());
        assertEquals("**你好**", model.historySnapshot().getLast().content());
        Command.PrintLine printed = assertInstanceOf(Command.PrintLine.class, completion);
        assertTrue(printed.text().contains("你好"));
        assertTrue(printed.text().contains("Completed in"));
    }

    @Test
    void updatesTimerBeforeAndAfterFirstDeltaAndIgnoresLateTick() {
        MutableClock clock = new MutableClock(Instant.parse("2026-08-17T00:00:00Z"));
        FakeClient client = new FakeClient();
        MiniCodeModel model = model(List.of(provider("One", "model-1")), client, clock);
        type(model, "慢回复");
        model.update(key(KeyStroke.Type.ENTER));
        assertTrue(model.view().contains("(0s)"));

        clock.set(Instant.parse("2026-08-17T00:00:01Z"));
        model.update(new TuiMessage.Tick(clock.instant()));
        assertEquals(1, model.elapsedSeconds());
        assertTrue(model.view().contains("(1s)"));

        clock.set(Instant.parse("2026-08-17T00:00:05Z"));
        model.update(new TuiMessage.Tick(clock.instant()));
        assertEquals(5, model.elapsedSeconds());
        model.update(new TuiMessage.StreamReceived(new LlmEvent.TextDelta("增量")));
        assertTrue(model.view().contains("增量"));
        assertTrue(model.view().contains("(5s)"));

        model.update(new TuiMessage.StreamReceived(new LlmEvent.Completed()));
        model.update(new TuiMessage.Tick(Instant.parse("2026-08-17T00:01:00Z")));
        assertEquals(AppState.READY, model.state());
    }

    @Test
    void displaysFailureAndCanSubmitAgainWithoutAssistantHistory() {
        FakeClient client = new FakeClient(new LlmEvent.Failed("HTTP 401"));
        MiniCodeModel model = model(List.of(provider("One", "model-1")), client, Clock.systemUTC());
        type(model, "第一次");
        List<TuiMessage> events = runAsync(model.update(key(KeyStroke.Type.ENTER)).command());
        Command failure = model.update(events.getFirst()).command();

        assertEquals(AppState.READY, model.state());
        assertEquals(1, model.historySnapshot().size());
        assertTrue(assertInstanceOf(Command.PrintLine.class, failure).text().contains("HTTP 401"));

        type(model, "第二次");
        assertInstanceOf(Command.Batch.class, model.update(key(KeyStroke.Type.ENTER)).command());
    }

    @Test
    void exitCommandsQuitAndCloseClient() {
        FakeClient client = new FakeClient();
        MiniCodeModel model = model(List.of(provider("One", "model-1")), client, Clock.systemUTC());
        type(model, " /exit ");
        assertInstanceOf(Command.Quit.class, model.update(key(KeyStroke.Type.ENTER)).command());
        assertTrue(model.historySnapshot().isEmpty());

        assertInstanceOf(Command.Quit.class,
                model.update(new TuiMessage.QuitRequested()).command());
        model.close();
        model.close();
        assertEquals(1, client.closeCount);
    }

    private static MiniCodeModel model(List<ProviderConfig> providers, FakeClient client, Clock clock) {
        return new MiniCodeModel(providers, ignored -> client, clock,
                new PromptResources(), new MarkdownRenderer(), Path.of("."));
    }

    private static ProviderConfig provider(String name, String model) {
        return new ProviderConfig(name, ProviderProtocol.OPENAI,
                URI.create("https://example.com/v1"), "test-key", model, false);
    }

    private static TuiMessage.KeyPressed key(KeyStroke.Type type) {
        return new TuiMessage.KeyPressed(KeyStroke.of(type));
    }

    private static void type(MiniCodeModel model, String value) {
        value.codePoints().forEach(codePoint -> model.update(
                new TuiMessage.KeyPressed(KeyStroke.character(new String(Character.toChars(codePoint))))));
    }

    private static List<TuiMessage> runAsync(Command command) {
        List<TuiMessage> events = new ArrayList<>();
        for (Command value : flatten(command)) {
            if (value instanceof Command.RunAsync async) {
                async.task().accept(events::add);
            }
        }
        return events;
    }

    private static List<Command> flatten(Command command) {
        if (command instanceof Command.Batch batch) {
            return batch.commands().stream().flatMap(value -> flatten(value).stream()).toList();
        }
        return List.of(command);
    }

    private static final class FakeClient implements LlmClient {
        private final List<LlmEvent> events;
        private final List<ChatRequest> requests = new ArrayList<>();
        private int closeCount;

        private FakeClient(LlmEvent... events) {
            this.events = List.of(events);
        }

        @Override
        public void stream(ChatRequest request, java.util.function.Consumer<LlmEvent> sink) {
            requests.add(request);
            events.forEach(sink);
        }

        @Override
        public void close() {
            closeCount++;
        }
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void set(Instant instant) {
            this.instant = instant;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
