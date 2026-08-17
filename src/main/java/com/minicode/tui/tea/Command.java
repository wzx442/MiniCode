package com.minicode.tui.tea;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

public sealed interface Command {
    record None() implements Command {}

    record Batch(List<Command> commands) implements Command {
        public Batch {
            commands = List.copyOf(commands);
        }
    }

    record Tick(Duration delay, Supplier<TuiMessage> message) implements Command {
        public Tick {
            Objects.requireNonNull(delay, "delay");
            Objects.requireNonNull(message, "message");
            if (delay.isNegative()) {
                throw new IllegalArgumentException("delay 不能为负数");
            }
        }
    }

    record RunAsync(Consumer<Consumer<TuiMessage>> task) implements Command {
        public RunAsync {
            Objects.requireNonNull(task, "task");
        }
    }

    record PrintLine(String text) implements Command {
        public PrintLine {
            Objects.requireNonNull(text, "text");
        }
    }

    record Quit() implements Command {}

    static Command none() { return new None(); }

    static Command batch(Command... commands) {
        List<Command> values = List.of(commands).stream()
                .filter(command -> !(command instanceof None))
                .toList();
        return values.isEmpty() ? none() : values.size() == 1 ? values.getFirst() : new Batch(values);
    }

    static Command tick(Duration delay, Supplier<TuiMessage> message) {
        return new Tick(delay, message);
    }

    static Command runAsync(Consumer<Consumer<TuiMessage>> task) {
        return new RunAsync(task);
    }

    static Command printLine(String text) { return new PrintLine(text); }

    static Command quit() { return new Quit(); }
}
