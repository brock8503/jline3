/*
 * Copyright (c) 2002-2025, the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.utils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.jline.terminal.Size;
import org.jline.terminal.Terminal;
import org.jline.utils.DisplayTest.VirtualTerminal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class StatusTest {

    private static final int COLS = 40;
    private static final int ROWS = 10;

    private String getRow(VirtualTerminal terminal, int row) {
        Size size = terminal.getSize();
        long[] screen = terminal.dump();
        StringBuilder sb = new StringBuilder();
        for (int col = 0; col < size.getColumns(); col++) {
            sb.append((char) screen[col + size.getColumns() * row]);
        }
        return sb.toString();
    }

    private String[] getAllRows(VirtualTerminal terminal) {
        Size size = terminal.getSize();
        String[] rows = new String[size.getRows()];
        for (int i = 0; i < size.getRows(); i++) {
            rows[i] = getRow(terminal, i);
        }
        return rows;
    }

    private List<String> transcript(VirtualTerminal terminal) {
        // Scrollback followed by the screen, trimmed, blank rows dropped
        List<String> out = new java.util.ArrayList<>();
        try {
            java.lang.reflect.Field v = VirtualTerminal.class.getDeclaredField("virtual");
            v.setAccessible(true);
            java.lang.reflect.Field h = ScreenTerminal.class.getDeclaredField("history");
            h.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<long[]> history = (List<long[]>) h.get(v.get(terminal));
            for (long[] row : history) {
                StringBuilder sb = new StringBuilder();
                for (long c : row) {
                    sb.append((char) (c & 0xffff));
                }
                out.add(sb.toString());
            }
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
        out.addAll(Arrays.asList(getAllRows(terminal)));
        List<String> nonBlank = new java.util.ArrayList<>();
        for (String row : out) {
            String t = row.replace('\0', ' ').trim();
            if (!t.isEmpty()) {
                nonBlank.add(t);
            }
        }
        return nonBlank;
    }

    private List<AttributedString> statusLine(String text) {
        return Collections.singletonList(new AttributedString(text));
    }

    @Test
    public void testStatusBarRendersAtBottom() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);

            status.update(statusLine("status line"));
            terminal.flush();

            assertEquals("status line", getRow(terminal, ROWS - 1).trim());
        }
    }

    @Test
    public void testStatusBarWithBorder() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);

            status.setBorder(true);
            status.update(statusLine("status line"));
            terminal.flush();

            // Border row should not be empty
            String borderRow = getRow(terminal, ROWS - 2).trim();
            assertTrue(borderRow.length() > 0, "Expected border row to be non-empty");

            assertEquals("status line", getRow(terminal, ROWS - 1).trim());
        }
    }

    @Test
    public void testStatusBarMultipleLines() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);

            List<AttributedString> lines =
                    Arrays.asList(new AttributedString("line 1"), new AttributedString("line 2"));
            status.update(lines);
            terminal.flush();

            assertEquals("line 1", getRow(terminal, ROWS - 2).trim());
            assertEquals("line 2", getRow(terminal, ROWS - 1).trim());
        }
    }

    @Test
    public void testStatusBarHide() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);

            status.update(statusLine("visible"));
            terminal.flush();
            assertEquals("visible", getRow(terminal, ROWS - 1).trim());

            status.hide();
            terminal.flush();

            assertEquals("", getRow(terminal, ROWS - 1).trim());
        }
    }

    @Test
    public void testVerticalGrowPreservesContent() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(statusLine("my status"));
            terminal.flush();

            assertEquals("my status", getRow(terminal, ROWS - 1).trim());

            // Grow terminal vertically
            int newRows = ROWS + 5;
            terminal.resizeScreen(COLS, newRows);
            status.resize(terminal.getSize());
            status.redraw();
            terminal.flush();

            assertEquals("my status", getRow(terminal, newRows - 1).trim());
        }
    }

    @Test
    public void testVerticalShrinkPreservesContent() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(statusLine("my status"));
            terminal.flush();

            // Shrink terminal vertically
            int newRows = ROWS - 3;
            terminal.resizeScreen(COLS, newRows);
            status.resize(terminal.getSize());
            status.redraw();
            terminal.flush();

            assertEquals("my status", getRow(terminal, newRows - 1).trim());
        }
    }

    @Test
    public void testHorizontalResizePreservesStatus() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(statusLine("my status"));
            terminal.flush();

            // Shrink columns
            int newCols = COLS - 10;
            terminal.resizeScreen(newCols, ROWS);
            status.resize(terminal.getSize());
            status.redraw();
            terminal.flush();

            assertEquals("my status", getRow(terminal, ROWS - 1).trim());
        }
    }

    @Test
    public void testNoOpResizeDoesNotScroll() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(statusLine("status"));
            terminal.flush();

            String[] before = getAllRows(terminal);

            // Resize to the same size (no-op)
            status.resize(terminal.getSize());
            status.redraw();
            terminal.flush();

            String[] after = getAllRows(terminal);
            for (int i = 0; i < ROWS; i++) {
                assertEquals(before[i], after[i], "Row " + i + " should not change on no-op resize");
            }
        }
    }

    @Test
    public void testSuspendAndRestore() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(statusLine("visible"));
            terminal.flush();
            assertEquals("visible", getRow(terminal, ROWS - 1).trim());

            // Suspend prevents updates
            status.suspend();
            status.update(statusLine("updated while suspended"));
            terminal.flush();

            // Restore redraws with last-set content
            status.restore();
            terminal.flush();
            assertEquals("updated while suspended", getRow(terminal, ROWS - 1).trim());
        }
    }

    @Test
    public void testStatusUpdateChangesContent() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);

            status.update(statusLine("first"));
            terminal.flush();
            assertEquals("first", getRow(terminal, ROWS - 1).trim());

            status.update(statusLine("second"));
            terminal.flush();
            assertEquals("second", getRow(terminal, ROWS - 1).trim());
        }
    }

    @Test
    public void testUpdateAfterUnobservedWidenKeepsLinesOnSeparateRows() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(Arrays.asList(new AttributedString("first"), new AttributedString("second")));
            terminal.flush();

            // The terminal widens while nobody is listening for WINCH (e.g. the
            // LineReader is not in readLine), so Status is never told.
            int newCols = COLS * 2;
            terminal.resizeScreen(newCols, ROWS);

            status.update(Arrays.asList(new AttributedString("third"), new AttributedString("fourth")));
            terminal.flush();

            assertEquals("third", getRow(terminal, ROWS - 2).trim());
            assertEquals("fourth", getRow(terminal, ROWS - 1).trim());
        }
    }

    @Test
    public void testWidthOnlyResizeKeepsCursorOnPromptRow() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(Arrays.asList(new AttributedString("s1"), new AttributedString("s2")));
            terminal.writer().print("c0\r\nc1\r\nc2\r\nc3\r\n");
            terminal.flush();

            // Like tmux, the virtual terminal keeps the scroll region when
            // only the width changes, so newlines on the bottom row do not
            // scroll the content area.
            terminal.resizeScreen(COLS * 2, ROWS);
            status.resize(terminal.getSize());
            terminal.writer().print("PROMPT");
            terminal.flush();

            // Content may scroll into scrollback to make room for the status
            // bar, but nothing may be lost, overwritten or reordered.
            assertEquals(Arrays.asList("c0", "c1", "c2", "c3", "PROMPT", "s1", "s2"), transcript(terminal));
            String[] rows = getAllRows(terminal);
            assertEquals("s1", rows[ROWS - 2].trim());
            assertEquals("s2", rows[ROWS - 1].trim());
        }
    }

    @Test
    public void testResizeClearsReflowedStatusRemnants() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(Arrays.asList(new AttributedString("s1"), new AttributedString("s2")));
            terminal.writer().print("c0\r\nc1\r\nPROMPT");
            terminal.flush();

            // Shrinking makes the terminal re-wrap the full-width padded
            // status rows into more rows than before, so remnants land
            // above the rows the status bar will occupy. The virtual
            // terminal does not reflow, so simulate where tmux leaves them.
            terminal.resizeScreen(COLS / 2, ROWS);
            terminal.writer().print("\0337\033[5;1HREMNANT-A\033[7;1HREMNANT-B\0338");
            terminal.flush();

            status.resize(terminal.getSize());
            terminal.flush();

            String screen = String.join("|", getAllRows(terminal));
            assertTrue(!screen.contains("REMNANT"), "remnants left behind: " + screen);
            assertEquals(Arrays.asList("c0", "c1", "PROMPT", "s1", "s2"), transcript(terminal));
            assertEquals("s1", getRow(terminal, ROWS - 2).trim());
            assertEquals("s2", getRow(terminal, ROWS - 1).trim());
        }
    }

    @Test
    public void testStatusTallerThanTerminalIsCappedAndKeepsPromptRow() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            List<AttributedString> many = new java.util.ArrayList<>();
            for (int i = 1; i <= 15; i++) {
                many.add(new AttributedString("e" + i));
            }
            status.update(many);
            terminal.writer().print("PROMPT");
            terminal.flush();

            // Two rows stay free for content: the prompt and one more line.
            int max = ROWS - 2;
            assertEquals(max, status.size());
            String[] rows = getAllRows(terminal);
            String screen = String.join("|", rows);
            assertTrue(screen.contains("PROMPT"), "prompt row overwritten: " + screen);
            assertEquals("e1", rows[ROWS - max].trim());
            assertEquals("e" + (max - 1), rows[ROWS - 2].trim());
            assertEquals("… " + (15 - (max - 1)) + " more", rows[ROWS - 1].trim());
        }
    }

    @Test
    public void testStatusRowsAreNotPaddedWithSpaces() throws IOException {
        // Padding cells are real content to the terminal: on a shrink it
        // re-wraps them into extra rows and pushes those into scrollback,
        // out of reach of any cleanup. Rows must be cleared, not padded.
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        try (org.jline.terminal.impl.ExternalTerminal terminal = new org.jline.terminal.impl.ExternalTerminal(
                "test", "xterm", new java.io.ByteArrayInputStream(new byte[0]), out, StandardCharsets.UTF_8)) {
            terminal.setSize(new Size(COLS, ROWS));
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(statusLine("short"));
            terminal.flush();
            String written = new String(out.toByteArray(), StandardCharsets.UTF_8);
            assertTrue(written.contains("short"), "status not drawn: " + written);
            assertTrue(!written.contains("short   "), "status row padded with spaces: " + written);
        }
    }

    @Test
    public void testUnchangedStatusIsNotRedrawn() throws IOException {
        // The reader redraws the status after every keystroke and every
        // printAbove. Rewriting identical rows is not free: output still in
        // flight when the terminal resizes is applied to the new grid, and
        // its absolute row moves then paint over the content there.
        final java.util.List<String> writes = new java.util.ArrayList<>();
        java.io.Writer recorder = new java.io.Writer() {
            @Override
            public void write(char[] cbuf, int off, int len) {
                writes.add(new String(cbuf, off, len));
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        final java.io.PrintWriter writer = new java.io.PrintWriter(recorder);
        try (org.jline.terminal.impl.ExternalTerminal terminal =
                new org.jline.terminal.impl.ExternalTerminal(
                        "test",
                        "xterm",
                        new java.io.ByteArrayInputStream(new byte[0]),
                        new java.io.ByteArrayOutputStream(),
                        StandardCharsets.UTF_8) {
                    @Override
                    public java.io.PrintWriter writer() {
                        return writer;
                    }
                }) {
            terminal.setSize(new Size(COLS, ROWS));
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(statusLine("same"));

            writes.clear();
            status.update(statusLine("same"));
            status.redraw();
            assertEquals(0, writes.size(), "unchanged status redrawn: " + writes);

            status.update(statusLine("changed"));
            assertEquals(1, writes.size(), "changed status not drawn: " + writes);

            // reset() is called after the screen is cleared: draw again
            writes.clear();
            status.reset();
            writes.clear();
            status.update(statusLine("changed"));
            assertEquals(1, writes.size(), "status not redrawn after reset: " + writes);
        }
    }

    @Test
    public void testEachStatusOperationIsWrittenInOneWrite() throws IOException {
        // The status is redrawn from background threads while the reader
        // echoes input on its own thread. Each write() is atomic, so every
        // status operation must go out in a single write; otherwise reader
        // output lands between a cursor move and the status text and the
        // status is drawn into the prompt row.
        final java.util.List<String> writes = new java.util.ArrayList<>();
        java.io.Writer recorder = new java.io.Writer() {
            @Override
            public void write(char[] cbuf, int off, int len) {
                writes.add(new String(cbuf, off, len));
            }

            @Override
            public void flush() {}

            @Override
            public void close() {}
        };
        final java.io.PrintWriter writer = new java.io.PrintWriter(recorder);
        try (org.jline.terminal.impl.ExternalTerminal terminal =
                new org.jline.terminal.impl.ExternalTerminal(
                        "test",
                        "xterm",
                        new java.io.ByteArrayInputStream(new byte[0]),
                        new java.io.ByteArrayOutputStream(),
                        StandardCharsets.UTF_8) {
                    @Override
                    public java.io.PrintWriter writer() {
                        return writer;
                    }
                }) {
            terminal.setSize(new Size(COLS, ROWS));
            Status status = Status.getStatus(terminal);
            assertNotNull(status);

            writes.clear();
            status.update(Arrays.asList(new AttributedString("first"), new AttributedString("second")));
            assertEquals(1, writes.size(), "update split into writes: " + writes);

            writes.clear();
            status.update(statusLine("third"));
            assertEquals(1, writes.size(), "shrinking update split into writes: " + writes);

            writes.clear();
            terminal.setSize(new Size(COLS - 5, ROWS));
            status.resize(terminal.getSize());
            assertEquals(1, writes.size(), "resize split into writes: " + writes);

            writes.clear();
            status.close();
            assertEquals(1, writes.size(), "close split into writes: " + writes);
        }
    }

    @Test
    public void testLongStatusLineStopsShortOfLastColumn() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            // Writing the last column leaves the row flagged as wrapped, so
            // the terminal joins it with the next row on a widen.
            StringBuilder longLine = new StringBuilder();
            for (int i = 0; i < COLS + 10; i++) {
                longLine.append('x');
            }
            status.update(statusLine(longLine.toString()));
            terminal.flush();
            String row = getRow(terminal, ROWS - 1);
            assertEquals(' ', row.charAt(COLS - 1), "last column written: " + row);
            assertTrue(row.trim().endsWith("…"), "truncation not marked: " + row);
        }
    }

    @Test
    public void testShorterUpdateClearsLongerPreviousLine() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(Arrays.asList(new AttributedString("a much longer first line"), new AttributedString("two")));
            terminal.flush();
            status.update(Arrays.asList(new AttributedString("a"), new AttributedString("b")));
            terminal.flush();
            assertEquals("a", getRow(terminal, ROWS - 2).trim());
            assertEquals("b", getRow(terminal, ROWS - 1).trim());
        }
    }

    @Test
    public void testCloseErasesStatusRows() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(Arrays.asList(new AttributedString("s1"), new AttributedString("s2")));
            terminal.writer().print("content");
            terminal.flush();

            // Whatever runs after the application (e.g. the shell) must not
            // print into a stale status bar
            status.close();
            terminal.flush();

            assertEquals("", getRow(terminal, ROWS - 2).replace('\0', ' ').trim());
            assertEquals("", getRow(terminal, ROWS - 1).replace('\0', ' ').trim());
            assertEquals("content", getRow(terminal, 0).trim());
        }
    }

    @Test
    public void testResizeDoesNotScrollWhenThereIsRoomAboveStatus() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            terminal.writer().print("\033[H\033[2Jc0\r\nPROMPT");
            terminal.flush();
            status.update(Arrays.asList(new AttributedString("s1"), new AttributedString("s2")));
            terminal.flush();

            // Repeated resizes with blank rows between the prompt and the
            // status bar must neither scroll content into scrollback nor
            // leave copies of the prompt row behind.
            for (int cols : new int[] {COLS + 10, COLS + 20, COLS}) {
                terminal.resizeScreen(cols, ROWS);
                status.resize(terminal.getSize());
                terminal.flush();
            }
            terminal.writer().print("!");
            terminal.flush();

            assertEquals(Arrays.asList("c0", "PROMPT!", "s1", "s2"), transcript(terminal));
            assertEquals("c0", getRow(terminal, 0).trim());
            assertEquals("PROMPT!", getRow(terminal, 1).trim());
        }
    }

    @Test
    public void testSameSizeResizeRestoresScrollRegionResetByTerminal() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            terminal.writer().print("\033[H\033[2J");
            terminal.flush();
            status.update(Arrays.asList(new AttributedString("s1"), new AttributedString("s2")));
            terminal.flush();

            // tmux resets the scroll region on every resize, even a zoom
            // that ends at the size the pane started with
            terminal.writer().print("\0337\033[r\0338");
            terminal.flush();
            status.resize(terminal.getSize());
            terminal.flush();

            // Output at the bottom of the content area must scroll only
            // the content, never the status rows
            terminal.writer().print("\033[" + (ROWS - 2) + ";1H");
            for (int i = 0; i < 3; i++) {
                terminal.writer().print("line" + i + "\r\n");
            }
            terminal.flush();

            assertEquals("s1", getRow(terminal, ROWS - 2).trim());
            assertEquals("s2", getRow(terminal, ROWS - 1).trim());
            assertEquals(Arrays.asList("line0", "line1", "line2", "s1", "s2"), transcript(terminal));
        }
    }

    @Test
    public void testUpdateRestoresScrollRegionLostWithoutAResize() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            terminal.writer().print("\033[H\033[2J");
            terminal.flush();
            status.update(Arrays.asList(new AttributedString("s1"), new AttributedString("s2")));
            terminal.flush();

            // The region is lost with no signal Status could see; the next
            // change of the status content must restore it
            terminal.writer().print("\0337\033[r\0338");
            terminal.flush();
            status.update(Arrays.asList(new AttributedString("t1"), new AttributedString("s2")));
            terminal.flush();

            terminal.writer().print("\033[" + (ROWS - 2) + ";1H");
            for (int i = 0; i < 3; i++) {
                terminal.writer().print("line" + i + "\r\n");
            }
            terminal.flush();

            assertEquals("t1", getRow(terminal, ROWS - 2).trim());
            assertEquals("s2", getRow(terminal, ROWS - 1).trim());
            assertEquals(Arrays.asList("line0", "line1", "line2", "t1", "s2"), transcript(terminal));
        }
    }

    @Test
    public void testWinchSignalTriggersResize() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);
            status.update(statusLine("my status"));
            terminal.flush();

            assertEquals("my status", getRow(terminal, ROWS - 1).trim());

            // Simulate resize and WINCH signal
            int newRows = ROWS + 3;
            terminal.resizeScreen(COLS, newRows);
            terminal.raise(Terminal.Signal.WINCH);
            status.redraw();
            terminal.flush();

            assertEquals("my status", getRow(terminal, newRows - 1).trim());
        }
    }

    @Test
    public void testStatusLineTruncation() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, 20, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);

            status.update(statusLine("this is a very long status line that exceeds width"));
            terminal.flush();

            String lastRow = getRow(terminal, ROWS - 1);
            assertEquals(20, lastRow.length());
            // The last column stays empty so the row is never flagged as wrapped
            assertTrue(lastRow.endsWith("… "), "Expected ellipsis before the last column, got: " + lastRow);
        }
    }

    @Test
    public void testGrowThenShrinkStatusLines() throws IOException {
        try (VirtualTerminal terminal = new VirtualTerminal("test", "xterm", StandardCharsets.UTF_8, COLS, ROWS)) {
            Status status = Status.getStatus(terminal);
            assertNotNull(status);

            // Start with 2 lines
            List<AttributedString> twoLines =
                    Arrays.asList(new AttributedString("line 1"), new AttributedString("line 2"));
            status.update(twoLines);
            terminal.flush();
            assertEquals("line 1", getRow(terminal, ROWS - 2).trim());
            assertEquals("line 2", getRow(terminal, ROWS - 1).trim());

            // Shrink to 1 line
            status.update(statusLine("only line"));
            terminal.flush();
            assertEquals("only line", getRow(terminal, ROWS - 1).trim());

            // The row previously used by "line 1" should be cleared
            assertEquals("", getRow(terminal, ROWS - 2).trim());
        }
    }
}
