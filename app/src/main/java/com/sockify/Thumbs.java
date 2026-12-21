package com.sockify;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Small covers for the On device page, kept in the app's own files so that they show with no
 * signal: a song's from the picture inside its file, a playlist's from when it was saved.
 */
final class Thumbs {
    private static final String TAG = "Sockify";
    private static final int SIZE = 160;

    private Thumbs() {
    }

    private static File dir(Context context) {
        File dir = new File(context.getFilesDir(), "thumbs");
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        return dir;
    }

    private static String hash(String text) {
        try {
            byte[] sum = MessageDigest.getInstance("SHA-1").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (int i = 0; i < 8; i++) hex.append(String.format("%02x", sum[i]));
            return hex.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The cover of a song file as a data address for the page, or "" if it has none. */
    static String song(Context context, String uri) {
        File file = new File(dir(context), "s" + hash(uri) + ".jpg");
        if (!file.exists()) {
            byte[] jpeg = null;
            MediaMetadataRetriever tags = new MediaMetadataRetriever();
            try {
                tags.setDataSource(context, Uri.parse(uri));
                byte[] picture = tags.getEmbeddedPicture();
                if (picture != null) jpeg = small(BitmapFactory.decodeByteArray(picture, 0, picture.length));
            } catch (Exception e) {
                Log.w(TAG, "No cover in " + uri, e);
                return "";
            } finally {
                LocalLibrary.close(tags);
            }
            write(file, jpeg == null ? new byte[0] : jpeg); // Empty: looked, and there is none.
        }
        return read(file);
    }

    /** A saved playlist's own cover, or "". */
    static String playlist(Context context, String id) {
        return read(new File(dir(context), "p" + id + ".jpg"));
    }

    /** Keeps a playlist's cover from the address the page showed. */
    static void savePlaylist(Context context, String id, String address) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(20000);
                try (InputStream in = connection.getInputStream()) {
                    byte[] jpeg = small(BitmapFactory.decodeStream(in));
                    if (jpeg != null) write(new File(dir(app), "p" + id + ".jpg"), jpeg);
                } finally {
                    connection.disconnect();
                }
            } catch (Exception e) {
                Log.w(TAG, "Could not keep the cover of a playlist", e);
            }
        }, "playlist-cover").start();
    }

    private static byte[] small(Bitmap picture) {
        if (picture == null) return null;
        int longest = Math.max(picture.getWidth(), picture.getHeight());
        Bitmap scaled = longest <= SIZE ? picture : Bitmap.createScaledBitmap(picture,
                Math.max(1, picture.getWidth() * SIZE / longest), Math.max(1, picture.getHeight() * SIZE / longest), true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out);
        return out.toByteArray();
    }

    private static void write(File file, byte[] bytes) {
        try (FileOutputStream out = new FileOutputStream(file)) {
            out.write(bytes);
        } catch (IOException e) {
            Log.w(TAG, "Could not keep a cover", e);
        }
    }

    private static String read(File file) {
        if (!file.exists() || file.length() == 0) return "";
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            byte[] bytes = new byte[(int) file.length()];
            int got = 0;
            while (got < bytes.length) {
                int n = in.read(bytes, got, bytes.length - got);
                if (n < 0) break;
                got += n;
            }
            return "data:image/jpeg;base64," + Base64.encodeToString(bytes, 0, got, Base64.NO_WRAP);
        } catch (IOException e) {
            return "";
        }
    }
}
