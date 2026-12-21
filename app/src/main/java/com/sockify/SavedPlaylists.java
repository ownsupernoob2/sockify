package com.sockify;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * Playlists the page has shown while online: only their names and the song titles and artists,
 * so that they can still be listed with no connection, and played from the songs on the phone.
 */
final class SavedPlaylists {
    private static final String TAG = "Sockify";
    private static final int MOST_PLAYLISTS = 300;
    private static final int MOST_SONGS = 5000;

    static final class Playlist {
        final String id;
        final String name;
        /** Each: title, artists, cover address (which may be empty). */
        final List<String[]> songs;

        Playlist(String id, String name, List<String[]> songs) {
            this.id = id;
            this.name = name;
            this.songs = songs;
        }
    }

    private SavedPlaylists() {
    }

    private static File file(Context context) {
        return new File(context.getFilesDir(), "playlists.json");
    }

    private static synchronized JSONObject read(Context context) {
        File file = file(context);
        if (!file.exists()) return new JSONObject();
        try (FileInputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            for (int n; (n = in.read(chunk)) > 0; ) bytes.write(chunk, 0, n);
            return new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException | JSONException | RuntimeException e) {
            Log.w(TAG, "Could not read the saved playlists", e);
            return new JSONObject();
        }
    }

    /**
     * What the page saw of one playlist: {id, name, total, songs: [{p: position, t: title, a: artists, c: cover address}]}.
     * Songs the page has not scrolled to yet keep what was saved before.
     */
    static synchronized void save(Context context, JSONObject seen) {
        try {
            String id = seen.getString("id");
            if (!id.matches("[A-Za-z0-9_]{1,40}")) return;
            String name = seen.getString("name");
            JSONArray songs = seen.getJSONArray("songs");
            int total = Math.min(seen.optInt("total", 0), MOST_SONGS);
            if (name.isEmpty() || songs.length() == 0) return;

            JSONObject all = read(context);
            JSONObject mine = all.optJSONObject(id);
            if (mine == null) {
                if (all.length() >= MOST_PLAYLISTS) return;
                mine = new JSONObject();
                all.put(id, mine);
            }
            JSONObject byPosition = mine.optJSONObject("songs");
            if (byPosition == null) byPosition = new JSONObject();
            for (int i = 0; i < songs.length(); i++) {
                JSONObject one = songs.getJSONObject(i);
                int position = one.getInt("p");
                if (position < 0 || position >= MOST_SONGS) continue;
                byPosition.put(String.valueOf(position),
                        new JSONArray().put(one.getString("t")).put(one.getString("a"))
                                .put(one.optString("c", "")));
            }
            if (total > 0) {
                // The playlist got shorter since it was saved.
                for (Iterator<String> it = byPosition.keys(); it.hasNext(); ) {
                    if (Integer.parseInt(it.next()) >= total) it.remove();
                }
            }
            mine.put("name", name);
            mine.put("songs", byPosition);
            String cover = seen.optString("cover", "");
            if (cover.startsWith("https://i.scdn.co/") && !cover.equals(mine.optString("cover"))) {
                mine.put("cover", cover);
                Thumbs.savePlaylist(context, id, cover);
            }
            try (FileOutputStream out = new FileOutputStream(file(context))) {
                out.write(all.toString().getBytes(StandardCharsets.UTF_8));
            }
        } catch (JSONException | IOException | RuntimeException e) {
            Log.w(TAG, "Could not save a playlist", e);
        }
    }

    /** All of them, by name. */
    static List<Playlist> list(Context context) {
        JSONObject all = read(context);
        List<Playlist> found = new ArrayList<>();
        for (Iterator<String> ids = all.keys(); ids.hasNext(); ) {
            String id = ids.next();
            JSONObject mine = all.optJSONObject(id);
            JSONObject byPosition = mine == null ? null : mine.optJSONObject("songs");
            if (byPosition == null) continue;
            List<Integer> positions = new ArrayList<>();
            for (Iterator<String> it = byPosition.keys(); it.hasNext(); ) {
                try {
                    positions.add(Integer.parseInt(it.next()));
                } catch (NumberFormatException e) {
                    // Not one of ours.
                }
            }
            Collections.sort(positions);
            List<String[]> songs = new ArrayList<>();
            for (int position : positions) {
                JSONArray one = byPosition.optJSONArray(String.valueOf(position));
                if (one != null) songs.add(new String[]{one.optString(0), one.optString(1), one.optString(2)});
            }
            found.add(new Playlist(id, mine.optString("name"), songs));
        }
        Collections.sort(found, (a, b) -> a.name.compareToIgnoreCase(b.name));
        return found;
    }
}
