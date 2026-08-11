package com.mewcode.tui.tea;

import java.time.Duration;
import java.util.Arrays;

public sealed interface Command permits Command.None, Command.Run, Command.Tick, Command.CheckWindowSize,
        Command.PrintLine, Command.Batch, Command.Quit {
    record None() implements Command {
    }

    record Run(java.util.function.Consumer<Program> action) implements Command {
    }

    record Tick(Duration delay) implements Command {
    }

    record CheckWindowSize() implements Command {
    }

    record PrintLine(String text) implements Command {
    }

    record Batch(Command[] commands) implements Command {
        public Batch {
            commands = Arrays.copyOf(commands, commands.length);
        }
    }

    record Quit() implements Command {
    }

    static Command none() {
        return new None();
    }

    static Command run(java.util.function.Consumer<Program> action) {
        return new Run(action);
    }

    static Command tick(Duration delay) {
        return new Tick(delay);
    }

    static Command checkWindowSize() {
        return new CheckWindowSize();
    }

    static Command println(String text) {
        return new PrintLine(text);
    }

    static Command batch(Command... commands) {
        return new Batch(commands);
    }

    static Command quit() {
        return new Quit();
    }
}
