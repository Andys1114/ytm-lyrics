package dev.ytmlyrics.hook;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.Executor;

/** Bounded, ordered event buffer. Disk work runs only on the supplied worker. */
final class DiagnosticJournal {
    interface Sink { void append(byte[] bytes) throws IOException; }

    enum Event {
        PACKAGE_READY, HOST_CONTEXT, PROFILE_SELECTED, PROFILE_REJECTED, PROFILE_UNKNOWN,
        MEDIA_HOOKS_FAILED, FEATURE_INSTALLED, FEATURE_FAILED, LEGACY_BODY,
        CONTROLLER_CAPTURED, PLAYER_BAR, ACTION_REORDERED, ACTION_BOUND, ACTION_CLICKED,
        ACTION_UNHANDLED, NO_LYRICS_FEEDBACK, NATIVE_BODY, FALLBACK_BODY, BODY_MOUNTED,
        BODY_FAILED, FALLBACK_NO_CONTROLLER, FALLBACK_REGISTER, FALLBACK_NOT_REGISTERED,
        FALLBACK_NOT_SHOWN, FALLBACK_SHOWN, FALLBACK_FAILED, LOOKUP_RESULT
    }

    private final ByteArrayOutputStream pending = new ByteArrayOutputStream();
    private final Executor executor;
    private final int budget;
    private final java.util.function.Consumer<Exception> onFailure;
    private Sink sink;
    private boolean scheduled;
    private boolean failed;
    private int accepted;

    DiagnosticJournal(Executor executor, int budget, java.util.function.Consumer<Exception> onFailure) {
        this.executor = executor;
        this.budget = budget;
        this.onFailure = onFailure;
    }

    synchronized void start(Sink destination) {
        if (sink != null) return;
        sink = destination;
        schedule();
    }

    // detail is a fixed feature/profile label or a numeric version, never host strings.
    synchronized void event(Event event, String detail, Throwable error) {
        if (failed || accepted >= budget) return;
        StringBuilder line = new StringBuilder().append(Instant.now()).append(' ').append(event);
        if (detail != null) line.append(' ').append(detail);
        for (int level = 0; error != null && level < 3; level++, error = error.getCause()) {
            // Exception messages can contain URLs and search text. Keep types and frames only.
            line.append(level == 0 ? " | " : " <- ").append(error.getClass().getName());
            var trace = error.getStackTrace();
            for (int i = 0; i < Math.min(trace.length, 4); i++) {
                line.append(" @ ").append(trace[i].getClassName()).append('.')
                        .append(trace[i].getMethodName()).append(':').append(trace[i].getLineNumber());
            }
        }
        byte[] bytes = line.append('\n').toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > budget - accepted) return;
        accepted += bytes.length;
        pending.writeBytes(bytes);
        schedule();
    }

    private void schedule() {
        if (sink == null || scheduled || failed || pending.size() == 0) return;
        scheduled = true;
        executor.execute(this::drain);
    }

    private void drain() {
        while (true) {
            byte[] batch;
            synchronized (this) {
                if (pending.size() == 0) {
                    scheduled = false;
                    return;
                }
                batch = pending.toByteArray();
                pending.reset();
            }
            try { sink.append(batch); }
            catch (IOException | RuntimeException error) {
                synchronized (this) { failed = true; scheduled = false; pending.reset(); }
                onFailure.accept(error);
                return;
            }
        }
    }
}
