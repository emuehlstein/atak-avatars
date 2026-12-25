package com.atakmap.android.avatars;

import com.atakmap.coremap.filesystem.FileSystemUtils;
import com.atakmap.coremap.log.Log;

import java.io.File;

/**
 * Locates the source image for a contact.
 *
 * Avatars are deliberately NOT carried over CoT - there is no image field in the position stream,
 * and stuffing one in would bloat every update. Images arrive out of band (data package, Mission
 * sync, or a manual drop) and land in:
 *
 *   /sdcard/atak/avatars/&lt;uid&gt;.png        (preferred - UID is stable)
 *   /sdcard/atak/avatars/&lt;callsign&gt;.png   (convenient - but callsigns change)
 *
 * .jpg and .jpeg are accepted too. Nothing found =&gt; initials placeholder.
 */
public final class AvatarStore {

    private static final String TAG = "AvatarStore";
    private static final String DIR = "avatars";
    private static final String[] EXTS = { ".png", ".jpg", ".jpeg", ".webp" };

    private AvatarStore() {
    }

    /** /sdcard/atak/avatars, created on demand. */
    public static File dir() {
        File d = FileSystemUtils.getItem(DIR);
        if (d != null && !d.exists() && !d.mkdirs()) {
            Log.w(TAG, "could not create " + d);
        }
        return d;
    }

    /** Rendered-puck cache. Safe to delete at any time; it rebuilds. */
    public static File cacheDir() {
        File d = FileSystemUtils.getItem(DIR + File.separator + "cache");
        if (d != null && !d.exists() && !d.mkdirs()) {
            Log.w(TAG, "could not create " + d);
        }
        return d;
    }

    /**
     * @return the source image for this contact, or null to use the initials placeholder.
     */
    public static File find(String uid, String callsign) {
        File d = dir();
        if (d == null || !d.isDirectory()) {
            return null;
        }
        File f = probe(d, uid);
        if (f == null) {
            f = probe(d, callsign);
        }
        return f;
    }

    private static File probe(File dir, String base) {
        if (FileSystemUtils.isEmpty(base)) {
            return null;
        }
        String safe = base.replaceAll("[/\\\\:*?\"<>|]", "_");
        for (String ext : EXTS) {
            File f = new File(dir, safe + ext);
            if (f.isFile() && f.length() > 0) {
                return f;
            }
        }
        return null;
    }
}
