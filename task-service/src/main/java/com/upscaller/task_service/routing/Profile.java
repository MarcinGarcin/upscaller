package com.upscaller.task_service.routing;

import java.util.Locale;

/** Quality/cost trade-off requested by the user or chosen by the router. */
public enum Profile {
    FAST, BALANCED, QUALITY;

    /** @return null for null/blank; throws IllegalArgumentException for unknown values */
    public static Profile parse(String s) {
        if (s == null || s.isBlank()) {
            return null;
        }
        return valueOf(s.trim().toUpperCase(Locale.ROOT));
    }
}
