/*
 * Copyright (c) 2002-2025, the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import org.jline.terminal.Size;
import org.jline.terminal.Terminal;
import org.jline.terminal.impl.AbstractTerminal;
import org.jline.utils.InfoCmp.Capability;

/**
 * Manages a status bar at the bottom of the terminal.
 *
 * <p>
 * The Status class provides functionality for displaying and managing a status bar
 * at the bottom of the terminal. It allows applications to show persistent status
 * information to the user while still using the rest of the terminal for normal
 * input and output.
 * </p>
 *
 * <p>
 * Key features include:
 * </p>
 * <ul>
 *   <li>Support for multiple status lines</li>
 *   <li>Styled text with ANSI colors and attributes</li>
 *   <li>Automatic resizing based on terminal dimensions</li>
 *   <li>Optional border between main display and status area</li>
 *   <li>Ability to temporarily suspend the status display</li>
 * </ul>
 *
 * <p>
 * The status bar is particularly useful for displaying persistent information such as:
 * </p>
 * <ul>
 *   <li>Application mode or state</li>
 *   <li>Current file or context</li>
 *   <li>Key bindings or available commands</li>
 *   <li>Error messages or notifications</li>
 * </ul>
 *
 * <p>
 * This class is used by various JLine components to provide status information
 * to the user without disrupting the main terminal interaction.
 * </p>
 */
public class Status {

    protected final Terminal terminal;
    protected final boolean supported;
    protected boolean suspended = false;
    protected AttributedString borderString;
    protected int border = 0;
    protected Display display;
    protected List<AttributedString> lines = Collections.emptyList();
    protected int scrollRegion;

    private static final int MIN_CONTENT_ROWS = 2;
    // Status rows drawn by the last update, so a shorter status can clear them
    private int drawnLines;

    public static Status getStatus(Terminal terminal) {
        return getStatus(terminal, true);
    }

    public static Optional<Status> getExistingStatus(Terminal terminal) {
        return Optional.ofNullable(getStatus(terminal, false));
    }

    public static Status getStatus(Terminal terminal, boolean create) {
        return terminal instanceof AbstractTerminal ? ((AbstractTerminal) terminal).getStatus(create) : null;
    }

    @SuppressWarnings("this-escape")
    public Status(Terminal terminal) {
        this.terminal = Objects.requireNonNull(terminal, "terminal can not be null");
        this.supported = terminal.getStringCapability(Capability.change_scroll_region) != null
                && terminal.getStringCapability(Capability.save_cursor) != null
                && terminal.getStringCapability(Capability.restore_cursor) != null
                && terminal.getStringCapability(Capability.cursor_address) != null
                && isValid(terminal.getSize());
        if (supported) {
            display = new MovingCursorDisplay(terminal);
            resize();
            display.reset();
            scrollRegion = display.rows - 1;
        }
    }

    private boolean isValid(Size size) {
        return size.getRows() > 0 && size.getRows() < 1000 && size.getColumns() > 0 && size.getColumns() < 1000;
    }

    public synchronized void close() {
        if (supported) {
            puts(Capability.save_cursor);
            // Erase the status rows so whatever runs next (e.g. the shell)
            // does not print into a stale status bar
            for (int row = display.rows - drawnLines; row < display.rows; row++) {
                puts(Capability.cursor_address, row, 0);
                puts(Capability.clr_eol);
            }
            drawnLines = 0;
            drawnContent = null;
            puts(Capability.change_scroll_region, 0, display.rows - 1);
            puts(Capability.restore_cursor);
            emit(true);
        }
    }

    public void setBorder(boolean border) {
        this.border = border ? 1 : 0;
    }

    public void resize() {
        resize(terminal.getSize());
    }

    public synchronized void resize(Size size) {
        if (supported && isValid(size)) {
            int oldRows = display.rows;
            int oldColumns = display.columns;

            display.resize(size.getRows(), size.getColumns());

            // Only process if the character grid size actually changed
            if (display.rows != oldRows || display.columns != oldColumns) {
                int oldScrollRegion = scrollRegion;
                display.reset();
                drawnLines = 0;
                drawnContent = null;
                int newRows = display.rows;

                // Reset the scroll region to full height, then let
                // redraw() -> update() shrink it via the growing branch,
                // which properly scrolls content up and adjusts the cursor.
                // The reset must be explicit: tmux only resets the region
                // when the height changes, so after a width-only resize the
                // old region is still active, the growing branch's newlines
                // on the bottom row scroll nothing, and its compensating
                // cursor-up strands the cursor above the prompt.
                puts(Capability.save_cursor);
                puts(Capability.change_scroll_region, 0, newRows - 1);
                puts(Capability.restore_cursor);
                int effectiveLines = size(lines);

                // Clear old status bar remnants. The status rows are padded
                // to the full old width, so the terminal re-wraps them on
                // resize: a shrink spreads each over several rows, a widen
                // joins them. Either way they can land anywhere below the
                // cursor, not just in the rows the status bar will occupy.
                // Everything below the cursor is status remnant (the cursor
                // sits at the end of the content area), so clear from the
                // cursor to the end of the screen; the redraw below and the
                // reader's redisplay repaint what belongs there.
                if (effectiveLines > 0) {
                    puts(Capability.clr_eos);
                }

                scrollRegion = newRows - 1;

                // Hold redraw()'s output so the region change and the new
                // status rows go out together in one write
                deferEmit = true;
                try {
                    redraw();
                } finally {
                    deferEmit = false;
                }
                emit(true);
            } else if (drawnLines > 0) {
                // Same grid size, but a resize signal still means the
                // terminal may have reset the scroll region: tmux does on
                // every resize, including a zoom that ends at the starting
                // size. Without the region, output scrolls the status rows
                // too and leaves copies of them in the content area. The
                // rows themselves are intact, so restoring the region is
                // enough.
                reassertScrollRegion();
                emit(true);
            }
        }
    }

    /**
     * Sends the current scroll region again. The terminal can lose it
     * without Status seeing why (tmux resets it on every resize, and a
     * resize signal can arrive late, be coalesced, or come while no reader
     * handles it). With the region lost, output scrolls the status rows
     * along with the content and leaves copies of them above the bar, and
     * nothing would ever send it again: the region is otherwise only sent
     * when its size changes. A few bytes per drawing update make the bar
     * heal the next time its content changes.
     */
    private void reassertScrollRegion() {
        puts(Capability.save_cursor);
        puts(Capability.change_scroll_region, 0, scrollRegion);
        puts(Capability.restore_cursor);
    }

    public synchronized void reset() {
        if (supported) {
            display.reset();
            drawnLines = 0;
            drawnContent = null;
            scrollRegion = display.rows;
            puts(Capability.change_scroll_region, 0, scrollRegion);
            emit(false);
        }
    }

    public synchronized void redraw() {
        if (suspended) {
            return;
        }
        update(lines);
    }

    public void hide() {
        update(Collections.emptyList());
    }

    public void update(List<AttributedString> lines) {
        update(lines, true);
    }

    private final AttributedString ellipsis =
            new AttributedStringBuilder().append("…", AttributedStyle.INVERSE).toAttributedString();

    /**
     * Returns <code>true</code> if the cursor may be misplaced and should
     * be updated.
     */
    public synchronized void update(List<AttributedString> lines, boolean flush) {
        if (!supported) {
            return;
        }
        this.lines = new ArrayList<>(lines);
        if (suspended) {
            return;
        }

        // A resize can go unobserved (WINCH is only handled while a
        // LineReader is in readLine), leaving the display at a stale width:
        // full-width padded lines then fail to wrap and run together on one
        // row. Resync first; resize() redraws this.lines at the new size.
        Size size = terminal.getSize();
        if (isValid(size) && (size.getRows() != display.rows || size.getColumns() != display.columns)) {
            resize(size);
            return;
        }

        lines = capLines(lines, display.rows);
        // add border
        int rows = display.rows;
        int columns = display.columns;
        if (border == 1 && !lines.isEmpty() && rows > 1) {
            lines.add(0, getBorderString(Math.max(1, columns - 1)));
        }
        // Trim lines so they stop short of the last column, and do not pad
        // them: rows are cleared before drawing instead. Padding cells and
        // writes to the last column are real content to the terminal, which
        // re-wraps them on resize (a shrink spreads each row over several,
        // pushing the excess into scrollback; a widen joins rows that
        // auto-wrapped), leaving remnants no redraw can reach.
        int maxWidth = Math.max(1, columns - 1);
        for (int i = 0; i < lines.size(); i++) {
            AttributedString str = lines.get(i);
            if (str.columnLength() > maxWidth) {
                str = new AttributedStringBuilder(maxWidth)
                        .append(str.columnSubSequence(0, maxWidth - ellipsis.columnLength()))
                        .append(ellipsis)
                        .toAttributedString();
            }
            lines.set(i, str);
        }

        // Rows identical to what is on screen need no output. The reader
        // redraws the status after every keystroke and printAbove; each
        // rewrite is output that may still be in flight when the terminal
        // resizes, and its absolute row moves then land on the new grid and
        // paint over the content there. Clearing the screen (reset()) and
        // resizing forget what was drawn, so those always redraw.
        if (lines.equals(drawnContent) && display.rows - 1 - lines.size() == scrollRegion) {
            emit(flush);
            return;
        }

        int newScrollRegion = display.rows - 1 - lines.size();
        // Update the scroll region if needed.
        // Note that settings the scroll region usually moves the cursor, so we need to get ready for that.
        if (newScrollRegion < scrollRegion) {
            // Make room for the larger status bar below the cursor. Index
            // (ESC D) down from the cursor once per added row: it scrolls
            // the region only when the cursor reaches its bottom, so content
            // scrolls just as far as needed, and it keeps the column. Moving
            // back up then always lands on the cursor's original line.
            // Scrolling from the bottom row instead scrolled unconditionally;
            // with the cursor near the top that pushed the cursor's own line
            // into scrollback, and the compensating cursor-up stuck at the
            // top margin, so the prompt was redrawn on a new line and its
            // old copy stayed in scrollback.
            int grow = scrollRegion - newScrollRegion;
            for (int i = 0; i < grow; i++) {
                out.append("\033D");
            }
            for (int i = 0; i < grow; i++) {
                puts(Capability.cursor_up);
            }
            puts(Capability.save_cursor);
            puts(Capability.change_scroll_region, 0, newScrollRegion);
            puts(Capability.restore_cursor);
            scrollRegion = newScrollRegion;
        } else if (newScrollRegion > scrollRegion) {
            puts(Capability.save_cursor);
            puts(Capability.change_scroll_region, 0, newScrollRegion);
            puts(Capability.restore_cursor);
            scrollRegion = newScrollRegion;
        } else {
            reassertScrollRegion();
        }

        // Clear every row the old or new status occupies, then draw each
        // line at its row. Rows are addressed directly rather than through
        // Display, which reaches the next row by writing up to the last
        // column and letting the terminal auto-wrap: that leaves the rows
        // flagged as wrapped, so the terminal re-wraps the status bar on
        // resize. Clearing instead of padding keeps unused cells empty.
        int toClear = Math.max(drawnLines, lines.size());
        if (toClear > 0) {
            puts(Capability.save_cursor);
            for (int row = display.rows - toClear; row < display.rows; row++) {
                puts(Capability.cursor_address, row, 0);
                puts(Capability.clr_eol);
                int i = row - (display.rows - lines.size());
                if (i >= 0) {
                    out.append(lines.get(i).toAnsi(terminal));
                }
            }
            puts(Capability.restore_cursor);
        }
        drawnLines = lines.size();
        drawnContent = new ArrayList<>(lines);
        emit(flush);
    }

    private AttributedString getBorderString(int columns) {
        if (borderString == null || borderString.length() != columns) {
            char borderChar = '─';
            AttributedStringBuilder bb = new AttributedStringBuilder();
            for (int i = 0; i < columns; i++) {
                bb.append(borderChar);
            }
            borderString = bb.toAttributedString();
        }
        return borderString;
    }

    /**
     * The {@code suspend} method is used when a full-screen.
     * If the status was not already suspended, the lines
     * used by the status are cleared during this call.
     */
    public synchronized void suspend() {
        if (!suspended) {
            suspended = true;
        }
    }

    /**
     * The {@code restore()} call is the opposite of {@code suspend()} and
     * will make the status bar be updated again.
     * If the status was suspended, the lines
     * used by the status will be drawn during this call.
     */
    public synchronized void restore() {
        if (suspended) {
            suspended = false;
            update(this.lines);
        }
    }

    public int size() {
        return size(this.lines);
    }

    private int size(List<?> lines) {
        int l = lines.size();
        if (l == 0 || maxContentLines(display != null ? display.rows : 0) <= 0) {
            return 0;
        }
        return Math.min(l, maxContentLines(display.rows)) + border;
    }

    /**
     * Rows the status lines may use (excluding the border). Two rows stay
     * free for content, so the prompt and the line above it remain visible:
     * a status taller than the terminal would otherwise be drawn over the
     * prompt row and leave the reader with no rows of its own.
     */
    private int maxContentLines(int rows) {
        return rows - MIN_CONTENT_ROWS - border;
    }

    /**
     * Returns a copy of lines that fits the terminal height. When it does
     * not fit, the last visible row reports how many lines were left out.
     */
    private List<AttributedString> capLines(List<AttributedString> lines, int rows) {
        int max = maxContentLines(rows);
        if (max <= 0) {
            return new ArrayList<>();
        }
        if (lines.size() <= max) {
            return new ArrayList<>(lines);
        }
        List<AttributedString> capped = new ArrayList<>(lines.subList(0, max - 1));
        int hidden = lines.size() - (max - 1);
        capped.add(new AttributedString("… " + hidden + " more", AttributedStyle.DEFAULT.faint()));
        return capped;
    }

    @Override
    public String toString() {
        return "Status[" + "supported=" + supported + ']';
    }

    // Pending output of the current operation. Status is drawn from
    // background threads while a LineReader may be echoing input on another;
    // writing a whole operation in one write() keeps the reader's output from
    // landing between a cursor move and the text drawn there.
    private final StringBuilder out = new StringBuilder();

    private void puts(Capability capability, Object... params) {
        String str = terminal.getStringCapability(capability);
        if (str != null) {
            Curses.tputs(out, str, params);
        }
    }

    // The rows last drawn, or null when the screen no longer shows them
    private List<AttributedString> drawnContent;

    // Set while resize() redraws, so its output is written once at the end
    private boolean deferEmit;

    private void emit(boolean flush) {
        if (deferEmit) {
            return;
        }
        if (out.length() > 0) {
            terminal.writer().write(out.toString());
            out.setLength(0);
        }
        if (flush) {
            terminal.flush();
        }
    }

    static class MovingCursorDisplay extends Display {
        protected int firstLine;

        public MovingCursorDisplay(Terminal terminal) {
            super(terminal, false);
        }

        @Override
        public void update(List<AttributedString> newLines, int targetCursorPos, boolean flush) {
            cursorPos = -1;
            firstLine = rows - newLines.size();
            super.update(newLines, targetCursorPos, flush);
            if (cursorPos != -1) {
                terminal.puts(Capability.restore_cursor);
                if (flush) {
                    terminal.flush();
                }
            }
        }

        @Override
        protected void moveVisualCursorTo(int targetPos, List<AttributedString> newLines) {
            initCursor();
            super.moveVisualCursorTo(targetPos, newLines);
        }

        @Override
        protected int moveVisualCursorTo(int i1) {
            initCursor();
            return super.moveVisualCursorTo(i1);
        }

        void initCursor() {
            if (cursorPos == -1) {
                terminal.puts(Capability.save_cursor);
                terminal.puts(Capability.cursor_address, firstLine, 0);
                cursorPos = 0;
            }
        }
    }
}
