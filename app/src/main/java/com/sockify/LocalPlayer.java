package com.sockify;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Plays the music files on the phone, in place of the web player. It borrows the same lock
 * screen and notification controls: it fills in the fields on Player that they read.
 * Main thread only.
 */
final class LocalPlayer {
    private static final String TAG = "Sockify";

    private final Player player;
    private final Context app;
    private final AudioManager audio;
    private final Handler handler = new Handler(Looper.getMainLooper());

    private MediaPlayer media;
    private boolean ready;
    private List<LocalLibrary.Track> queue = new ArrayList<>();
    private int index;
    /** True from the first song chosen until stopped, even while paused. */
    boolean active;
    /** Every song in the chosen folders, as last looked up. */
    private List<LocalLibrary.Track> songs = new ArrayList<>();
    private boolean scanning;
    /** The cover of the song now chosen, as a data address the page can show; or empty. */
    private String cover = "";

    private final AudioManager.OnAudioFocusChangeListener focus = change -> {
        // A call or another music app: stop, and leave the song where it is.
        if (change == AudioManager.AUDIOFOCUS_LOSS
                || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            pause();
        }
    };

    LocalPlayer(Player player, Context app) {
        this.player = player;
        this.app = app;
        audio = (AudioManager) app.getSystemService(Context.AUDIO_SERVICE);
    }

    /** The address of the song now chosen, or null. */
    String current() {
        return active && index < queue.size() ? queue.get(index).uri : null;
    }

    boolean playing() {
        return active && ready && media.isPlaying();
    }

    /** What the page asks for: "play/3", "toggle", "next", "previous", "seek/90", "list". */
    void fromPage(String[] parts) {
        String what = parts.length > 1 ? parts[1] : "";
        boolean number = parts.length == 3 && parts[2].matches("[0-9]{1,7}");
        if (what.equals("list")) {
            if (songs.isEmpty()) songs = LocalLibrary.sortedRemembered(app);
            sendList();
            refresh();
        } else if (what.equals("state")) {
            sendState();
        } else if (what.equals("play") && number) {
            if (songs.isEmpty()) songs = LocalLibrary.sortedRemembered(app);
            int at = Integer.parseInt(parts[2]);
            if (at < songs.size()) play(songs, at);
        } else if (what.equals("queue") && parts.length == 3 && parts[2].matches("[0-9,]{1,20000}")) {
            // Songs picked out of a Spotify playlist because they are on the phone too.
            if (songs.isEmpty()) songs = LocalLibrary.sortedRemembered(app);
            List<LocalLibrary.Track> picked = new ArrayList<>();
            for (String at : parts[2].split(",")) {
                if (at.isEmpty() || at.length() > 7) continue;
                int i = Integer.parseInt(at);
                if (i < songs.size()) picked.add(songs.get(i));
            }
            if (!picked.isEmpty()) play(picked, 0);
        } else if (what.equals("cover") && parts.length == 3 && parts[2].matches("[sp]-[A-Za-z0-9_]{1,40}")) {
            sendCover(parts[2]);
        } else if (what.equals("toggle")) {
            toggle();
        } else if (what.equals("next")) {
            next();
        } else if (what.equals("previous")) {
            previous();
        } else if (what.equals("seek") && number) {
            seek(Integer.parseInt(parts[2]));
        } else if (what.equals("folder")) {
            if (player.pickFolder != null) player.pickFolder.run();
        }
    }

    private final java.util.concurrent.ExecutorService coverWork =
            java.util.concurrent.Executors.newSingleThreadExecutor();

    /**
     * The small cover for a row of the On device page: "s-12" is the song at that place, "p-id" a
     * saved playlist. All of it comes from the phone itself, so it shows with no signal.
     */
    private void sendCover(String key) {
        if (songs.isEmpty()) songs = LocalLibrary.sortedRemembered(app);
        String song = null; // The file to read a cover from.
        String playlist = null;
        if (key.startsWith("s-")) {
            int at = Integer.parseInt(key.substring(2).replaceAll("[^0-9]", "0"));
            if (at < songs.size()) song = songs.get(at).uri;
        } else {
            playlist = key.substring(2);
            // Until its own cover has been kept, the cover of the first song of it on the phone.
            LocalMatch match = matcher();
            for (SavedPlaylists.Playlist one : SavedPlaylists.list(app)) {
                if (!one.id.equals(playlist)) continue;
                for (String[] s : one.songs) {
                    int at = match.find(s[0], s[1]);
                    if (at >= 0) {
                        song = songs.get(at).uri;
                        break;
                    }
                }
            }
        }
        final String file = song;
        final String id = playlist;
        coverWork.execute(() -> {
            String art = id != null ? Thumbs.playlist(app, id) : "";
            if (art.isEmpty() && file != null) art = Thumbs.song(app, file);
            final String send = art;
            handler.post(() -> {
                try {
                    player.tellPage(new JSONObject().put("command", "localcover")
                            .put("key", key).put("art", send));
                } catch (JSONException e) {
                    throw new IllegalStateException(e);
                }
            });
        });
    }

    /** A playlist was saved, or changed. */
    void playlistsChanged() {
        if (!songs.isEmpty()) sendList();
    }

    /** Looks through the folders again, off the main thread, and tells the page what it found. */
    void refresh() {
        if (scanning) return;
        scanning = true;
        new Thread(() -> {
            List<LocalLibrary.Track> found = LocalLibrary.scan(app);
            handler.post(() -> {
                scanning = false;
                songs = found;
                sendList();
            });
        }, "local-scan").start();
    }

    /** Finds the songs on the phone that the playlist's songs are. */
    LocalMatch matcher() {
        if (songs.isEmpty()) songs = LocalLibrary.sortedRemembered(app);
        return new LocalMatch(songs);
    }

    /** The file of the song at that place in what the matcher finds, or null. */
    String songUri(int at) {
        return at >= 0 && at < songs.size() ? songs.get(at).uri : null;
    }

    /** Plays the song on the phone that this Spotify song is. */
    void playFound(String title, String artists) {
        int at = matcher().find(title, artists);
        if (at >= 0) play(new ArrayList<>(java.util.Collections.singletonList(songs.get(at))), 0);
    }

    /** Deletes the file of the song on the phone that this Spotify song is. */
    boolean deleteFound(String title, String artists) {
        int at = matcher().find(title, artists);
        if (at < 0) return false;
        try {
            boolean gone = android.provider.DocumentsContract.deleteDocument(
                    app.getContentResolver(), android.net.Uri.parse(songs.get(at).uri));
            if (gone) {
                // Playing it still would hold the file open.
                refresh();
            }
            return gone;
        } catch (Exception e) {
            android.util.Log.w(TAG, "Could not delete " + title, e);
            return false;
        }
    }

    /** Plays what is on the phone of a saved playlist, from the song at the given place on. */
    void playSaved(SavedPlaylists.Playlist playlist, int from) {
        LocalMatch match = matcher();
        List<LocalLibrary.Track> picked = new ArrayList<>();
        for (int i = from; i < playlist.songs.size(); i++) {
            int at = match.find(playlist.songs.get(i)[0], playlist.songs.get(i)[1]);
            if (at >= 0 && !picked.contains(songs.get(at))) picked.add(songs.get(at));
        }
        if (!picked.isEmpty()) play(picked, 0);
    }

    private String playlistsJson() throws JSONException {
        LocalMatch match = matcher();
        JSONArray all = new JSONArray();
        for (SavedPlaylists.Playlist playlist : SavedPlaylists.list(app)) {
            JSONArray rows = new JSONArray();
            for (String[] song : playlist.songs) {
                rows.put(new JSONArray().put(song[0]).put(song[1]).put(match.find(song[0], song[1])));
            }
            all.put(new JSONObject().put("id", playlist.id).put("name", playlist.name).put("songs", rows));
        }
        return all.toString();
    }

    private void sendList() {
        try {
            JSONArray all = new JSONArray();
            for (LocalLibrary.Track song : songs) {
                all.put(new JSONArray().put(song.title).put(song.artist));
            }
            player.tellPage(new JSONObject().put("command", "locallist").put("tracks", all.toString()).put("playlists", playlistsJson())
                    .put("folders", LocalLibrary.folders(app).size()).put("scanning", scanning));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    /** What the page shows for the song: its player, and the mini player. */
    void sendState() {
        try {
            player.tellPage(new JSONObject().put("command", "localstate")
                    .put("active", active).put("playing", playing())
                    .put("title", player.title).put("artist", player.artist)
                    .put("position", player.position).put("duration", player.duration)
                    .put("index", active && index < queue.size() ? songs.indexOf(queue.get(index)) : -1)
                    .put("art", cover));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    void play(List<LocalLibrary.Track> tracks, int first) {
        queue = new ArrayList<>(tracks);
        index = first;
        start();
    }

    private void start() {
        release();
        if (index < 0 || index >= queue.size()) {
            stop();
            return;
        }
        LocalLibrary.Track track = queue.get(index);
        // Only one thing plays at a time.
        if (player.media != null) player.media.pause();
        active = true;
        audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);

        player.title = track.title;
        player.artist = track.artist;
        player.album = "";
        player.art = null;
        cover = "";
        player.position = 0;
        player.positionAt = SystemClock.elapsedRealtime();
        player.duration = track.ms / 1000.0;
        player.rate = 1;
        // Shown as playing at once, as the page does when asked to.
        player.playing = true;
        player.changed();
        sendState();
        loadCover(track, index);

        media = new MediaPlayer();
        media.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        media.setWakeMode(app, android.os.PowerManager.PARTIAL_WAKE_LOCK);
        media.setOnPreparedListener(m -> {
            ready = true;
            m.start();
            publish();
        });
        media.setOnCompletionListener(m -> next());
        media.setOnErrorListener((m, what, extra) -> {
            EventLog.add(app, "local: could not play a file (" + what + ")");
            next();
            return true;
        });
        try {
            media.setDataSource(app, Uri.parse(track.uri));
            media.prepareAsync();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Could not open " + track.uri, e);
            EventLog.add(app, "local: could not open a file");
            next();
        }
    }

    void resume() {
        if (!active) return;
        if (!ready) return;
        audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        media.start();
        publish();
    }

    void pause() {
        if (!playing()) return;
        media.pause();
        publish();
    }

    void toggle() {
        if (playing()) pause();
        else resume();
    }

    void next() {
        if (!active) return;
        if (index + 1 < queue.size()) {
            index++;
            start();
        } else {
            // The end of the list.
            stop();
        }
    }

    void previous() {
        if (!active) return;
        // Like most players: a restart first, and the song before only near the start.
        if (ready && media.getCurrentPosition() > 3000 || index == 0) {
            seek(0);
        } else {
            index--;
            start();
        }
    }

    void seek(double seconds) {
        if (!active || !ready) return;
        media.seekTo((int) (seconds * 1000));
        publish();
    }

    /** Ends local playback and lets go of the audio. The web player is left as it is. */
    void stop() {
        release();
        if (!active) return;
        active = false;
        audio.abandonAudioFocus(focus);
        player.playing = false;
        player.changed();
        sendState();
    }

    private void release() {
        ready = false;
        if (media != null) {
            media.release();
            media = null;
        }
    }

    /** Tells the controls where the song is, and whether it is playing. */
    private void publish() {
        if (!active || media == null) return;
        player.playing = media.isPlaying();
        player.position = media.getCurrentPosition() / 1000.0;
        player.positionAt = SystemClock.elapsedRealtime();
        int length = media.getDuration();
        if (length > 0) player.duration = length / 1000.0;
        player.rate = 1;
        player.changed();
        sendState();
    }

    /** The picture inside the file, if it has one. Read off the main thread. */
    private void loadCover(LocalLibrary.Track track, int forIndex) {
        new Thread(() -> {
            Bitmap cover = null;
            MediaMetadataRetriever tags = new MediaMetadataRetriever();
            try {
                tags.setDataSource(app, Uri.parse(track.uri));
                byte[] picture = tags.getEmbeddedPicture();
                if (picture != null) cover = BitmapFactory.decodeByteArray(picture, 0, picture.length);
            } catch (RuntimeException e) {
                Log.w(TAG, "No cover in " + track.uri, e);
            } finally {
                LocalLibrary.close(tags);
            }
            if (cover == null) return;
            // Small enough to send to the page and to show on the lock screen.
            int longest = Math.max(cover.getWidth(), cover.getHeight());
            Bitmap found = longest <= 480 ? cover : Bitmap.createScaledBitmap(cover,
                    cover.getWidth() * 480 / longest, cover.getHeight() * 480 / longest, true);
            ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
            found.compress(Bitmap.CompressFormat.JPEG, 80, jpeg);
            String data = "data:image/jpeg;base64,"
                    + Base64.encodeToString(jpeg.toByteArray(), Base64.NO_WRAP);
            handler.post(() -> {
                // The song may have changed while the cover was being read.
                if (active && index == forIndex) {
                    player.art = found;
                    this.cover = data;
                    player.changed();
                    sendState();
                }
            });
        }, "local-cover").start();
    }
}
