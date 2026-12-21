package com.sockify;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * Writes a song's title, artist and cover into an m4a file as it is saved, since the audio
 * YouTube serves carries none of that. Players read these tags from the file itself.
 */
final class Mp4Tagger {
    private static final int LARGEST_HEAD = 1 << 20;

    private Mp4Tagger() {
    }

    /** Passes the file through, adding the tags to its header on the way. */
    static final class Stream extends OutputStream {
        private final OutputStream out;
        private final byte[] tags;
        private final ByteArrayOutputStream head = new ByteArrayOutputStream();
        private boolean done;

        Stream(OutputStream out, String title, String artist, byte[] cover) {
            this.out = out;
            this.tags = tags(title, artist, cover);
        }

        @Override
        public void write(int b) throws IOException {
            write(new byte[]{(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            if (done) {
                out.write(bytes, offset, length);
                return;
            }
            head.write(bytes, offset, length);
            settle();
        }

        /** Until the header is whole there is nothing to write; if it can't be tagged, it goes as is. */
        private void settle() throws IOException {
            byte[] data = head.toByteArray();
            int at = 0;
            while (true) {
                if (at + 8 > data.length) {
                    if (data.length > LARGEST_HEAD) passThrough(data);
                    return;
                }
                long size = u32(data, at);
                String type = new String(data, at + 4, 4, StandardCharsets.ISO_8859_1);
                if (size < 8 || size > LARGEST_HEAD) {
                    passThrough(data);
                    return;
                }
                if (type.equals("moov")) {
                    if (at + size > data.length) return;
                    out.write(data, 0, at);
                    out.write(withTags(data, at, (int) size));
                    out.write(data, at + (int) size, data.length - at - (int) size);
                    done = true;
                    return;
                }
                if (type.equals("mdat") || type.equals("moof")) {
                    passThrough(data);
                    return;
                }
                at += (int) size;
            }
        }

        private void passThrough(byte[] data) throws IOException {
            out.write(data);
            done = true;
        }

        /** The moov box with the tags added, and, when sample offsets point past it, moved on. */
        private byte[] withTags(byte[] data, int at, int size) {
            byte[] moov = new byte[size + tags.length];
            System.arraycopy(data, at, moov, 0, size);
            System.arraycopy(tags, 0, moov, size, tags.length);
            put32(moov, 0, moov.length);
            if (!contains(moov, "mvex", size)) shiftOffsets(moov, size, tags.length);
            return moov;
        }

        @Override
        public void flush() throws IOException {
            if (done) out.flush();
        }

        @Override
        public void close() throws IOException {
            if (!done) passThrough(head.toByteArray());
            out.close();
        }
    }

    static byte[] tags(String title, String artist, byte[] cover) {
        ByteArrayOutputStream items = new ByteArrayOutputStream();
        add(items, new byte[]{(byte) 0xA9, 'n', 'a', 'm'}, text(title));
        add(items, new byte[]{(byte) 0xA9, 'A', 'R', 'T'}, text(artist));
        add(items, new byte[]{'a', 'A', 'R', 'T'}, text(artist));
        if (cover != null && cover.length > 0) {
            boolean png = cover.length > 3 && cover[0] == (byte) 0x89 && cover[1] == 'P';
            add(items, new byte[]{'c', 'o', 'v', 'r'}, data(png ? 14 : 13, cover));
        }
        byte[] ilst = box("ilst".getBytes(StandardCharsets.ISO_8859_1), items.toByteArray());
        byte[] handler = new byte[]{0, 0, 0, 0, 0, 0, 0, 0, 'm', 'd', 'i', 'r', 'a', 'p', 'p', 'l',
                0, 0, 0, 0, 0, 0, 0, 0, 0};
        byte[] hdlr = box("hdlr".getBytes(StandardCharsets.ISO_8859_1), handler);
        ByteArrayOutputStream meta = new ByteArrayOutputStream();
        meta.write(0);
        meta.write(0);
        meta.write(0);
        meta.write(0);
        meta.write(hdlr, 0, hdlr.length);
        meta.write(ilst, 0, ilst.length);
        byte[] metaBox = box("meta".getBytes(StandardCharsets.ISO_8859_1), meta.toByteArray());
        return box("udta".getBytes(StandardCharsets.ISO_8859_1), metaBox);
    }

    private static void add(ByteArrayOutputStream items, byte[] type, byte[] data) {
        byte[] item = box(type, data);
        items.write(item, 0, item.length);
    }

    private static byte[] text(String value) {
        return data(1, value == null ? new byte[0] : value.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] data(int kind, byte[] payload) {
        byte[] body = new byte[8 + payload.length];
        put32(body, 0, kind);
        System.arraycopy(payload, 0, body, 8, payload.length);
        return box("data".getBytes(StandardCharsets.ISO_8859_1), body);
    }

    private static byte[] box(byte[] type, byte[] payload) {
        byte[] box = new byte[8 + payload.length];
        put32(box, 0, box.length);
        System.arraycopy(type, 0, box, 4, 4);
        System.arraycopy(payload, 0, box, 8, payload.length);
        return box;
    }

    private static void shiftOffsets(byte[] moov, int end, int by) {
        for (int i = 4; i + 16 <= end; i++) {
            boolean small = moov[i] == 's' && moov[i + 1] == 't' && moov[i + 2] == 'c' && moov[i + 3] == 'o';
            boolean large = moov[i] == 'c' && moov[i + 1] == 'o' && moov[i + 2] == '6' && moov[i + 3] == '4';
            if (!small && !large) continue;
            long count = u32(moov, i + 8);
            int width = small ? 4 : 8;
            int first = i + 12;
            if (first + count * width > end) continue;
            for (int k = 0; k < count; k++) {
                int pos = first + k * width;
                if (small) {
                    put32(moov, pos, u32(moov, pos) + by);
                } else {
                    long value = 0;
                    for (int b = 0; b < 8; b++) value = (value << 8) | (moov[pos + b] & 0xFF);
                    value += by;
                    for (int b = 7; b >= 0; b--) {
                        moov[pos + b] = (byte) value;
                        value >>= 8;
                    }
                }
            }
        }
    }

    private static boolean contains(byte[] data, String type, int end) {
        byte[] wanted = type.getBytes(StandardCharsets.ISO_8859_1);
        for (int i = 4; i + 4 <= end; i++) {
            if (data[i] == wanted[0] && data[i + 1] == wanted[1] && data[i + 2] == wanted[2]
                    && data[i + 3] == wanted[3]) {
                return true;
            }
        }
        return false;
    }

    private static long u32(byte[] data, int at) {
        return ((data[at] & 0xFFL) << 24) | ((data[at + 1] & 0xFFL) << 16)
                | ((data[at + 2] & 0xFFL) << 8) | (data[at + 3] & 0xFFL);
    }

    private static void put32(byte[] data, int at, long value) {
        data[at] = (byte) (value >> 24);
        data[at + 1] = (byte) (value >> 16);
        data[at + 2] = (byte) (value >> 8);
        data[at + 3] = (byte) value;
    }
}
