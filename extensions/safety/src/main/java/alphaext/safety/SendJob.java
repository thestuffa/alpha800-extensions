package alphaext.safety;

import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.util.AtomicFile;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import alphaext.common.Grants;
import alphaext.common.Grants.Grant;

/**
 * Sends what's left in the outbox after the ride, when XCADEY no longer runs the extension: once the bike
 * computer has a network again (XCADEY turns Wi-Fi back on after a ride), straight from this app. The outbox is
 * saved to a file, so messages also outlive the app being restarted.
 */
public final class SendJob extends JobService {
    private static final String TAG = "RideSafety";
    private static final int JOB_ID = 1;
    private static final int TIMEOUT_MS = 15_000;
    private static Outbox outbox;

    /** The outbox this app sends from, loaded from its file and saved on every change. */
    static synchronized Outbox outbox(Context context) {
        if (outbox == null) {
            AtomicFile file = new AtomicFile(new File(context.getApplicationContext().getFilesDir(), "outbox.json"));
            Outbox loaded = new Outbox();
            try {
                loaded.load(new String(file.readFully(), StandardCharsets.UTF_8));
            } catch (IOException e) {
                // Nothing saved yet.
            }
            loaded.onChange(() -> save(file, loaded));
            outbox = loaded;
        }
        return outbox;
    }

    private static void save(AtomicFile file, Outbox box) {
        FileOutputStream out = null;
        try {
            out = file.startWrite();
            out.write(box.toJson().getBytes(StandardCharsets.UTF_8));
            file.finishWrite(out);
        } catch (IOException e) {
            if (out != null) file.failWrite(out);
            Log.w(TAG, "Outbox not saved", e);
        }
    }

    /** Sends the outbox once there's a network, unless it's empty. */
    static void schedule(Context context) {
        if (outbox(context).size() == 0) return;
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (scheduler == null) return;
        scheduler.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(context, SendJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                .build());
        Log.i(TAG, "Will send " + outbox(context).size() + " when online");
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        // The rider switched off network requests for this extension: respect it here too.
        if (Boolean.FALSE.equals(Grants.on(this, null, Grant.NETWORK))) return false;
        Outbox box = outbox(this);
        new Thread(() -> {
            Ntfy.Message message;
            while ((message = box.next(System.currentTimeMillis())) != null) {
                int code = post(message);
                if (code >= 200 && code < 300) {
                    box.sent();
                    Log.i(TAG, "Sent " + (message.title == null ? "positions" : "\"" + message.title + "\"") + " after the ride");
                } else {
                    box.failed(System.currentTimeMillis());
                    Log.w(TAG, "Not sent after the ride: " + code);
                    break;
                }
            }
            jobFinished(params, box.size() > 0);
        }, "safety-send").start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        return outbox(this).size() > 0;
    }

    private static int post(Ntfy.Message message) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(Ntfy.SERVER).openConnection();
            connection.setConnectTimeout(TIMEOUT_MS);
            connection.setReadTimeout(TIMEOUT_MS);
            connection.setRequestMethod("POST");
            connection.setRequestProperty("Content-Type", "application/json");
            connection.setDoOutput(true);
            byte[] body = message.json();
            connection.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = connection.getOutputStream()) {
                out.write(body);
            }
            return connection.getResponseCode();
        } catch (IOException e) {
            return 0;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }
}
