package com.sockify;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;

/**
 * How each advertisement break went, judged by how long the user was held up by it, whatever
 * got them past it. Kept on the phone and never sent anywhere. Main thread only.
 */
final class AdStats {
    static final int SKIPPED = 0;
    static final int MUTED = 1;
    static final int HEARD = 2;
    /** A break over this soon counts as skipped. */
    static final int QUICK_SECONDS = 12;
    private static final int KEEP = 20;

    static final class Break {
        final long at;
        final int seconds;
        final int outcome;

        Break(long at, int seconds, int outcome) {
            this.at = at;
            this.seconds = seconds;
            this.outcome = outcome;
        }
    }

    /** Totals by outcome, the time spent in breaks, and the latest breaks, newest first. */
    final int[] counts = new int[3];
    long totalSeconds;
    long since;
    final List<Break> recent = new ArrayList<>();

    int total() {
        return counts[SKIPPED] + counts[MUTED] + counts[HEARD];
    }

    static void record(Context context, int seconds, boolean skipping, boolean muting) {
        int outcome = skipping && seconds <= QUICK_SECONDS ? SKIPPED : muting ? MUTED : HEARD;
        SharedPreferences prefs = prefs(context);
        long now = System.currentTimeMillis();
        StringBuilder recent = new StringBuilder().append(now).append(',').append(seconds)
                .append(',').append(outcome);
        String[] old = prefs.getString("recent", "").split(";");
        for (int i = 0; i < old.length && i < KEEP - 1; i++) {
            if (!old[i].isEmpty()) recent.append(';').append(old[i]);
        }
        prefs.edit()
                .putInt("count" + outcome, prefs.getInt("count" + outcome, 0) + 1)
                .putLong("seconds", prefs.getLong("seconds", 0) + seconds)
                .putLong("since", prefs.getLong("since", now))
                .putString("recent", recent.toString())
                .apply();
    }

    static AdStats read(Context context) {
        SharedPreferences prefs = prefs(context);
        AdStats stats = new AdStats();
        for (int i = 0; i < 3; i++) stats.counts[i] = prefs.getInt("count" + i, 0);
        stats.totalSeconds = prefs.getLong("seconds", 0);
        stats.since = prefs.getLong("since", 0);
        for (String entry : prefs.getString("recent", "").split(";")) {
            String[] parts = entry.split(",");
            if (parts.length != 3) continue;
            stats.recent.add(new Break(Long.parseLong(parts[0]), Integer.parseInt(parts[1]),
                    Integer.parseInt(parts[2])));
        }
        return stats;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("adstats", Context.MODE_PRIVATE);
    }
}
