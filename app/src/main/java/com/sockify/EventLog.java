package com.sockify;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * A short record of what the player did, for finding faults. It stays on the phone until the
 * user shares it (or reads it over USB), and holds no song names, account details or addresses. Main thread only.
 */
final class EventLog {
    private static final String TAG = "Sockify";
    private static final int KEEP = 40_000;

    static void add(Context context, String event) {
        Log.i(TAG, event);
        String line = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(new Date())
                + " " + event + "\n";
        File file = file(context);
        try {
            // Start again from the newer half once it grows too long.
            if (file.length() > KEEP) {
                String old = read(context);
                try (FileOutputStream out = new FileOutputStream(file)) {
                    out.write(old.substring(old.length() / 2).getBytes(StandardCharsets.UTF_8));
                }
            }
            try (FileOutputStream out = new FileOutputStream(file, true)) {
                out.write(line.getBytes(StandardCharsets.UTF_8));
            }
            // A copy that a computer can read over USB, as the system log keeps very little.
            File shared = context.getExternalFilesDir(null);
            if (shared != null) {
                try (FileOutputStream out = new FileOutputStream(new File(shared, "events.log"))) {
                    out.write(read(context).getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (IOException e) {
            Log.w(TAG, "Could not write the event log", e);
        }
    }

    /** The log, headed by what it takes to make sense of it. */
    static String report(Context context) {
        String version = "?";
        try {
            version = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            Log.w(TAG, "No version", e);
        }
        String log;
        try {
            log = read(context);
        } catch (IOException e) {
            log = "(could not read the log)";
        }
        return "Sockify " + version + ", Android " + Build.VERSION.RELEASE + ", "
                + Build.MANUFACTURER + " " + Build.MODEL + "\n" + log;
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), "events.log");
    }

    private static String read(Context context) throws IOException {
        File file = file(context);
        if (!file.exists()) return "";
        byte[] bytes = new byte[(int) file.length()];
        int done = 0;
        try (FileInputStream in = new FileInputStream(file)) {
            for (int n; done < bytes.length
                    && (n = in.read(bytes, done, bytes.length - done)) != -1; ) {
                done += n;
            }
        }
        return new String(bytes, 0, done, StandardCharsets.UTF_8);
    }
}
