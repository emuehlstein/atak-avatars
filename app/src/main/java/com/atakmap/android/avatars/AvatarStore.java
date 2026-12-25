package com.atakmap.android.avatars;

import com.atakmap.coremap.filesystem.FileSystemUtils;
import com.atakmap.coremap.log.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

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

    /** True for a filename this store would accept as an avatar source. */
    public static boolean isImage(File f) {
        if (f == null || !f.isFile() || f.length() <= 0) {
            return false;
        }
        String n = f.getName().toLowerCase(Locale.US);
        for (String ext : EXTS) {
            if (n.endsWith(ext)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Every usable source image sitting in the avatars directory, sorted by name.
     *
     * The rendered-puck cache lives in a subdirectory, so a plain file listing already excludes
     * it. Used by the UI to surface images that match no contact - a dropped file whose name does
     * not equal any uid or callsign is silently ignored by {@link #find}, and that is otherwise
     * very hard to notice.
     */
    public static List<File> listImages() {
        List<File> out = new ArrayList<>();
        File d = dir();
        if (d == null || !d.isDirectory()) {
            return out;
        }
        File[] files = d.listFiles();
        if (files == null) {
            return out;
        }
        for (File f : files) {
            if (isImage(f)) {
                out.add(f);
            }
        }
        Collections.sort(out, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return out;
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
