package com.atakmap.android.avatars;

import android.graphics.Color;

import com.atakmap.android.maps.MapItem;
import com.atakmap.android.util.ATAKUtilities;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Maps ATAK team names to their ARGB colors.
 *
 * The authoritative value at runtime is {@link ATAKUtilities#getIconColor(MapItem)}, which is what
 * ATAK itself uses to tint the stock team glyph. This table is the fallback for when that returns
 * white/unset, and it is also the list of names TAK ships in
 * {@code gov.tak.api.cot.detail.GroupDetailHandler} (verified against the 5.9.0.4 SDK).
 */
public final class TeamColors {

    private static final Map<String, Integer> BY_NAME = new HashMap<>();

    static {
        put("White", 0xFFFFFFFF);
        put("Yellow", 0xFFFFFF00);
        put("Orange", 0xFFFF7F00);
        put("Magenta", 0xFFFF00FF);
        put("Red", 0xFFFF0000);
        put("Maroon", 0xFF7F0000);
        put("Purple", 0xFF7F007F);
        put("Dark Blue", 0xFF00007F);
        put("Blue", 0xFF0000FF);
        put("Cyan", 0xFF00FFFF);
        put("Teal", 0xFF007F7F);
        put("Green", 0xFF00FF00);
        put("Dark Green", 0xFF007F00);
        put("Brown", 0xFF7F3F00);
        put("Pink", 0xFFFF69B4);
    }

    private TeamColors() {
    }

    private static void put(String name, int argb) {
        BY_NAME.put(name.toLowerCase(Locale.US), argb);
    }

    /** Resolve the ring color for a marker: ask ATAK first, fall back to the name table. */
    public static int forMarker(MapItem item) {
        try {
            int c = ATAKUtilities.getIconColor(item);
            // getIconColor() returns opaque white both for "white team" and for "no idea";
            // only trust it when it is actually a color.
            if (c != 0 && (c | 0xFF000000) != 0xFFFFFFFF) {
                return c | 0xFF000000;
            }
        } catch (Throwable ignored) {
            // SDK drift - fall through to the name table.
        }
        return forName(item.getMetaString("team", null));
    }

    /** Resolve a team name (e.g. "Dark Blue") to ARGB. Unknown names render as ATAK's default white. */
    public static int forName(String team) {
        if (team == null) {
            return 0xFFFFFFFF;
        }
        Integer c = BY_NAME.get(team.trim().toLowerCase(Locale.US));
        return c != null ? c : 0xFFFFFFFF;
    }

    /** Darkened variant, used to fill the initials placeholder so white text stays legible. */
    public static int darken(int argb, float factor) {
        int a = Color.alpha(argb);
        int r = Math.round(Color.red(argb) * factor);
        int g = Math.round(Color.green(argb) * factor);
        int b = Math.round(Color.blue(argb) * factor);
        return Color.argb(a, clamp(r), clamp(g), clamp(b));
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : Math.min(v, 255);
    }
}
