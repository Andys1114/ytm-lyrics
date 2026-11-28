package dev.ytmlyrics.ui;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class LyricsNavigationEdgeTest {
    @Test public void extendsTheBackgroundEvenWhenHostKeepsLyricsAboveTheInset() {
        assertEquals(0, LyricsNavigationEdge.overlap(390,844,24,0,false,0,200,390,820));
        assertEquals(24, LyricsNavigationEdge.overlap(390,844,24,0,false,0,200,390,844));
        assertEquals(10, LyricsNavigationEdge.overlap(390,844,24,0,false,0,200,390,830));
    }

    @Test public void keepsHostNavigationForKeyboardButtonsOrAPanelAwayFromTheEdge() {
        assertEquals(-1, LyricsNavigationEdge.overlap(390,844,24,0,true,0,200,390,844));
        assertEquals(-1, LyricsNavigationEdge.overlap(390,844,48,48,false,0,200,390,844));
        assertEquals(-1, LyricsNavigationEdge.overlap(390,844,0,0,false,0,200,390,844));
        assertEquals(-1, LyricsNavigationEdge.overlap(390,844,24,0,false,0,200,390,790));
        assertEquals(-1, LyricsNavigationEdge.overlap(390,844,24,0,false,20,200,370,844));
        assertEquals(-1, LyricsNavigationEdge.overlap(390,844,24,0,false,0,823,390,844));
    }
}
