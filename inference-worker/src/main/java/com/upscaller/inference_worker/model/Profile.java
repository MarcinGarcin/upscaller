package com.upscaller.inference_worker.model;

/** Requested quality/cost trade-off. */
public enum Profile {
    FAST, BALANCED, QUALITY;

    public static Profile parse(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        try {
            return valueOf(s.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
