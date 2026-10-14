package com.upscaller.inference_worker.imaging;

/** Reads the EXIF orientation tag (0x0112) of a JPEG without any dependency. 1 = upright. */
public final class ExifOrientation {

    private ExifOrientation() {
    }

    /** @return 1..8; 1 when absent, not a JPEG or malformed */
    public static int read(byte[] d) {
        try {
            if (d.length < 4 || (d[0] & 0xFF) != 0xFF || (d[1] & 0xFF) != 0xD8) {
                return 1;
            }
            int pos = 2;
            while (pos + 4 <= d.length) {
                if ((d[pos] & 0xFF) != 0xFF) {
                    return 1;
                }
                int marker = d[pos + 1] & 0xFF;
                if (marker == 0xFF) { // fill byte
                    pos++;
                    continue;
                }
                if (marker == 0xDA || marker == 0xD9) { // start of scan / end of image: no more metadata
                    return 1;
                }
                int len = ((d[pos + 2] & 0xFF) << 8) | (d[pos + 3] & 0xFF);
                if (len < 2) {
                    return 1;
                }
                if (marker == 0xE1 && len >= 8 && matches(d, pos + 4, "Exif\0\0")) {
                    return fromTiff(d, pos + 10, pos + 2 + len);
                }
                pos += 2 + len;
            }
        } catch (RuntimeException e) {
            // malformed metadata must never fail an upscale
        }
        return 1;
    }

    private static boolean matches(byte[] d, int at, String s) {
        if (at + s.length() > d.length) {
            return false;
        }
        for (int i = 0; i < s.length(); i++) {
            if (d[at + i] != (byte) s.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static int fromTiff(byte[] d, int tiff, int end) {
        if (tiff + 8 > end) {
            return 1;
        }
        boolean little;
        if (d[tiff] == 'I' && d[tiff + 1] == 'I') {
            little = true;
        } else if (d[tiff] == 'M' && d[tiff + 1] == 'M') {
            little = false;
        } else {
            return 1;
        }
        int ifd = tiff + (int) u32(d, tiff + 4, little);
        if (ifd < tiff || ifd + 2 > end) {
            return 1;
        }
        int n = u16(d, ifd, little);
        for (int i = 0; i < n; i++) {
            int e = ifd + 2 + 12 * i;
            if (e + 12 > end) {
                return 1;
            }
            if (u16(d, e, little) == 0x0112) {
                int v = u16(d, e + 8, little);
                return v >= 1 && v <= 8 ? v : 1;
            }
        }
        return 1;
    }

    private static int u16(byte[] d, int at, boolean little) {
        int a = d[at] & 0xFF, b = d[at + 1] & 0xFF;
        return little ? (b << 8) | a : (a << 8) | b;
    }

    private static long u32(byte[] d, int at, boolean little) {
        long r = 0;
        for (int i = 0; i < 4; i++) {
            int b = d[at + (little ? 3 - i : i)] & 0xFF;
            r = (r << 8) | b;
        }
        return r;
    }
}
