package com.mewcode.tui.tea;

import org.jline.utils.NonBlockingReader;
import org.jline.utils.AttributedString;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProgramTest {

    @Test
    void readsDelayedArrowFinalCharacterAsOneKeyPress() throws Exception {
        ScriptedReader reader = new ScriptedReader('[', NonBlockingReader.READ_EXPIRED, 'A');

        KeyPressMessage keyPress = Program.parseKey(reader, 27);

        assertEquals(Key.UP, keyPress.key());
        assertEquals("", keyPress.text());
        assertEquals(0, reader.remainingCharacterCount());
    }

    @Test
    void mapsAllArrowDirectionsWithoutLeakingText() throws Exception {
        assertEquals(Key.DOWN, Program.parseKey(new ScriptedReader('[', 'B'), 27).key());
        assertEquals(Key.LEFT, Program.parseKey(new ScriptedReader('[', 'D'), 27).key());
        assertEquals(Key.RIGHT, Program.parseKey(new ScriptedReader('[', 'C'), 27).key());
    }

    @Test
    void mapsPageNavigationEscapeSequences() throws Exception {
        assertEquals(Key.PAGE_UP, Program.parseKey(new ScriptedReader('[', '5', '~'), 27).key());
        assertEquals(Key.PAGE_DOWN, Program.parseKey(new ScriptedReader('[', '6', '~'), 27).key());
    }

    @Test
    void mapsTabAsItsOwnKey() throws Exception {
        assertEquals(Key.TAB, Program.parseKey(new ScriptedReader(), 9).key());
    }

    @Test
    void mapsCtrlJToMultilineInput() throws Exception {
        assertEquals(Key.ALT_ENTER, Program.parseKey(new ScriptedReader(), 10).key());
    }

    @Test
    void normalizesCommittedOutputToExactlyOneTrailingLineBreak() {
        String lineBreak = System.lineSeparator();

        assertEquals(lineBreak, Program.normalizeCommittedOutput(null));
        assertEquals(lineBreak, Program.normalizeCommittedOutput(""));
        assertEquals("line" + lineBreak, Program.normalizeCommittedOutput("line"));
        assertEquals("line\n", Program.normalizeCommittedOutput("line\n"));
    }

    @Test
    void rendersOnlyTheCurrentDynamicView() {
        Program.DynamicFrame frame = Program.renderDynamicFrame(
                "dynamic one\ndynamic two",
                80,
                5,
                -1,
                0,
                -1);

        assertEquals(List.of("dynamic one", "dynamic two"), plainRows(frame));
        assertFalse(plainRows(frame).contains("permanent history"));
    }

    @Test
    void keepsHardLineBreaksForDisplayResize() {
        Program.DynamicFrame frame = Program.renderDynamicFrame(
                "first\nsecond\nthird",
                80,
                5,
                -1,
                0,
                -1);

        assertEquals(List.of("first\n", "second\n", "third"), displayRows(frame));
    }

    @Test
    void wrapsAnsiAndWideCharactersByTerminalColumns() {
        Program.DynamicFrame frame = Program.renderDynamicFrame(
                "\u001B[31m红色\u001B[0m\n中文测试",
                4,
                4,
                -1,
                0,
                -1);

        assertEquals(List.of("红色", "中文", "测试"), plainRows(frame));
    }

    @Test
    void positionsTheCursorAfterMultilineWrapping() {
        Program.DynamicFrame frame = Program.renderDynamicFrame(
                "top\nabcdef\nend",
                4,
                3,
                1,
                5,
                -1);

        assertEquals(List.of("abcd", "ef", "end"), plainRows(frame));
        assertTrue(frame.cursorVisible());
        assertEquals(6, frame.cursorPosition());
    }

    @Test
    void keepsAnExactWidthCursorAtTheEndOfTheRenderedRow() {
        Program.DynamicFrame frame = Program.renderDynamicFrame(
                "1234",
                4,
                1,
                0,
                4,
                -1);

        assertEquals(List.of("1234"), plainRows(frame));
        assertTrue(frame.cursorVisible());
        assertEquals(4, frame.cursorPosition());
    }

    @Test
    void keepsTheAnchorVisibleInATinyViewport() {
        Program.DynamicFrame frame = Program.renderDynamicFrame(
                "first\nsecond\nselected\nlast",
                20,
                1,
                -1,
                0,
                2);

        assertEquals(List.of("selected"), plainRows(frame));
        assertFalse(frame.cursorVisible());
    }

    @Test
    void cursorTakesPriorityAndKeepsTheBottomInputVisible() {
        assertEquals(7, Program.dynamicWindowStart(10, 3, 9, 1));
        assertEquals(0, Program.dynamicWindowStart(10, 3, -1, 1));
    }

    @Test
    void repositionsTheDisplayCursorWhenTheTerminalGetsWider() {
        List<AttributedString> rows = List.of(
                new AttributedString("rule\n"),
                new AttributedString("prompt\n"),
                new AttributedString(">"));

        int resized = Program.resizedCursorPosition(rows, 2 * 21 + 1, 20, 40, true);

        assertEquals(2 * 41 + 1, resized);
    }

    @Test
    void repositionsTheDisplayCursorWhenTheTerminalGetsNarrower() {
        List<AttributedString> rows = List.of(
                new AttributedString("abcdefgh\n"),
                new AttributedString("prompt\n"),
                new AttributedString(">"));

        int resized = Program.resizedCursorPosition(rows, 2 * 9 + 1, 8, 4, true);

        assertEquals(4 * 5 + 1, resized);
    }

    private static List<String> plainRows(Program.DynamicFrame frame) {
        return displayRows(frame).stream()
                .map(row -> row.endsWith("\n") ? row.substring(0, row.length() - 1) : row)
                .toList();
    }

    private static List<String> displayRows(Program.DynamicFrame frame) {
        return frame.rows().stream().map(AttributedString::toString).toList();
    }

    private static final class ScriptedReader extends NonBlockingReader {
        private final Deque<Integer> characters = new ArrayDeque<>();

        private ScriptedReader(int... characters) {
            for (int character : characters) {
                this.characters.addLast(character);
            }
        }

        @Override
        public int readBuffered(char[] buffer, int offset, int length, long timeout) {
            return 0;
        }

        @Override
        protected int read(long timeout, boolean peek) throws IOException {
            if (characters.isEmpty()) {
                return READ_EXPIRED;
            }
            int character = characters.removeFirst();
            if (peek) {
                characters.addFirst(character);
            }
            return character;
        }

        @Override
        public void close() {
        }

        private int remainingCharacterCount() {
            return characters.size();
        }
    }
}
