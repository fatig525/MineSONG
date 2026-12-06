package com.sevensins.music.util;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

/** Minimal ID3v2.3/2.4 reader: title, artist, album and embedded cover art. */
public final class Id3 {
    public static final class Tags {
        public String title, artist, album;
        public byte[] art;
    }

    private Id3() {}

    public static Tags read(Path path, boolean withArt) {
        Tags t = new Tags();
        try (RandomAccessFile f = new RandomAccessFile(path.toFile(), "r")) {
            byte[] h = new byte[10];
            if (f.read(h) < 10 || h[0] != 'I' || h[1] != 'D' || h[2] != '3') return t;
            int ver = h[3] & 0xFF;
            if (ver < 3) return t;
            long tagEnd = 10 + synchsafe(h, 6);
            long pos = 10;
            if ((h[5] & 0x40) != 0) {
                byte[] e = new byte[4];
                f.seek(pos);
                f.readFully(e);
                pos += ver == 4 ? synchsafe(e, 0) : (readInt(e, 0) + 4L);
            }
            byte[] fh = new byte[10];
            while (pos + 10 <= tagEnd) {
                f.seek(pos);
                if (f.read(fh) < 10 || fh[0] == 0) break;
                String id = new String(fh, 0, 4, StandardCharsets.ISO_8859_1);
                int size = ver == 4 ? synchsafe(fh, 4) : readInt(fh, 4);
                long body = pos + 10;
                if (size <= 0 || body + size > tagEnd) break;
                boolean text = id.equals("TIT2") || id.equals("TPE1") || id.equals("TALB");
                boolean pic = withArt && id.equals("APIC") && t.art == null && size < 12_000_000;
                if (text || pic) {
                    byte[] data = new byte[size];
                    f.seek(body);
                    f.readFully(data);
                    switch (id) {
                        case "TIT2" -> t.title = text(data);
                        case "TPE1" -> t.artist = text(data);
                        case "TALB" -> t.album = text(data);
                        case "APIC" -> t.art = apic(data);
                        default -> { }
                    }
                }
                pos = body + size;
            }
        } catch (IOException | RuntimeException ignored) {
            // unreadable tags: caller falls back to the file name
        }
        return t;
    }

    private static int synchsafe(byte[] b, int o) {
        return ((b[o] & 0x7F) << 21) | ((b[o + 1] & 0x7F) << 14) | ((b[o + 2] & 0x7F) << 7) | (b[o + 3] & 0x7F);
    }

    private static int readInt(byte[] b, int o) {
        return ((b[o] & 0xFF) << 24) | ((b[o + 1] & 0xFF) << 16) | ((b[o + 2] & 0xFF) << 8) | (b[o + 3] & 0xFF);
    }

    private static Charset charset(int enc) {
        return switch (enc) {
            case 1 -> StandardCharsets.UTF_16;
            case 2 -> StandardCharsets.UTF_16BE;
            case 3 -> StandardCharsets.UTF_8;
            default -> StandardCharsets.ISO_8859_1;
        };
    }

    private static String text(byte[] d) {
        if (d.length < 2) return null;
        String s = new String(d, 1, d.length - 1, charset(d[0] & 0xFF));
        int z = s.indexOf('\0');
        if (z >= 0) s = s.substring(0, z);
        s = s.trim();
        return s.isEmpty() ? null : s;
    }

    private static byte[] apic(byte[] d) {
        if (d.length < 8) return null;
        int enc = d[0] & 0xFF;
        int i = 1;
        while (i < d.length && d[i] != 0) i++;   // mime type
        i += 2;                                   // terminator + picture type
        if (enc == 0 || enc == 3) {
            while (i < d.length && d[i] != 0) i++;
            i++;
        } else {
            while (i + 1 < d.length && !(d[i] == 0 && d[i + 1] == 0)) i += 2;
            i += 2;
        }
        if (i >= d.length) return null;
        byte[] img = new byte[d.length - i];
        System.arraycopy(d, i, img, 0, img.length);
        return img;
    }
}
