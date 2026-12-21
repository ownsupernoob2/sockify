package com.sockify;

import android.content.ContentResolver;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The music files the user has pointed us at: folders they picked with Android's own folder
 * picker, so we can read only what they chose. What was found is remembered, so that the next
 * scan only has to look inside files it has not seen.
 */
final class LocalLibrary {
    private static final String TAG = "Sockify";
    private static final String[] EXTENSIONS = {".mp3", ".m4a", ".aac", ".flac", ".ogg", ".oga",
            ".opus", ".wav", ".wma", ".mka"};
    private static final int DEPTH = 12;

    static final class Track {
        final String uri;
        final String title;
        final String artist;
        final long ms;

        Track(String uri, String title, String artist, long ms) {
            this.uri = uri;
            this.title = title;
            this.artist = artist;
            this.ms = ms;
        }
    }

    private LocalLibrary() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("local", Context.MODE_PRIVATE);
    }

    /** The folders' addresses, in the order they were added. */
    static List<String> folders(Context context) {
        String saved = prefs(context).getString("folders", "");
        List<String> all = new ArrayList<>();
        for (String folder : saved.split("\n")) {
            if (!folder.isEmpty()) all.add(folder);
        }
        return all;
    }

    static void addFolder(Context context, Uri tree) {
        Set<String> all = new LinkedHashSet<>(folders(context));
        all.add(tree.toString());
        save(context, all);
    }

    static void removeFolder(Context context, String tree) {
        Set<String> all = new LinkedHashSet<>(folders(context));
        all.remove(tree);
        save(context, all);
        try {
            context.getContentResolver().releasePersistableUriPermission(Uri.parse(tree),
                    android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException e) {
            Log.w(TAG, "That folder was not held", e);
        }
    }

    private static void save(Context context, Set<String> all) {
        StringBuilder text = new StringBuilder();
        for (String folder : all) text.append(folder).append('\n');
        prefs(context).edit().putString("folders", text.toString()).apply();
    }

    /** What the last scan found, without looking at any file. */
    static List<Track> remembered(Context context) {
        return new ArrayList<>(readCache(context).values());
    }

    /** Looks through every folder. Slow with many files: call it off the main thread. */
    static List<Track> scan(Context context) {
        Map<String, Track> cache = readCache(context);
        List<Track> found = new ArrayList<>();
        for (String folder : folders(context)) {
            Uri tree = Uri.parse(folder);
            try {
                walk(context, tree, DocumentsContract.getTreeDocumentId(tree), cache, found, 0);
            } catch (RuntimeException e) {
                // The folder was moved or its permission was taken away.
                Log.w(TAG, "Could not read " + folder, e);
            }
        }
        sort(found);
        writeCache(context, found);
        return found;
    }

    private static void sort(List<Track> tracks) {
        Collections.sort(tracks, (a, b) -> {
            int by = a.artist.compareToIgnoreCase(b.artist);
            return by != 0 ? by : a.title.compareToIgnoreCase(b.title);
        });
    }

    private static void walk(Context context, Uri tree, String parent, Map<String, Track> cache,
                             List<Track> found, int depth) {
        if (depth > DEPTH) return;
        ContentResolver resolver = context.getContentResolver();
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent);
        List<String> folders = new ArrayList<>();
        List<String[]> files = new ArrayList<>();
        try (Cursor cursor = resolver.query(children, new String[]{
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (cursor == null) return;
            while (cursor.moveToNext()) {
                String id = cursor.getString(0);
                String name = cursor.getString(1);
                String mime = cursor.getString(2);
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) folders.add(id);
                else if (isAudio(name, mime)) files.add(new String[]{id, name});
            }
        }
        for (String[] file : files) {
            Uri document = DocumentsContract.buildDocumentUriUsingTree(tree, file[0]);
            Track known = cache.get(document.toString());
            found.add(known != null ? known : read(context, document, file[1]));
        }
        for (String folder : folders) walk(context, tree, folder, cache, found, depth + 1);
    }

    private static boolean isAudio(String name, String mime) {
        if (mime != null && mime.startsWith("audio/")) return true;
        String lower = name == null ? "" : name.toLowerCase(Locale.ROOT);
        for (String extension : EXTENSIONS) {
            if (lower.endsWith(extension)) return true;
        }
        return false;
    }

    /** Title, artist and length from the file's tags, or the file's name when it has none. */
    private static Track read(Context context, Uri document, String fileName) {
        String title = null;
        String artist = null;
        long ms = 0;
        MediaMetadataRetriever tags = new MediaMetadataRetriever();
        try {
            tags.setDataSource(context, document);
            title = tags.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            artist = tags.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST);
            if (artist == null) artist = tags.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST);
            String length = tags.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            if (length != null) ms = Long.parseLong(length);
        } catch (RuntimeException e) {
            Log.w(TAG, "No tags in " + fileName, e);
        } finally {
            close(tags);
        }
        if (title == null || title.trim().isEmpty()) title = withoutExtension(fileName);
        if (artist == null || artist.trim().isEmpty()) artist = "Unknown artist";
        return new Track(document.toString(), clean(title), clean(artist), ms);
    }

    /** Newer Android declares that letting go can fail; there is nothing to do if it does. */
    static void close(MediaMetadataRetriever tags) {
        try {
            tags.release();
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Could not let go of a file", e);
        }
    }

    private static String withoutExtension(String name) {
        int dot = name == null ? -1 : name.lastIndexOf('.');
        return name == null ? "Unknown" : dot > 0 ? name.substring(0, dot) : name;
    }

    private static String clean(String text) {
        return text.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim();
    }

    private static File cacheFile(Context context) {
        return new File(context.getFilesDir(), "local-library.tsv");
    }

    private static Map<String, Track> readCache(Context context) {
        Map<String, Track> all = new HashMap<>();
        File file = cacheFile(context);
        if (!file.exists()) return all;
        try (BufferedReader in = new BufferedReader(new FileReader(file))) {
            for (String line; (line = in.readLine()) != null; ) {
                String[] part = line.split("\t");
                if (part.length != 4) continue;
                all.put(part[0], new Track(part[0], part[1], part[2], Long.parseLong(part[3])));
            }
        } catch (IOException | NumberFormatException e) {
            Log.w(TAG, "Could not read the library list", e);
        }
        return all;
    }

    private static void writeCache(Context context, List<Track> tracks) {
        StringBuilder text = new StringBuilder();
        for (Track track : tracks) {
            text.append(track.uri).append('\t').append(track.title).append('\t')
                    .append(track.artist).append('\t').append(track.ms).append('\n');
        }
        try (FileOutputStream out = new FileOutputStream(cacheFile(context))) {
            out.write(text.toString().getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(TAG, "Could not save the library list", e);
        }
    }

    /** The remembered tracks, in the order they are shown. */
    static List<Track> sortedRemembered(Context context) {
        List<Track> all = remembered(context);
        sort(all);
        return all;
    }
}
