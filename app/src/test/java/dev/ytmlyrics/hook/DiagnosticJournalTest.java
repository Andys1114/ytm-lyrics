package dev.ytmlyrics.hook;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicInteger;

import static dev.ytmlyrics.hook.DiagnosticJournal.Event.*;
import static org.junit.Assert.*;

public class DiagnosticJournalTest {
    @Test public void earlyProfileFailureIsSavedWhenContextArrives() {
        var tasks = new ArrayDeque<Runnable>();
        var file = new ByteArrayOutputStream();
        var journal = new DiagnosticJournal(tasks::add, 4096, error -> fail(error.toString()));
        journal.event(PACKAGE_READY, "xposedApi=102", null);
        journal.event(PROFILE_REJECTED, "9.45.51",
                new IllegalStateException("private search text", new IOException("https://example.test/token")));
        journal.event(PROFILE_UNKNOWN, null, null);
        assertTrue(tasks.isEmpty());
        journal.start(file::writeBytes);
        journal.event(HOST_CONTEXT, "versionCode=94551240", null);
        assertEquals(1, tasks.size());
        assertEquals(0, file.size());
        tasks.remove().run();
        journal.event(ACTION_CLICKED, null, null);
        tasks.remove().run();
        String contents = file.toString(StandardCharsets.UTF_8);
        assertTrue(contents.indexOf("PACKAGE_READY") < contents.indexOf("PROFILE_REJECTED"));
        assertTrue(contents.indexOf("PROFILE_UNKNOWN") < contents.indexOf("HOST_CONTEXT"));
        assertTrue(contents.contains("ACTION_CLICKED"));
        assertTrue(contents.contains("IllegalStateException") && contents.contains("IOException"));
        assertFalse(contents.contains("private search text") || contents.contains("https://"));
    }

    @Test public void boundsTheWholeSessionAndDoesNotWritePartialLines() {
        var file = new ByteArrayOutputStream();
        var journal = new DiagnosticJournal(Runnable::run, 2048, error -> fail(error.toString()));
        journal.start(file::writeBytes);
        for (int i = 0; i < 300; i++) journal.event(PLAYER_BAR, "排序", null);
        int before = file.size();
        journal.event(PLAYER_BAR, "排序", null);
        assertEquals(before, file.size());
        assertTrue(before > 1000 && before <= 2048);
        assertTrue(file.toString(StandardCharsets.UTF_8).endsWith("PLAYER_BAR 排序\n"));
    }

    @Test public void writeFailureStopsTheJournalWithoutAffectingHooks() {
        var failures = new AtomicInteger();
        var writes = new AtomicInteger();
        var journal = new DiagnosticJournal(Runnable::run, 512, error -> failures.incrementAndGet());
        journal.start(bytes -> { writes.incrementAndGet(); throw new IOException(); });
        journal.event(PACKAGE_READY, null, null);
        journal.event(HOST_CONTEXT, null, null);
        assertEquals(1, failures.get());
        assertEquals(1, writes.get());
    }
}
