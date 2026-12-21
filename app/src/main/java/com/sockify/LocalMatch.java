package com.sockify;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds the song on the phone that a Spotify song is. Names are compared loosely: case,
 * accents and things like "(Remastered)" do not matter. Skin.js does the same for rows.
 */
final class LocalMatch {
    private final List<Set<String>> titles = new ArrayList<>();
    /** Null for a file with no artist tag, which then matches on its title alone. */
    private final List<List<String>> artists = new ArrayList<>();

    LocalMatch(List<LocalLibrary.Track> songs) {
        for (LocalLibrary.Track song : songs) {
            Set<String> names = new HashSet<>();
            names.add(plain(song.title));
            int dash = song.title.indexOf(" - ");
            if (dash >= 0) names.add(plain(song.title.substring(dash + 3)));
            names.remove("");
            titles.add(names);
            if (song.artist.equals("Unknown artist")) {
                artists.add(null);
            } else {
                List<String> by = new ArrayList<>();
                for (String one : song.artist.split(";|,|&|/| feat\\.? | x ")) {
                    String name = plain(one);
                    if (!name.isEmpty()) by.add(name);
                }
                artists.add(by);
            }
        }
    }

    static String plain(String text) {
        return Normalizer.normalize(text == null ? "" : text.toLowerCase(Locale.ROOT), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replaceAll("\\(.*?\\)|\\[.*?\\]", "")
                .replaceAll(" - .*$", "")
                .replaceAll("[^a-z0-9]+", " ").trim();
    }

    /** The index of the song on the phone, or -1. Artists are as Spotify lists them. */
    int find(String title, String by) {
        String name = plain(title);
        if (name.isEmpty()) return -1;
        List<String> wanted = new ArrayList<>();
        for (String one : by.split(",")) {
            String artist = plain(one);
            if (!artist.isEmpty()) wanted.add(artist);
        }
        for (int i = 0; i < titles.size(); i++) {
            if (!titles.get(i).contains(name)) continue;
            List<String> mine = artists.get(i);
            if (mine == null) return i;
            for (String a : mine) {
                for (String b : wanted) {
                    if (a.equals(b) || a.contains(b) || b.contains(a)) return i;
                }
            }
        }
        return -1;
    }
}
