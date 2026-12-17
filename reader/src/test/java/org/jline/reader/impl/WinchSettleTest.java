/*
 * Copyright (c) 2026, the original author(s).
 *
 * This software is distributable under the BSD license. See the terms of the
 * BSD license in the documentation provided with this software.
 *
 * https://opensource.org/licenses/BSD-3-Clause
 */
package org.jline.reader.impl;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;

import org.jline.terminal.Size;
import org.jline.terminal.Terminal.Signal;
import org.jline.terminal.impl.ExternalTerminal;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class WinchSettleTest {

    /** Reports a scripted sequence of sizes, then the last one forever. */
    static class BouncingTerminal extends ExternalTerminal {
        final Deque<Size> sizes = new ArrayDeque<>();

        BouncingTerminal(ByteArrayOutputStream out) throws IOException {
            super("bounce", "xterm", new ByteArrayInputStream(new byte[0]), out, StandardCharsets.UTF_8);
        }

        @Override
        public Size getSize() {
            if (sizes == null || sizes.isEmpty()) {
                return super.getSize();
            }
            return sizes.size() > 1 ? sizes.poll() : sizes.peek();
        }

        @Override
        public Size getBufferSize() {
            return getSize();
        }
    }

    @Test
    public void winchDuringABounceBackToTheSameSizeDoesNothing() throws IOException {
        // A pane briefly reports its previous size right after a resize
        // (seen with tmux zoom). Acting on that reading redraws the prompt
        // and status for a size the terminal no longer has, scrolling and
        // clearing content; the handler must act on the settled size.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (BouncingTerminal terminal = new BouncingTerminal(out)) {
            LineReaderImpl reader = new LineReaderImpl(terminal);
            reader.size.copy(new Size(101, 24));
            terminal.sizes.add(new Size(47, 12));
            terminal.sizes.add(new Size(101, 24));
            terminal.flush();
            out.reset();

            reader.handleSignal(Signal.WINCH);
            terminal.flush();

            assertEquals(new Size(101, 24), reader.size);
            assertEquals("", out.toString(StandardCharsets.UTF_8.name()), "redrew for a transient size");
        }
    }

    @Test
    public void winchAtTheSameSizeRestoresTheStatusScrollRegion() throws IOException {
        // tmux resets the scroll region on every resize, so a resize signal
        // that ends at the starting size (a zoom in and out handled late)
        // still leaves the status without its region; the handler must let
        // the status restore it.
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (BouncingTerminal terminal = new BouncingTerminal(out)) {
            terminal.setSize(new Size(101, 24));
            LineReaderImpl reader = new LineReaderImpl(terminal);
            reader.size.copy(new Size(101, 24));
            org.jline.utils.Status status = org.jline.utils.Status.getStatus(terminal);
            status.update(java.util.Collections.singletonList(new org.jline.utils.AttributedString("bar")));
            terminal.flush();
            out.reset();

            reader.handleSignal(Signal.WINCH);
            terminal.flush();

            assertTrue(
                    out.toString(StandardCharsets.UTF_8.name()).contains("\033[1;23r"),
                    "scroll region not restored: " + out.toString(StandardCharsets.UTF_8.name()));
        }
    }
}
