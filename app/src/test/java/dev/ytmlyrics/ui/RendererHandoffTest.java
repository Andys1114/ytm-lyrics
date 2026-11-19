package dev.ytmlyrics.ui;

import org.junit.Test;
import static org.junit.Assert.*;

public class RendererHandoffTest {
    @Test public void onlyCurrentComposedTimelineCanReplaceFallback() {
        var handoff = new RendererHandoff();
        handoff.timeline(7);
        assertFalse(handoff.reveal(7));
        assertTrue(handoff.markSent());
        assertFalse(handoff.markSent());
        assertTrue(handoff.waitingFor(7));
        handoff.timeline(8);
        assertTrue(handoff.markSent());
        assertFalse(handoff.reveal(7));
        assertFalse(handoff.available());
        assertTrue(handoff.reveal(8));
        assertTrue(handoff.available());
        assertFalse(handoff.reveal(8));
    }
    @Test public void restartKeepsFallbackUntilTheResentTimelineIsDrawable() {
        var handoff = new RendererHandoff();
        handoff.timeline(9);
        handoff.markSent();
        assertTrue(handoff.reveal(9));
        handoff.newPage();
        assertFalse(handoff.available());
        assertFalse(handoff.reveal(9));
        assertTrue(handoff.markSent());
        assertTrue(handoff.reveal(9));
    }
}
