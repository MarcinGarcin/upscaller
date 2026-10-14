package com.upscaller.inference_worker.imaging;

import java.util.Locale;

/** Encodings the worker can write. WebP output would need a native encoder and is not offered. */
public enum OutputFormat {
    PNG("png", "image/png", "png"),
    JPEG("jpeg", "image/jpeg", "jpg");

    public final String imageIoName;
    public final String contentType;
    public final String extension;

    OutputFormat(String imageIoName, String contentType, String extension) {
        this.imageIoName = imageIoName;
        this.contentType = contentType;
        this.extension = extension;
    }

    /** null/blank = PNG. @throws IllegalArgumentException for anything else */
    public static OutputFormat parse(String s) {
        if (s == null || s.isBlank()) {
            return PNG;
        }
        return switch (s.trim().toLowerCase(Locale.ROOT)) {
            case "png" -> PNG;
            case "jpeg", "jpg" -> JPEG;
            default -> throw new IllegalArgumentException("Unsupported output format: " + s);
        };
    }
}
