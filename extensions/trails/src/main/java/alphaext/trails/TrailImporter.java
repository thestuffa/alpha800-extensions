package alphaext.trails;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Imports a trail file picked on the device or downloaded from a link, one at a time, off the main thread. The link
 * is fetched over the bike computer's own Wi-Fi: the extension SDK's requests through the host are capped at 100 KiB.
 */
final class TrailImporter {
    interface Listener {
        /** Main thread: the status line changed or an import finished. */
        void onImportChanged();
    }

    private static final String TAG = "MtbTrails";
    private static final int MAX_REDIRECTS = 5;
    private static TrailImporter instance;

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private Listener listener;
    private volatile boolean busy;
    private volatile String status = "";

    private TrailImporter(Context context) { this.context = context.getApplicationContext(); }

    static TrailImporter get(Context context) {
        if (instance == null) instance = new TrailImporter(context);
        return instance;
    }

    void setListener(Listener listener) { this.listener = listener; }

    boolean busy() { return busy; }

    String status() { return status; }

    /** Imports a file the rider picked with the system file picker. */
    void importUri(Uri uri) {
        start(() -> {
            String name = displayName(uri);
            step("Copying " + name + "…");
            File copy = new File(context.getCacheDir(), "import.tmp");
            try (InputStream in = context.getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("Could not open the file");
                copy(in, copy, -1);
            }
            convert(copy, name, name);
        });
    }

    /** Imports a file the rider copied to the bike computer; it's read in place, not copied. */
    void importFile(File file) {
        start(() -> convert(file, file.getName(), file.getName()));
    }

    /** Downloads a trail file from a link and imports it. */
    void importUrl(String link) {
        start(() -> {
            URL url = new URL(link.trim());
            String file = new File(url.getPath()).getName();
            if (file.isEmpty()) file = url.getHost();
            File copy = new File(context.getCacheDir(), "import.tmp");
            download(url, copy);
            convert(copy, file, url.getHost());
        });
    }

    private interface Job {
        void run() throws IOException;
    }

    private void start(Job job) {
        if (busy) return;
        busy = true;
        step("Starting…");
        worker.execute(() -> {
            String result;
            try {
                job.run();
                result = status;
            } catch (IOException | RuntimeException e) {
                Log.w(TAG, "Import failed", e);
                result = "Import failed: " + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            } catch (OutOfMemoryError e) {
                result = "Import failed: not enough memory for this file";
            } finally {
                //noinspection ResultOfMethodCallIgnored
                new File(context.getCacheDir(), "import.tmp").delete();
            }
            String done = result;
            main.post(() -> {
                busy = false;
                status = done;
                TrailStore.get(context).importsChanged();
                notifyListener();
            });
        });
    }

    private void convert(File copy, String fileName, String source) throws IOException {
        step("Reading " + fileName + "…");
        byte[] img = TrailImport.imgBytes(copy);
        long start = System.currentTimeMillis();
        TrailImport.Pack pack = TrailImport.convert(img, fileName, source, TrailStore.importRoot(context),
                System.currentTimeMillis(), this::step);
        Log.i(TAG, "Imported " + pack.name + ": " + pack.trails + " trails in " + pack.squares + " squares, "
                + (System.currentTimeMillis() - start) + " ms");
        step(String.format(Locale.ROOT, "Imported %s: %,d trails", pack.name, pack.trails));
    }

    private void download(URL url, File target) throws IOException {
        for (int redirects = 0; ; redirects++) {
            step("Connecting to " + url.getHost() + "…");
            HttpURLConnection http = (HttpURLConnection) url.openConnection();
            http.setConnectTimeout(20_000);
            http.setReadTimeout(60_000);
            http.setInstanceFollowRedirects(false);
            try {
                int code = http.getResponseCode();
                if (code >= 300 && code < 400 && http.getHeaderField("Location") != null) {
                    if (redirects >= MAX_REDIRECTS) throw new IOException("Too many redirects");
                    url = new URL(url, http.getHeaderField("Location"));
                    continue;
                }
                if (code != 200) throw new IOException("The server answered HTTP " + code);
                String type = http.getContentType();
                if (type != null && type.toLowerCase(Locale.ROOT).startsWith("text/html")) {
                    throw new IOException("The link opens a web page, not a trail file. Links that need a login "
                            + "won't work: download the file on your phone or computer and import it from storage.");
                }
                long length = http.getContentLengthLong();
                if (length > TrailImport.MAX_BYTES) {
                    throw new IOException("File too large: " + length / 1024 / 1024 + " MB");
                }
                try (InputStream in = http.getInputStream()) {
                    copy(in, target, length);
                }
                return;
            } finally {
                http.disconnect();
            }
        }
    }

    private void copy(InputStream in, File target, long expected) throws IOException {
        byte[] buf = new byte[65536];
        long total = 0, reported = 0;
        try (OutputStream out = new FileOutputStream(target)) {
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                total += n;
                if (total > TrailImport.MAX_BYTES) throw new IOException("File too large");
                if (total - reported >= 512 * 1024) {
                    reported = total;
                    step(expected > 0
                            ? String.format(Locale.ROOT, "Downloading: %.1f of %.1f MB", total / 1e6, expected / 1e6)
                            : String.format(Locale.ROOT, "Copying: %.1f MB", total / 1e6));
                }
            }
        }
        if (expected > 0 && total < expected) throw new IOException("The download stopped early");
    }

    private String displayName(Uri uri) {
        try (Cursor c = context.getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        } catch (RuntimeException ignored) {
            // Fall back to the last path segment.
        }
        String last = uri.getLastPathSegment();
        return last == null ? "trail file" : last;
    }

    private void step(String text) {
        status = text;
        main.post(this::notifyListener);
    }

    private void notifyListener() {
        Listener l = listener;
        if (l != null) l.onImportChanged();
    }
}
