package com.sockify;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

/** Keeps the process alive and puts the controls on the lock screen. */
public class PlayerService extends Service implements Player.Listener {
    private static final String CHANNEL = "playback";
    private static final String PLAY = "com.sockify.PLAY";
    private static final String PAUSE = "com.sockify.PAUSE";
    private static final String NEXT = "com.sockify.NEXT";
    private static final String PREVIOUS = "com.sockify.PREVIOUS";
    static final String QUIT = "com.sockify.QUIT";

    private Player player;
    private MediaSession session;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    // Pause when headphones are unplugged.
    private final BroadcastReceiver noisy = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            pause();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        player = Player.get(this);

        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel channel = new NotificationChannel(
                    CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }

        session = new MediaSession(this, "Sockify");
        session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS
                | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
        session.setCallback(new MediaSession.Callback() {
            @Override
            public void onPlay() {
                play();
            }

            @Override
            public void onPause() {
                pause();
            }

            @Override
            public void onSkipToNext() {
                if (player.media != null) player.media.nextTrack();
            }

            @Override
            public void onSkipToPrevious() {
                if (player.media != null) player.media.previousTrack();
            }

            @Override
            public void onSeekTo(long ms) {
                player.seek(ms / 1000.0);
            }
        });
        session.setActive(true);

        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "sockify:playback");
        wakeLock.setReferenceCounted(false);
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(WIFI_SERVICE);
        wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "sockify:playback");
        wifiLock.setReferenceCounted(false);

        registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        player.listener = this;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // Must be called promptly after startForegroundService().
        startForeground(1, notification());
        String action = intent == null ? null : intent.getAction();
        if (PLAY.equals(action)) play();
        else if (PAUSE.equals(action)) pause();
        else if (NEXT.equals(action) && player.media != null) player.media.nextTrack();
        else if (PREVIOUS.equals(action) && player.media != null) player.media.previousTrack();
        else if (QUIT.equals(action)) {
            pause();
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        onPlaybackChanged();
        return START_NOT_STICKY;
    }

    private void play() {
        if (player.media != null) player.media.play();
    }

    private void pause() {
        if (player.media != null) player.media.pause();
    }

    @Override
    public void onPlaybackChanged() {
        if (player.playing || player.resuming()) {
            wakeLock.acquire();
            wifiLock.acquire();
        } else {
            wakeLock.release();
            wifiLock.release();
        }

        long actions = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SKIP_TO_NEXT
                | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(actions)
                .setState(player.playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        (long) (player.position * 1000),
                        player.playing ? (float) player.rate : 0f,
                        player.positionAt)
                .build());

        MediaMetadata.Builder metadata = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, player.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, player.artist)
                .putString(MediaMetadata.METADATA_KEY_ALBUM, player.album)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, (long) (player.duration * 1000));
        if (player.art != null) {
            metadata.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, player.art);
        }
        session.setMetadata(metadata.build());

        getSystemService(NotificationManager.class).notify(1, notification());
    }

    private Notification notification() {
        Notification.Builder builder = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        PendingIntent open = PendingIntent.getActivity(this, 0,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        return builder
                .setSmallIcon(R.drawable.ic_note)
                .setContentTitle(player.title.isEmpty() ? getString(R.string.app_name) : player.title)
                .setContentText(player.artist)
                .setLargeIcon(player.art)
                .setContentIntent(open)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setOngoing(player.playing)
                .setShowWhen(false)
                .addAction(action(android.R.drawable.ic_media_previous, "Previous", PREVIOUS))
                .addAction(player.playing
                        ? action(android.R.drawable.ic_media_pause, "Pause", PAUSE)
                        : action(android.R.drawable.ic_media_play, "Play", PLAY))
                .addAction(action(android.R.drawable.ic_media_next, "Next", NEXT))
                .setStyle(new Notification.MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0, 1, 2))
                .build();
    }

    private Notification.Action action(int icon, String label, String name) {
        PendingIntent intent = PendingIntent.getService(this, name.hashCode(),
                new Intent(this, PlayerService.class).setAction(name),
                PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Action.Builder(
                android.graphics.drawable.Icon.createWithResource(this, icon), label, intent).build();
    }

    @Override
    public void onDestroy() {
        player.listener = null;
        unregisterReceiver(noisy);
        wakeLock.release();
        wifiLock.release();
        session.release();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
