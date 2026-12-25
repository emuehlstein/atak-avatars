package com.atakmap.android.avatars;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;

import com.atakmap.coremap.log.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * Renders the circular "puck": avatar photo, center-cropped into a circle, with a team-color ring.
 *
 * The ring is not decoration. The stock ATAK glyph encodes team via color, and that is the only
 * piece of information an avatar would otherwise throw away - so it is preserved on the rim.
 *
 * Output is written to disk because {@code Icon} takes a URI, not a Bitmap.
 */
public final class AvatarBitmaps {

    private static final String TAG = "AvatarBitmaps";

    /**
     * SOURCE resolution of the rendered puck in px - not its size on screen.
     *
     * AvatarRenderer declares a smaller, zoom-dependent display size on the Icon and lets ATAK
     * scale this one cached PNG down, so rendering stays high-res and zooming never re-renders.
     * Keep this comfortably above the largest display size.
     */
    public static final int SIZE = 96;

    private AvatarBitmaps() {
    }

    /**
     * Build (or reuse) the puck for a contact.
     *
     * @return a {@code file://} URI for {@link com.atakmap.coremap.maps.assets.Icon}, or null on failure.
     */
    public static String build(String uid, String callsign, int ringColor) {
        File cacheDir = AvatarStore.cacheDir();
        if (cacheDir == null) {
            return null;
        }

        File src = AvatarStore.find(uid, callsign);
        long stamp = src != null ? src.lastModified() : 0L;
        String key = String.format(Locale.US, "%s_%08X_%d_%d.png",
                sanitize(uid), ringColor, SIZE, stamp);
        File out = new File(cacheDir, key);
        if (out.isFile() && out.length() > 0) {
            return "file://" + out.getAbsolutePath();
        }

        Bitmap puck = null;
        try {
            Bitmap photo = src != null ? decode(src, SIZE) : null;
            puck = compose(photo, callsign, ringColor);
            if (photo != null && !photo.isRecycled()) {
                photo.recycle();
            }
            if (puck == null) {
                return null;
            }
            try (OutputStream os = new FileOutputStream(out)) {
                puck.compress(Bitmap.CompressFormat.PNG, 100, os);
            }
            return "file://" + out.getAbsolutePath();
        } catch (Throwable t) {
            Log.e(TAG, "failed to build puck for " + uid, t);
            return null;
        } finally {
            if (puck != null && !puck.isRecycled()) {
                puck.recycle();
            }
        }
    }

    /** Decode downsampled - contact photos are often multi-megapixel and we need 96px. */
    private static Bitmap decode(File f, int target) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        int sample = 1;
        int smaller = Math.min(bounds.outWidth, bounds.outHeight);
        while (smaller / (sample * 2) >= target) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
    }

    private static Bitmap compose(Bitmap photo, String callsign, int ringColor) {
        Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);

        final float ring = Math.max(3f, SIZE / 12f);
        final float cx = SIZE / 2f;
        final float cy = SIZE / 2f;
        final float rOuter = cx - 1f;
        final float rInner = rOuter - ring;

        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        if (photo != null) {
            // Center-crop the photo into the inner circle.
            paint.setColor(Color.BLACK);
            canvas.drawCircle(cx, cy, rInner, paint);
            paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SRC_IN));

            int pw = photo.getWidth();
            int ph = photo.getHeight();
            int side = Math.min(pw, ph);
            Rect srcRect = new Rect((pw - side) / 2, (ph - side) / 2,
                    (pw - side) / 2 + side, (ph - side) / 2 + side);
            RectF dstRect = new RectF(cx - rInner, cy - rInner, cx + rInner, cy + rInner);
            canvas.drawBitmap(photo, srcRect, dstRect, paint);
            paint.setXfermode(null);
        } else {
            // Initials placeholder, filled with a darkened team color so white text stays readable.
            paint.setColor(TeamColors.darken(ringColor, 0.45f));
            canvas.drawCircle(cx, cy, rInner, paint);

            String initials = initials(callsign);
            Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
            text.setColor(Color.WHITE);
            text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
            text.setTextAlign(Paint.Align.CENTER);
            text.setTextSize(rInner * (initials.length() > 1 ? 0.95f : 1.25f));
            Paint.FontMetrics fm = text.getFontMetrics();
            canvas.drawText(initials, cx, cy - (fm.ascent + fm.descent) / 2f, text);
        }

        // Thin dark separator keeps the puck legible over bright imagery.
        paint.setStyle(Paint.Style.STROKE);
        paint.setColor(0x99000000);
        paint.setStrokeWidth(1.5f);
        canvas.drawCircle(cx, cy, rInner + 0.75f, paint);

        // Team-color ring.
        paint.setColor(ringColor);
        paint.setStrokeWidth(ring);
        canvas.drawCircle(cx, cy, rInner + ring / 2f, paint);

        // Outer dark edge, same reason as the inner one.
        paint.setColor(0x66000000);
        paint.setStrokeWidth(1.5f);
        canvas.drawCircle(cx, cy, rOuter, paint);

        return out;
    }

    private static String initials(String callsign) {
        if (callsign == null) {
            return "?";
        }
        String s = callsign.trim();
        if (s.isEmpty()) {
            return "?";
        }
        String[] parts = s.split("[\\s_\\-.]+");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (!p.isEmpty()) {
                sb.append(Character.toUpperCase(p.charAt(0)));
            }
            if (sb.length() == 2) {
                break;
            }
        }
        if (sb.length() == 0) {
            sb.append(Character.toUpperCase(s.charAt(0)));
        }
        return sb.toString();
    }

    private static String sanitize(String s) {
        return s == null ? "unknown" : s.replaceAll("[^A-Za-z0-9._-]", "_");
    }
}
