package dev.ytmlyrics.hook;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;
import io.github.libxposed.api.XposedModule;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.Executors;

/** Developer builds save app-owned text files in Downloads, even when no lyrics UI can mount. */
final class DevDiagnostics implements DiagnosticJournal.Sink {
    private static final String DIRECTORY = Environment.DIRECTORY_DOWNLOADS + "/YTM Lyrics/";
    private static final String PREFIX = "ytm-lyrics-diagnostic-";
    private static final Uri DOWNLOADS = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    private final ContentResolver resolver;
    private final String owner;
    private Uri file;

    static DiagnosticJournal create(XposedModule module) {
        var worker = Executors.newSingleThreadExecutor(job -> {
            var thread = new Thread(job, "ytm-lyrics-diagnostics");
            thread.setDaemon(true);
            return thread;
        });
        return new DiagnosticJournal(worker, 128 * 1024,
                error -> module.log(Log.WARN, "YtmLyrics", "诊断文件写入失败", error));
    }

    DevDiagnostics(Context context) {
        resolver = context.getContentResolver();
        owner = context.getPackageName();
    }

    @Override public void append(byte[] bytes) throws IOException {
        if (file != null) {
            write(file, "wa", bytes);
            return;
        }
        var values = new ContentValues();
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(new Date());
        values.put(MediaStore.Downloads.DISPLAY_NAME, PREFIX + stamp + ".txt");
        values.put(MediaStore.Downloads.MIME_TYPE, "text/plain");
        values.put(MediaStore.Downloads.RELATIVE_PATH, DIRECTORY);
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        Uri created = resolver.insert(DOWNLOADS, values);
        if (created == null) throw new IOException("MediaStore did not create a diagnostic file");
        try {
            write(created, "w", bytes);
            values.clear();
            values.put(MediaStore.Downloads.IS_PENDING, 0);
            if (resolver.update(created, values, null, null) != 1) throw new IOException("Cannot publish diagnostic file");
            file = created;
        } finally {
            if (file == null) resolver.delete(created, null, null);
        }
        prune();
    }

    private void write(Uri destination, String mode, byte[] bytes) throws IOException {
        try (var stream = resolver.openOutputStream(destination, mode)) {
            if (stream == null) throw new IOException("Cannot open diagnostic file");
            stream.write(bytes);
        }
    }

    private void prune() {
        String id = MediaStore.Downloads._ID;
        try (var cursor = resolver.query(DOWNLOADS, new String[]{id},
                MediaStore.Downloads.RELATIVE_PATH + "=? AND " + MediaStore.Downloads.OWNER_PACKAGE_NAME + "=? AND "
                        + MediaStore.Downloads.DISPLAY_NAME + " LIKE ? AND " + MediaStore.Downloads.IS_PENDING + "=0",
                new String[]{DIRECTORY, owner, PREFIX + "%.txt"}, id + " DESC")) {
            if (cursor == null) return;
            int keep = 3;
            while (cursor.moveToNext()) {
                if (keep-- > 0) continue;
                Uri old = ContentUris.withAppendedId(DOWNLOADS, cursor.getLong(0));
                if (!old.equals(file)) resolver.delete(old, null, null);
            }
        } catch (RuntimeException error) {
            Log.w("YtmLyrics", "暂时无法清理旧诊断文件", error);
        }
    }
}
