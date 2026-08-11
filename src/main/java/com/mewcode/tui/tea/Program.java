package com.mewcode.tui.tea;

import org.jline.terminal.Attributes;
import org.jline.terminal.Terminal;
import org.jline.terminal.TerminalBuilder;
import org.jline.utils.AttributedString;
import org.jline.utils.AttributedStringBuilder;
import org.jline.utils.Display;
import org.jline.utils.NonBlockingReader;

import java.io.IOException;
import java.io.PrintWriter;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class Program {
    private static final long STREAM_RENDER_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(80);
    private static final long ESCAPE_SEQUENCE_TIMEOUT_MILLIS = 150;

    private final BlockingQueue<Message> inbox = new LinkedBlockingQueue<>();
    private final Model initialModel;
    private volatile boolean running = true;
    private Model model;
    private Terminal terminal;
    private PrintWriter writer;
    private DynamicDisplay display;
    private ScheduledExecutorService scheduler;
    private Attributes originalAttributes;
    private long lastRenderNanos;

    public Program(Model initialModel) {
        this.initialModel = initialModel;
    }

    public void run() {
        model = initialModel;
        try {
            terminal = TerminalBuilder.builder().system(true).build();
            writer = terminal.writer();
            scheduler = Executors.newSingleThreadScheduledExecutor();
            originalAttributes = terminal.enterRawMode();
            Attributes rawAttributes = terminal.getAttributes();
            rawAttributes.setLocalFlag(Attributes.LocalFlag.ISIG, false);
            terminal.setAttributes(rawAttributes);
            display = new DynamicDisplay(terminal);
            terminal.handle(Terminal.Signal.WINCH,
                    signal -> send(new WindowSizeMessage(terminal.getWidth(), terminal.getHeight())));
            startInputReader(terminal.reader());
            execute(model.init());
            render();

            while (running) {
                Message message = inbox.poll(100, TimeUnit.MILLISECONDS);
                if (message == null) {
                    continue;
                }
                if (message instanceof QuitMessage) {
                    running = false;
                    continue;
                }
                UpdateResult result = model.update(message);
                model = result.model();
                execute(result.command());
                if (shouldRender(message, result.command())) {
                    render();
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException exception) {
            System.err.println("无法初始化终端：" + exception.getMessage());
        } finally {
            if (scheduler != null) {
                scheduler.shutdownNow();
            }
            restoreTerminal();
        }
    }

    public void send(Message message) {
        inbox.offer(message);
    }

    private void execute(Command command) {
        if (command instanceof Command.Run run) {
            run.action().accept(this);
        } else if (command instanceof Command.Tick tick) {
            scheduler.schedule(
                    () -> send(new TickMessage(Instant.now())),
                    tick.delay().toMillis(),
                    TimeUnit.MILLISECONDS);
        } else if (command instanceof Command.CheckWindowSize) {
            send(new WindowSizeMessage(terminal.getWidth(), terminal.getHeight()));
        } else if (command instanceof Command.PrintLine printLine) {
            commitOutput(printLine.text());
        } else if (command instanceof Command.Batch batch) {
            for (Command nested : batch.commands()) {
                execute(nested);
            }
        } else if (command instanceof Command.Quit) {
            send(new QuitMessage());
        }
    }

    private void startInputReader(NonBlockingReader reader) {
        Thread.ofVirtual().name("mewcode-key-reader").start(() -> {
            try {
                while (running) {
                    int character = reader.read(100L);
                    if (character == NonBlockingReader.READ_EXPIRED) {
                        continue;
                    }
                    if (character == -1) {
                        send(new KeyPressMessage(Key.EOF, ""));
                        return;
                    }
                    send(parseKey(reader, character));
                }
            } catch (IOException ignored) {
                send(new KeyPressMessage(Key.EOF, ""));
            }
        });
    }

    static KeyPressMessage parseKey(NonBlockingReader reader, int character) throws IOException {
        return switch (character) {
            case 3 -> new KeyPressMessage(Key.CTRL_C, "");
            case 8, 127 -> new KeyPressMessage(Key.BACKSPACE, "");
            case 9 -> new KeyPressMessage(Key.TAB, "");
            case 13 -> new KeyPressMessage(Key.ENTER, "");
            case 10 -> new KeyPressMessage(Key.ALT_ENTER, "");
            case 27 -> parseEscape(reader);
            default -> new KeyPressMessage(Key.TEXT, Character.toString((char) character));
        };
    }

    private static KeyPressMessage parseEscape(NonBlockingReader reader) throws IOException {
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(ESCAPE_SEQUENCE_TIMEOUT_MILLIS);
        int next = readEscapeCharacter(reader, deadlineNanos);
        if (next == 13 || next == 10) {
            return new KeyPressMessage(Key.ALT_ENTER, "");
        }
        if (next == NonBlockingReader.READ_EXPIRED) {
            return new KeyPressMessage(Key.ESC, "");
        }
        if (next != '[' && next != 'O') {
            return new KeyPressMessage(Key.TEXT, "");
        }

        StringBuilder parameters = new StringBuilder();
        int finalCharacter;
        while (true) {
            int character = readEscapeCharacter(reader, deadlineNanos);
            if (character == NonBlockingReader.READ_EXPIRED) {
                return new KeyPressMessage(Key.TEXT, "");
            }
            if (character >= 0x40 && character <= 0x7e) {
                finalCharacter = character;
                break;
            }
            parameters.append((char) character);
        }
        return switch (finalCharacter) {
            case 'A' -> new KeyPressMessage(Key.UP, "");
            case 'B' -> new KeyPressMessage(Key.DOWN, "");
            case 'C' -> new KeyPressMessage(Key.RIGHT, "");
            case 'D' -> new KeyPressMessage(Key.LEFT, "");
            case 'Z' -> new KeyPressMessage(Key.REVERSE_TAB, "");
            case '~' -> switch (parameters.toString()) {
                case "5" -> new KeyPressMessage(Key.PAGE_UP, "");
                case "6" -> new KeyPressMessage(Key.PAGE_DOWN, "");
                default -> new KeyPressMessage(Key.TEXT, "");
            };
            default -> new KeyPressMessage(Key.TEXT, "");
        };
    }

    private static int readEscapeCharacter(NonBlockingReader reader, long deadlineNanos) throws IOException {
        while (true) {
            long remainingNanos = deadlineNanos - System.nanoTime();
            if (remainingNanos <= 0) {
                return NonBlockingReader.READ_EXPIRED;
            }
            long remainingMillis = Math.max(1, TimeUnit.NANOSECONDS.toMillis(remainingNanos));
            int character = reader.read(remainingMillis);
            if (character != NonBlockingReader.READ_EXPIRED) {
                return character;
            }
        }
    }

    private void render() {
        if (writer == null || display == null) {
            return;
        }
        resizeDisplayIfNeeded();
        boolean modelHidesCursor = model.hideCursor();
        DynamicFrame frame = renderDynamicFrame(
                model.view(),
                terminal.getWidth(),
                terminal.getHeight(),
                modelHidesCursor ? -1 : model.cursorRow(),
                model.cursorColumn(),
                model.viewportAnchorRow());
        boolean hideCursor = modelHidesCursor || !frame.cursorVisible();
        if (hideCursor) {
            writer.print("\u001B[?25l");
        }

        display.update(new ArrayList<>(frame.rows()), frame.cursorPosition());
        writer.flush();

        if (!hideCursor) {
            writer.print("\u001B[?25h");
            writer.flush();
        }
        lastRenderNanos = System.nanoTime();
    }

    private void resizeDisplayIfNeeded() {
        int width = Math.max(1, terminal.getWidth());
        int height = Math.max(1, terminal.getHeight());
        display.resize(height, width);
    }

    static DynamicFrame renderDynamicFrame(
            String view,
            int width,
            int height,
            int cursorRow,
            int cursorColumn,
            int viewportAnchorRow) {
        int safeWidth = Math.max(1, width);
        int safeHeight = Math.max(1, height);
        List<AttributedString> logicalLines = renderLines(view);
        List<AttributedString> rows = visualRows(logicalLines, safeWidth);
        if (rows.isEmpty()) {
            rows.add(AttributedString.EMPTY);
        }

        int globalCursorRow = cursorRow < 0
                ? -1
                : logicalVisualRow(logicalLines, cursorRow, cursorColumn, safeWidth);
        int anchorVisualRow = viewportAnchorRow < 0
                ? -1
                : logicalVisualRow(logicalLines, viewportAnchorRow, 0, safeWidth);
        int firstVisibleRow = dynamicWindowStart(
                rows.size(), safeHeight, globalCursorRow, anchorVisualRow);
        List<AttributedString> visibleRows = new ArrayList<>(
                rows.subList(firstVisibleRow, Math.min(rows.size(), firstVisibleRow + safeHeight)));
        int visibleCursorRow = globalCursorRow - firstVisibleRow;
        boolean cursorVisible = globalCursorRow >= firstVisibleRow
                && globalCursorRow < firstVisibleRow + visibleRows.size();
        int cursorPosition = cursorVisible
                ? cursorPosition(
                        visibleRows,
                        visibleCursorRow,
                        cursorVisualColumn(cursorColumn, safeWidth),
                        safeWidth)
                : endPosition(visibleRows, safeWidth);
        return new DynamicFrame(visibleRows, cursorPosition, cursorVisible);
    }

    static int dynamicWindowStart(
            int totalRows, int height, int cursorVisualRow, int anchorVisualRow) {
        int safeHeight = Math.max(1, height);
        int maxStart = Math.max(0, totalRows - safeHeight);
        if (maxStart == 0) {
            return 0;
        }
        if (cursorVisualRow >= 0) {
            return maxStart;
        }
        if (anchorVisualRow >= 0) {
            return Math.max(0, Math.min(maxStart, anchorVisualRow - safeHeight / 2));
        }
        return maxStart;
    }

    private boolean shouldRender(Message message, Command command) {
        if (!(message instanceof StreamEventMessage)
                && !(message instanceof AgentEventMessage)
                && !(message instanceof TickMessage)) {
            return true;
        }
        if (addsToTranscript(command)) {
            return true;
        }
        return System.nanoTime() - lastRenderNanos >= STREAM_RENDER_INTERVAL_NANOS;
    }

    private static boolean addsToTranscript(Command command) {
        if (command instanceof Command.PrintLine) {
            return true;
        }
        if (command instanceof Command.Batch batch) {
            for (Command nested : batch.commands()) {
                if (addsToTranscript(nested)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static List<AttributedString> renderLines(String view) {
        String[] rawLines = view.split("\\R", -1);
        int lineCount = rawLines.length;
        if (lineCount > 1 && rawLines[lineCount - 1].isEmpty()) {
            lineCount--;
        }

        List<AttributedString> lines = new ArrayList<>(Math.max(1, lineCount));
        for (int index = 0; index < lineCount; index++) {
            lines.add(AttributedString.fromAnsi(rawLines[index]));
        }
        if (lines.isEmpty()) {
            lines.add(AttributedString.EMPTY);
        }
        return lines;
    }

    private static List<AttributedString> visualRows(List<AttributedString> lines, int width) {
        List<AttributedString> rows = new ArrayList<>();
        for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
            List<AttributedString> wrapped = new ArrayList<>(
                    lines.get(lineIndex).columnSplitLength(width, true, false));
            if (wrapped.isEmpty()) {
                wrapped.add(AttributedString.EMPTY);
            }
            if (lineIndex < lines.size() - 1) {
                int lastIndex = wrapped.size() - 1;
                wrapped.set(
                        lastIndex,
                        new AttributedStringBuilder()
                                .append(wrapped.get(lastIndex))
                                .append('\n')
                                .toAttributedString());
            }
            rows.addAll(wrapped);
        }
        return rows;
    }

    private static int logicalVisualRow(
            List<AttributedString> logicalLines, int logicalRow, int column, int width) {
        int boundedRow = Math.max(0, Math.min(logicalRow, logicalLines.size() - 1));
        int visualRow = 0;
        for (int index = 0; index < boundedRow; index++) {
            visualRow += visualRowCount(logicalLines.get(index), width);
        }
        int boundedColumn = Math.max(0, column);
        return visualRow + (boundedColumn == 0 ? 0 : (boundedColumn - 1) / width);
    }

    private static int cursorPosition(
            List<AttributedString> lines, int cursorRow, int cursorColumn, int width) {
        if (cursorRow < 0 || cursorRow >= lines.size()) {
            return endPosition(lines, width);
        }
        return cursorRow * (width + 1) + Math.max(0, Math.min(cursorColumn, width));
    }

    private static int endPosition(List<AttributedString> lines, int width) {
        AttributedString lastLine = lines.get(lines.size() - 1);
        int column = Math.min(lastLine.columnLength(), width);
        return (lines.size() - 1) * (width + 1) + column;
    }

    private static int visualRowCount(AttributedString line, int width) {
        return Math.max(1, line.columnSplitLength(width, true, false).size());
    }

    private static int cursorVisualColumn(int cursorColumn, int width) {
        int boundedColumn = Math.max(0, cursorColumn);
        if (boundedColumn > 0 && boundedColumn % width == 0) {
            return width;
        }
        return boundedColumn % width;
    }

    static int resizedCursorPosition(
            List<AttributedString> lines,
            int cursorPosition,
            int oldWidth,
            int newWidth,
            boolean delayLineWrap) {
        if (lines.isEmpty() || oldWidth <= 0 || newWidth <= 0) {
            return 0;
        }

        int boundedPosition = Math.max(0, cursorPosition);
        int cursorRow = boundedPosition / (oldWidth + 1);
        int cursorColumn = boundedPosition % (oldWidth + 1);
        List<AttributedString> prefixRows = new ArrayList<>();
        int completeRows = Math.min(cursorRow, lines.size());
        prefixRows.addAll(lines.subList(0, completeRows));

        if (cursorRow < lines.size()) {
            AttributedString currentLine = withoutTrailingNewline(lines.get(cursorRow));
            int contentColumns = currentLine.columnLength();
            AttributedStringBuilder currentPrefix = new AttributedStringBuilder()
                    .append(currentLine.columnSubSequence(0, Math.min(cursorColumn, contentColumns)));
            if (cursorColumn > contentColumns) {
                currentPrefix.append(" ".repeat(cursorColumn - contentColumns));
            }
            prefixRows.add(currentPrefix.toAttributedString());
        } else {
            prefixRows.add(AttributedString.EMPTY);
        }

        AttributedString prefix = AttributedString.join(AttributedString.EMPTY, prefixRows);
        List<AttributedString> resizedRows =
                prefix.columnSplitLength(newWidth, true, delayLineWrap);
        if (resizedRows.isEmpty()) {
            return 0;
        }
        int resizedCursorRow = resizedRows.size() - 1;
        int resizedCursorColumn = Math.min(
                resizedRows.get(resizedCursorRow).columnLength(),
                newWidth);
        return resizedCursorRow * (newWidth + 1) + resizedCursorColumn;
    }

    private static AttributedString withoutTrailingNewline(AttributedString line) {
        int length = line.length();
        if (length > 0 && line.charAt(length - 1) == '\n') {
            return line.substring(0, length - 1);
        }
        return line;
    }

    private void clearDynamicView() {
        if (writer == null || display == null) {
            return;
        }
        display.update(new ArrayList<>(), 0);
        display.resetAtCursorOrigin();
        writer.flush();
    }

    private void commitOutput(String text) {
        if (writer == null) {
            return;
        }
        clearDynamicView();
        writer.print(normalizeCommittedOutput(text));
        writer.flush();
        if (display != null) {
            display.resetAtCursorOrigin();
        }
    }

    static String normalizeCommittedOutput(String text) {
        String output = text == null ? "" : text;
        return output.endsWith("\n") || output.endsWith("\r") ? output : output + System.lineSeparator();
    }

    private void restoreTerminal() {
        if (terminal == null) {
            return;
        }
        if (writer != null) {
            try {
                clearDynamicView();
            } catch (RuntimeException ignored) {
                // 继续尝试恢复其余终端状态。
            }
            try {
                if (model != null) {
                    String history = model.dumpHistory();
                    if (history != null && !history.isBlank()) {
                        commitOutput(history);
                    }
                }
            } catch (RuntimeException ignored) {
                // 兜底历史输出失败时仍需恢复光标和终端属性。
            }
            try {
                writer.print("\u001B[?25h");
                writer.flush();
            } catch (RuntimeException ignored) {
                // 终端可能已断开，继续恢复属性并关闭资源。
            }
        }
        try {
            if (originalAttributes != null) {
                terminal.setAttributes(originalAttributes);
            }
        } catch (RuntimeException ignored) {
            // 属性恢复失败时仍继续关闭底层资源。
        }
        try {
            terminal.close();
        } catch (IOException | RuntimeException ignored) {
            // 退出阶段不再向上抛出终端关闭异常。
        }
    }

    record DynamicFrame(
            List<AttributedString> rows,
            int cursorPosition,
            boolean cursorVisible) {
    }

    private static final class DynamicDisplay extends Display {
        private DynamicDisplay(Terminal terminal) {
            super(terminal, false);
            setDelayLineWrap(true);
        }

        @Override
        public void resize(int rows, int columns) {
            int resizedColumns = rows == 0 || columns == 0
                    ? Integer.MAX_VALUE - 1
                    : columns;
            if (this.columns > 0 && this.columns != resizedColumns && !oldLines.isEmpty()) {
                cursorPos = resizedCursorPosition(
                        oldLines,
                        cursorPos,
                        this.columns,
                        resizedColumns,
                        delayLineWrap());
            }
            super.resize(rows, columns);
        }

        private void resetAtCursorOrigin() {
            reset();
            cursorPos = 0;
        }
    }
}
