package com.sockify;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Build;
import android.os.IBinder;

/**
 * Keeps Sockify running while songs download, so they carry on with the app closed, and shows
 * the progress in a notification with a way to stop.
 */
public class DownloadService extends Service {
    private static final String CHANNEL = "downloads";
    private static final String STOP = "stop";
    private static final String PAUSE = "pause";
    private static final int ONGOING = 2;
    private static final int DONE = 3;

    private final SongDownloader.Listener listener = this::update;
    private String coverFor = "";
    private Bitmap cover;

    static void begin(Context context) {
        Intent intent = new Intent(context, DownloadService.class);
        if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent);
        else context.startService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW));
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Must be called promptly after startForegroundService().
        Notification now = ongoing();
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ONGOING, now, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        } else {
            startForeground(ONGOING, now);
        }
        if (intent != null && STOP.equals(intent.getAction())) SongDownloader.cancel();
        if (intent != null && PAUSE.equals(intent.getAction())) SongDownloader.pauseRun();
        SongDownloader.addListener(listener);
        if (!SongDownloader.isRunning()) finish();
        return START_NOT_STICKY;
    }

    /** The cover of the song being fetched, for the notification; shown once it has loaded. */
    private void loadCover(String address) {
        if (address.equals(coverFor)) return;
        coverFor = address;
        cover = null;
        if (address.isEmpty()) return;
        new Thread(() -> {
            try {
                java.net.HttpURLConnection connection =
                        (java.net.HttpURLConnection) new java.net.URL(address).openConnection();
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(15000);
                try (java.io.InputStream in = connection.getInputStream()) {
                    Bitmap picture = BitmapFactory.decodeStream(in);
                    if (picture != null && address.equals(coverFor) && SongDownloader.isRunning()) {
                        cover = picture;
                        getSystemService(NotificationManager.class).notify(ONGOING, ongoing());
                    }
                } finally {
                    connection.disconnect();
                }
            } catch (Exception e) {
                // Without a cover the notification is just as useful.
            }
        }, "note-cover").start();
    }

    private void update() {
        if (SongDownloader.isRunning()) {
            for (SongDownloader.Item one : SongDownloader.items()) {
                if (one.state == SongDownloader.ACTIVE) loadCover(one.cover);
            }
            getSystemService(NotificationManager.class).notify(ONGOING, ongoing());
        } else {
            finish();
        }
    }

    private void finish() {
        SongDownloader.removeListener(listener);
        stopForeground(true);
        String text = SongDownloader.status();
        if (!text.isEmpty()) {
            getSystemService(NotificationManager.class).notify(DONE, builder()
                    .setContentTitle("Sockify")
                    .setContentText(text)
                    .setAutoCancel(true)
                    .setContentIntent(open())
                    .build());
        }
        stopSelf();
    }

    private Notification ongoing() {
        int[] progress = SongDownloader.progress();
        String song = "";
        String by = "";
        int failed = 0;
        for (SongDownloader.Item one : SongDownloader.items()) {
            if (one.state == SongDownloader.ACTIVE && song.isEmpty()) {
                song = one.title;
                by = one.artists;
            } else if (one.state == SongDownloader.FAILED) {
                failed++;
            }
        }
        Intent stop = new Intent(this, DownloadService.class).setAction(STOP);
        Intent pausing = new Intent(this, DownloadService.class).setAction(PAUSE);
        Notification.Action pauseAction = new Notification.Action.Builder(
                null, "Pause", PendingIntent.getService(this, 2, pausing,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build();
        Notification.Action action = new Notification.Action.Builder(
                null, "Stop", PendingIntent.getService(this, 1, stop,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT)).build();
        Notification.Builder note = builder()
                .setContentTitle(song.isEmpty() ? "Downloading songs" : song)
                .setContentText((by.isEmpty() ? "" : by + "  ·  ")
                        + Math.min(progress[0] + 1, Math.max(progress[1], 1)) + " of " + progress[1]
                        + (failed > 0 ? "  ·  " + failed + " failed" : ""))
                .setSubText("Downloading")
                .setProgress(Math.max(progress[1], 1), progress[0], progress[1] == 0)
                .setOngoing(true)
                .setContentIntent(open())
                .addAction(pauseAction)
                .addAction(action);
        if (cover != null) note.setLargeIcon(cover);
        return note.build();
    }

    private Notification.Builder builder() {
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return builder.setSmallIcon(R.drawable.ic_note).setOnlyAlertOnce(true);
    }

    private PendingIntent open() {
        return PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    @Override
    public void onDestroy() {
        SongDownloader.removeListener(listener);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
