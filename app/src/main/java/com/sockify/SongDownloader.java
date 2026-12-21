package com.sockify;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException;
import org.schabi.newpipe.extractor.search.SearchInfo;
import org.schabi.newpipe.extractor.services.youtube.linkHandler.YoutubeSearchQueryHandlerFactory;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;
import org.schabi.newpipe.extractor.stream.StreamInfoItem;
import org.schabi.newpipe.extractor.InfoItem;
import org.schabi.newpipe.extractor.MediaFormat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Fetches songs that are in a saved playlist but not on the phone: each is looked up on
 * YouTube Music by title and artist, and its audio is saved into the folder the user chose.
 * Files are named "Artist - Title", which is how {@link LocalMatch} finds them again.
 */
final class SongDownloader {
    private static final String TAG = "Sockify";
    private static final String AGENT =
            "Mozilla/5.0 (Windows NT 10.0; rv:128.0) Gecko/20100101 Firefox/128.0";
    private static final int CHUNK = 1 << 20;

    interface Listener {
        /** Called from the download thread. */
        void changed();
    }

    private static boolean ready;
    private static boolean running;
    private static boolean cancelled;
    private static boolean paused;
    private static int endMode;
    private static Context appContext;
    private static final int STOP = 0;
    private static final int PAUSE = 1;
    private static final int DISCARD = 2;
    private static String status = "";
    private static String playlistId = "";
    private static int total;
    private static int finished;
    private static long finishedAt;
    private static final java.util.List<Listener> listeners =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    private SongDownloader() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("local", Context.MODE_PRIVATE);
    }

    /** The folder downloads go to, which Sockify was given permission to write in, or null. */
    static Uri folder(Context context) {
        String saved = prefs(context).getString("download-folder", null);
        return saved == null ? null : Uri.parse(saved);
    }

    static void setFolder(Context context, Uri tree) {
        prefs(context).edit().putString("download-folder", tree.toString()).apply();
    }

    static synchronized boolean isRunning() {
        return running;
    }

    static synchronized String status() {
        return status;
    }

    /** The playlist being downloaded, or "". */
    static synchronized String playlistId() {
        return playlistId;
    }

    static void addListener(Listener one) {
        if (!listeners.contains(one)) listeners.add(one);
    }

    static void removeListener(Listener one) {
        listeners.remove(one);
    }

    /** Songs done or failed so far, and how many there are. */
    static synchronized int[] progress() {
        return new int[]{finished, total};
    }

    /** When the last run ended, in uptime milliseconds, or 0. */
    static synchronized long finishedAt() {
        return finishedAt;
    }

    static synchronized boolean isPaused() {
        return paused;
    }

    /** Stops after the song in hand; what is saved stays, and the rest of the queue is dropped. */
    static void cancel() {
        end(STOP);
    }

    /** Stops after the song in hand, keeping the queue so that it can be resumed. */
    static void pauseRun() {
        end(PAUSE);
    }

    /** Stops, and removes the songs this run saved. */
    static void discard() {
        end(DISCARD);
    }

    private static void end(int mode) {
        Context context;
        List<Uri> gone = new ArrayList<>();
        synchronized (SongDownloader.class) {
            if (running) {
                endMode = mode;
                cancelled = true;
                return;
            }
            if (!paused) return;
            // Paused, so no thread is left to do it.
            context = appContext;
            paused = false;
            if (mode == PAUSE) {
                paused = true;
                return;
            }
            tidy(mode, gone);
            status = mode == DISCARD ? "Cancelled" : "Stopped";
        }
        removeFiles(context, gone);
        for (Listener one : listeners) one.changed();
    }

    /** Drops what a stop or cancel leaves behind; call with the lock held. */
    private static void tidy(int mode, List<Uri> gone) {
        for (java.util.Iterator<Item> it = items.iterator(); it.hasNext(); ) {
            Item one = it.next();
            if (mode == DISCARD && one.state == DONE && one.file != null) gone.add(one.file);
            if (mode == DISCARD || one.state == QUEUED) it.remove();
        }
        total = items.size();
        finished = 0;
        for (Item one : items) if (one.state == DONE || one.state == FAILED) finished++;
    }

    private static void removeFiles(Context context, List<Uri> files) {
        for (Uri file : files) {
            try {
                DocumentsContract.deleteDocument(context.getContentResolver(), file);
            } catch (Exception e) {
                Log.w(TAG, "Could not remove " + file, e);
            }
        }
    }

    /** Carries on with a paused queue. */
    static boolean resume() {
        Context context;
        synchronized (SongDownloader.class) {
            if (running || !paused || appContext == null) return false;
            context = appContext;
            Uri tree = folder(context);
            if (tree == null) return false;
            paused = false;
            cancelled = false;
            finishedAt = 0;
            running = true;
        }
        launch(context, folder(context));
        for (Listener one : listeners) one.changed();
        return true;
    }

    private static String key(String title, String artists) {
        return (title + "|" + artists.split(",")[0]).trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static synchronized boolean isCancelled() {
        return cancelled;
    }

    private static void report(String text) {
        synchronized (SongDownloader.class) {
            status = text;
        }
        for (Listener one : listeners) one.changed();
    }

    static final int QUEUED = 0;
    static final int ACTIVE = 1;
    static final int DONE = 2;
    static final int FAILED = 3;

    /** One song of the run: where it is, and why it failed if it did. */
    static final class Item {
        final String title;
        final String artists;
        final String cover;
        Uri file;
        int state = QUEUED;
        String error = "";

        Item(String title, String artists, String cover) {
            this.title = title;
            this.artists = artists;
            this.cover = cover;
        }

        Item copy() {
            Item one = new Item(title, artists, cover);
            one.state = state;
            one.error = error;
            return one;
        }
    }

    private static final List<Item> items = new ArrayList<>();

    /** The songs of this run, and the one before it until another starts, as they are now. */
    static synchronized List<Item> items() {
        List<Item> copy = new ArrayList<>();
        for (Item one : items) copy.add(one.copy());
        return copy;
    }

    /** Forgets a finished run, once its errors have been seen. */
    static synchronized void clearFinished() {
        if (!running && !paused) {
            items.clear();
            status = "";
            finished = 0;
            total = 0;
        }
    }

    /**
     * Downloads the songs ({title, artists, cover}) in turn, on a thread of its own. While one is
     * running, more are added to the end of it.
     */
    static boolean start(Context context, String playlist, List<String[]> songs) {
        Uri tree = folder(context);
        if (tree == null || songs.isEmpty()) return false;
        synchronized (SongDownloader.class) {
            appContext = context.getApplicationContext();
            if (!running) {
                if (!paused) {
                    items.clear();
                    finished = 0;
                }
                paused = false;
                cancelled = false;
                finishedAt = 0;
                playlistId = playlist;
            }
            for (String[] song : songs) {
                // The same song twice, in this list or already queued or saved, is fetched once.
                boolean twice = false;
                for (Item one : items) {
                    if (one.state != FAILED && key(one.title, one.artists).equals(key(song[0], song[1]))) {
                        twice = true;
                    }
                }
                if (!twice) items.add(new Item(song[0], song[1], song.length > 2 ? song[2] : ""));
            }
            total = items.size();
            if (running) {
                for (Listener one : listeners) one.changed();
                return true;
            }
            running = true;
        }
        launch(context.getApplicationContext(), tree);
        return true;
    }

    private static void launch(Context app, Uri tree) {
        DownloadService.begin(app);
        new Thread(() -> {
            while (true) {
                Item item = null;
                synchronized (SongDownloader.class) {
                    if (!cancelled) {
                        for (Item one : items) {
                            if (one.state == QUEUED) {
                                item = one;
                                break;
                            }
                        }
                    }
                    if (item == null) {
                        running = false;
                        playlistId = "";
                        finishedAt = android.os.SystemClock.uptimeMillis();
                        break;
                    }
                    item.state = ACTIVE;
                }
                report("Downloading " + (finishedCount() + 1) + " of " + totalCount() + ": " + item.title);
                // The source now and then refuses an address it just gave out, and after many songs
                // in a row asks to slow down: a fresh try works, and slowing down needs a wait.
                String error = "";
                boolean saved = false;
                int[] waits = {25, 60, 120};
                int slowed = 0;
                int plain = 0;
                boolean again = true;
                while (again && !saved && !isCancelled()) {
                    again = false;
                    try {
                        item.file = download(app, tree, item.title, item.artists, item.cover);
                        saved = true;
                    } catch (Exception e) {
                        Log.w(TAG, "Could not download " + item.title, e);
                        error = explain(e);
                        if (limited(e)) {
                            // Asked to slow down: wait, each time longer, then try again.
                            if (slowed < waits.length) {
                                setNote(item, "Too many requests, waiting a moment");
                                pause(waits[slowed++] * 1000L);
                                setNote(item, "");
                                again = true;
                            }
                        } else if (++plain < 3) {
                            again = true;
                        }
                    }
                }
                if (!saved && isCancelled()) {
                    // Interrupted on purpose: not a failure, and it goes back in the queue.
                    synchronized (SongDownloader.class) {
                        item.state = QUEUED;
                        item.error = "";
                    }
                    continue;
                }
                if (saved) pause(1500); // Gently, or the source starts refusing.
                synchronized (SongDownloader.class) {
                    item.state = saved ? DONE : FAILED;
                    item.error = saved ? "" : error;
                    finished++;
                }
                for (Listener one : listeners) one.changed();
            }
            int mode = STOP;
            boolean wasCancelled;
            List<Uri> gone = new ArrayList<>();
            synchronized (SongDownloader.class) {
                wasCancelled = cancelled;
                mode = endMode;
                endMode = STOP;
                if (wasCancelled) {
                    if (mode == PAUSE) paused = true;
                    else tidy(mode, gone);
                }
            }
            removeFiles(app, gone);
            int done = 0;
            int failed = 0;
            synchronized (SongDownloader.class) {
                for (Item one : items) {
                    if (one.state == DONE) done++;
                    else if (one.state == FAILED) failed++;
                }
            }
            String songsText = done + (done == 1 ? " song" : " songs");
            report(wasCancelled && mode == PAUSE ? "Paused"
                    : wasCancelled && mode == DISCARD ? "Cancelled"
                    : isCancelled() ? "Stopped after " + songsText
                    : failed == 0 ? "Downloaded " + songsText
                    : "Downloaded " + done + ", " + failed + " failed");
        }, "song-download").start();
    }

    private static synchronized int finishedCount() {
        return finished;
    }

    private static synchronized int totalCount() {
        return total;
    }

    private static void setNote(Item item, String note) {
        synchronized (SongDownloader.class) {
            item.error = note;
        }
        for (Listener one : listeners) one.changed();
    }

    /** Waits, in small steps so that stopping is not held up. */
    private static void pause(long millis) {
        long until = android.os.SystemClock.uptimeMillis() + millis;
        while (!isCancelled() && android.os.SystemClock.uptimeMillis() < until) {
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private static boolean limited(Exception e) {
        String text = String.valueOf(e.getMessage()).toLowerCase(java.util.Locale.ROOT);
        return e instanceof ReCaptchaException || text.contains("blocked") || text.contains("sign in")
                || text.contains("bot") || text.contains("429") || text.contains("too many")
                || text.contains("captcha");
    }

    /** Puts the songs that failed back in the queue and starts again. */
    static boolean retryFailed(Context context) {
        List<String[]> again = new ArrayList<>();
        synchronized (SongDownloader.class) {
            for (java.util.Iterator<Item> it = items.iterator(); it.hasNext(); ) {
                Item one = it.next();
                if (one.state == FAILED) {
                    again.add(new String[]{one.title, one.artists, one.cover});
                    it.remove();
                    finished--;
                }
            }
        }
        return !again.isEmpty() && start(context, playlistId, again);
    }

    private static String explain(Exception e) {
        String text = String.valueOf(e.getMessage());
        if (limited(e)) return "Too many requests, try again later";
        if (text.contains("403")) return "The download was refused";
        if (text.startsWith("Nothing found")) return "Couldn't find this song";
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.SocketTimeoutException
                || e instanceof java.net.SocketException) {
            return "No connection";
        }
        return text.length() > 80 ? text.substring(0, 80) : text;
    }

    private static synchronized void init() {
        if (ready) return;
        NewPipe.init(new Http());
        ready = true;
    }

    private static Uri download(Context context, Uri tree, String title, String artists,
                                String coverAddress) throws Exception {
        init();
        String first = artists.split(",")[0].trim();
        String query = first + " " + title;

        StreamInfoItem hit = search(query, YoutubeSearchQueryHandlerFactory.MUSIC_SONGS);
        if (hit == null) hit = search(query, YoutubeSearchQueryHandlerFactory.VIDEOS);
        if (hit == null) throw new IOException("Nothing found for " + query);

        StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, hit.getUrl());
        AudioStream best = null;
        for (AudioStream one : info.getAudioStreams()) {
            if (!one.isUrl() || one.getContent() == null) continue;
            if (best == null || rank(one) > rank(best)) best = one;
        }
        if (best == null) throw new IOException("No audio for " + query);

        MediaFormat format = best.getFormat();
        String suffix = format == null ? "m4a" : format.getSuffix();
        String mime = format == null ? "audio/mp4" : format.getMimeType();
        String name = safe(first + " - " + title) + "." + suffix;

        ContentResolver resolver = context.getContentResolver();
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree,
                DocumentsContract.getTreeDocumentId(tree));
        // Already in the folder under this name: keep that one rather than making a copy.
        Uri there = existing(resolver, tree, safe(first + " - " + title));
        if (there != null) return there;
        Uri file = DocumentsContract.createDocument(resolver, parent, mime, name);
        if (file == null) throw new IOException("Could not create " + name);
        boolean saved = false;
        byte[] cover = format == MediaFormat.M4A ? cover(coverAddress, info) : null;
        try (OutputStream raw = resolver.openOutputStream(file)) {
            if (raw == null) throw new IOException("Could not open " + name);
            // YouTube's audio has no tags, so the title, artist and cover are written into it.
            try (OutputStream out = format == MediaFormat.M4A
                    ? new Mp4Tagger.Stream(raw, title, artists, cover) : raw) {
                fetch(best.getContent(), out);
            }
            saved = true;
            return file;
        } finally {
            if (!saved) {
                try {
                    DocumentsContract.deleteDocument(resolver, file);
                } catch (Exception e) {
                    Log.w(TAG, "Could not remove a partial file", e);
                }
            }
        }
    }

    /** The file in the folder called this, whatever its type, or null. */
    private static Uri existing(ContentResolver resolver, Uri tree, String base) {
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree,
                DocumentsContract.getTreeDocumentId(tree));
        try (android.database.Cursor cursor = resolver.query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            while (cursor != null && cursor.moveToNext()) {
                String name = cursor.getString(1);
                int dot = name == null ? -1 : name.lastIndexOf('.');
                String stem = dot > 0 ? name.substring(0, dot) : name;
                if (stem != null && stem.equalsIgnoreCase(base)) {
                    return DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not look in the folder", e);
        }
        return null;
    }

    /** Spotify's cover for the song if the page showed one, else the picture YouTube has for it. */
    private static byte[] cover(String address, StreamInfo info) {
        List<String> tries = new ArrayList<>();
        if (address != null && address.startsWith("https://i.scdn.co/")) {
            tries.add(address.replaceFirst("(ab67616d0000)[0-9a-f]{4}", "$1b273"));
            tries.add(address);
        }
        String widest = null;
        int width = -1;
        for (org.schabi.newpipe.extractor.Image image : info.getThumbnails()) {
            if (image.getWidth() > width) {
                width = image.getWidth();
                widest = image.getUrl();
            }
        }
        if (widest != null) tries.add(widest);
        for (String one : tries) {
            try {
                return bytes(one);
            } catch (IOException e) {
                Log.w(TAG, "No cover from " + one, e);
            }
        }
        return null;
    }

    private static byte[] bytes(String address) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", AGENT);
        try (InputStream in = connection.getInputStream()) {
            ByteArrayOutputStream all = new ByteArrayOutputStream();
            byte[] chunk = new byte[16 * 1024];
            for (int n; (n = in.read(chunk)) > 0; ) {
                all.write(chunk, 0, n);
                if (all.size() > 3 << 20) throw new IOException("Cover too large");
            }
            if (all.size() == 0) throw new IOException("Empty cover");
            return all.toByteArray();
        } finally {
            connection.disconnect();
        }
    }

    private static StreamInfoItem search(String query, String filter) throws Exception {
        SearchInfo result = SearchInfo.getInfo(ServiceList.YouTube,
                ServiceList.YouTube.getSearchQHFactory().fromQuery(query,
                        Collections.singletonList(filter), ""));
        for (InfoItem item : result.getRelatedItems()) {
            if (item instanceof StreamInfoItem) return (StreamInfoItem) item;
        }
        return null;
    }

    /** Prefers AAC in an m4a file, which every phone plays and Sockify can read the length of. */
    private static int rank(AudioStream stream) {
        int score = Math.max(stream.getAverageBitrate(), 0);
        if (stream.getFormat() == MediaFormat.M4A) score += 100000;
        return score;
    }

    private static String safe(String name) {
        String clean = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", " ").replaceAll("\\s+", " ").trim();
        return clean.length() > 120 ? clean.substring(0, 120).trim() : clean;
    }

    /** YouTube slows a file asked for in one piece, so it is asked for a megabyte at a time. */
    private static void fetch(String address, OutputStream out) throws IOException {
        long from = 0;
        long total = -1;
        byte[] buffer = new byte[16 * 1024];
        while (total < 0 || from < total) {
            HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("User-Agent", AGENT);
            connection.setRequestProperty("Range", "bytes=" + from + "-" + (from + CHUNK - 1));
            try {
                int code = connection.getResponseCode();
                if (code != 200 && code != 206) throw new IOException("HTTP " + code);
                String range = connection.getHeaderField("Content-Range");
                if (range != null && range.contains("/")) {
                    total = Long.parseLong(range.substring(range.indexOf('/') + 1).trim());
                } else {
                    total = from + connection.getContentLengthLong();
                }
                long got = 0;
                try (InputStream in = connection.getInputStream()) {
                    for (int n; (n = in.read(buffer)) > 0; ) {
                        if (isCancelled()) throw new IOException("Cancelled");
                        out.write(buffer, 0, n);
                        got += n;
                    }
                }
                if (got == 0) throw new IOException("Empty reply");
                from += got;
                if (code == 200) return;
            } finally {
                connection.disconnect();
            }
        }
    }

    /** What NewPipe needs to talk to YouTube. */
    private static final class Http extends Downloader {
        @Override
        public Response execute(Request request) throws IOException, ReCaptchaException {
            HttpURLConnection connection =
                    (HttpURLConnection) new URL(request.url()).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setRequestMethod(request.httpMethod());
            connection.setRequestProperty("User-Agent", AGENT);
            for (Map.Entry<String, List<String>> header : request.headers().entrySet()) {
                connection.setRequestProperty(header.getKey(), null);
                for (String value : header.getValue()) {
                    connection.addRequestProperty(header.getKey(), value);
                }
            }
            byte[] data = request.dataToSend();
            if (data != null) {
                connection.setDoOutput(true);
                connection.setFixedLengthStreamingMode(data.length);
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(data);
                }
            }
            try {
                int code = connection.getResponseCode();
                if (code == 429) throw new ReCaptchaException("YouTube asked for a check", request.url());
                InputStream in = code >= 400 ? connection.getErrorStream() : connection.getInputStream();
                ByteArrayOutputStream body = new ByteArrayOutputStream();
                if (in != null) {
                    try (InputStream stream = in) {
                        byte[] chunk = new byte[8192];
                        for (int n; (n = stream.read(chunk)) > 0; ) body.write(chunk, 0, n);
                    }
                }
                Map<String, List<String>> headers = new java.util.HashMap<>();
                for (Map.Entry<String, List<String>> entry : connection.getHeaderFields().entrySet()) {
                    if (entry.getKey() != null) headers.put(entry.getKey(), new ArrayList<>(entry.getValue()));
                }
                return new Response(code, connection.getResponseMessage(), headers,
                        new String(body.toByteArray(), StandardCharsets.UTF_8),
                        connection.getURL().toString());
            } finally {
                connection.disconnect();
            }
        }
    }
}
