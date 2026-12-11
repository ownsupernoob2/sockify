package com.sockify;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;
import org.mozilla.geckoview.GeckoRuntime;
import org.mozilla.geckoview.GeckoWebExecutor;
import org.mozilla.geckoview.WebRequest;
import org.mozilla.geckoview.WebResponse;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * Offers a newer release from GitHub and installs it over this one. Downloads go through the
 * engine, which brings its own certificates: Android 6 does not trust those of GitHub's files.
 */
class Update {
    private static final String LATEST =
            "https://api.github.com/repos/ownsupernoob2/sockify/releases/latest";
    private static final long EVERY = 6 * 60 * 60 * 1000;
    private static final String TAG = "Sockify";

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static long checkedAt = -EVERY;
    private static boolean busy;
    private static GeckoWebExecutor web;

    /** @param asked the user chose it from the menu, so say what happened either way. */
    static void check(Activity activity, GeckoRuntime runtime, boolean asked) {
        if (busy || (!asked && SystemClock.elapsedRealtime() - checkedAt < EVERY)) return;
        busy = true;
        if (web == null) web = new GeckoWebExecutor(runtime);
        fetch(LATEST, response -> {
            // No release has been published yet.
            if (response.statusCode == 404) {
                finished(activity, asked ? "Sockify is up to date" : null);
                return;
            }
            if (response.statusCode != 200) throw new IOException("HTTP " + response.statusCode);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream in = response.body) {
                byte[] buffer = new byte[8192];
                for (int n; (n = in.read(buffer)) != -1; ) bytes.write(buffer, 0, n);
            }
            JSONObject release = new JSONObject(bytes.toString("UTF-8"));
            // Releases are tagged v2, v3, ...: the number is the app's versionCode.
            int version = Integer.parseInt(release.getString("tag_name").substring(1));
            String wanted = "Sockify-" + activity.getString(R.string.abi) + ".apk";
            JSONArray assets = release.getJSONArray("assets");
            for (int i = 0; version > installed(activity) && i < assets.length(); i++) {
                JSONObject asset = assets.getJSONObject(i);
                if (!wanted.equals(asset.getString("name"))) continue;
                String url = asset.getString("browser_download_url");
                long size = asset.getLong("size");
                String notes = release.isNull("body") ? "" : release.getString("body").trim();
                main.post(() -> offer(activity, url, size, notes));
                return;
            }
            finished(activity, asked ? "Sockify is up to date" : null);
        }, error -> {
            Log.w(TAG, "Update check failed", error);
            busy = false;
            if (asked) toast(activity, "Could not check for updates");
        });
    }

    private static void finished(Context context, String say) {
        main.post(() -> {
            checkedAt = SystemClock.elapsedRealtime();
            busy = false;
            if (say != null) toast(context, say);
        });
    }

    private static void offer(Activity activity, String url, long size, String notes) {
        busy = false;
        if (activity.isFinishing() || activity.isDestroyed()) return;
        checkedAt = SystemClock.elapsedRealtime();
        new AlertDialog.Builder(activity)
                .setTitle("A new version of Sockify is ready")
                .setMessage((notes.isEmpty() ? "" : notes + "\n\n")
                        + "Download size: " + size / 1_000_000 + " MB")
                .setPositiveButton("Update", (d, w) -> download(activity, url, size))
                .setNegativeButton("Later", null)
                .show();
    }

    @SuppressWarnings("deprecation")
    private static void download(Activity activity, String url, long size) {
        if (busy) return;
        busy = true;
        boolean[] cancelled = {false};
        ProgressDialog progress = new ProgressDialog(activity);
        progress.setTitle("Downloading update");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setCancelable(false);
        progress.setButton(DialogInterface.BUTTON_NEGATIVE, "Cancel",
                (d, w) -> cancelled[0] = true);
        progress.show();
        Context app = activity.getApplicationContext();
        Runnable close = () -> {
            busy = false;
            if (!activity.isDestroyed() && progress.isShowing()) progress.dismiss();
        };
        fetch(url, response -> {
            if (response.statusCode != 200) throw new IOException("HTTP " + response.statusCode);
            response.setReadTimeoutMillis(60_000);
            PackageInstaller installer = app.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(app.getPackageName());
            int id = installer.createSession(params);
            boolean committed = false;
            try (PackageInstaller.Session session = installer.openSession(id);
                 InputStream in = response.body) {
                long done = 0;
                try (OutputStream out = session.openWrite("sockify.apk", 0, size)) {
                    byte[] buffer = new byte[65536];
                    int shown = 0;
                    for (int n; !cancelled[0] && (n = in.read(buffer)) != -1; ) {
                        out.write(buffer, 0, n);
                        done += n;
                        int percent = (int) (done * 100 / size);
                        if (percent != shown) {
                            shown = percent;
                            main.post(() -> progress.setProgress(percent));
                        }
                    }
                    session.fsync(out);
                }
                if (!cancelled[0]) {
                    if (done != size) throw new IOException("The download was cut short");
                    // Android checks that the new copy is signed with the same key as this one.
                    PendingIntent status = PendingIntent.getBroadcast(app, id,
                            new Intent(app, InstallStatus.class),
                            PendingIntent.FLAG_UPDATE_CURRENT
                                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
                    session.commit(status.getIntentSender());
                    committed = true;
                }
            } finally {
                if (!committed) installer.abandonSession(id);
            }
            main.post(close);
        }, error -> {
            Log.w(TAG, "Update download failed", error);
            close.run();
            toast(app, "The update did not download. Try again later.");
        });
    }

    private interface Reader {
        void read(WebResponse response) throws Exception;
    }

    private interface Failure {
        void failed(Throwable error);
    }

    /** Reads on its own thread; a failure is reported on the main one. */
    private static void fetch(String url, Reader reader, Failure failure) {
        web.fetch(new WebRequest.Builder(url).build(), GeckoWebExecutor.FETCH_FLAGS_ANONYMOUS)
                .accept(response -> new Thread(() -> {
                    try {
                        reader.read(response);
                    } catch (Exception e) {
                        main.post(() -> failure.failed(e));
                    }
                }).start(), failure::failed);
    }

    private static int installed(Context context) throws PackageManager.NameNotFoundException {
        return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionCode;
    }

    private static void toast(Context context, String text) {
        Toast.makeText(context.getApplicationContext(), text, Toast.LENGTH_LONG).show();
    }
}
