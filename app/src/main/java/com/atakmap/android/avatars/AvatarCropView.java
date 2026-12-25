package com.atakmap.android.avatars;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

/**
 * Pan/pinch an image inside a circular mask and export the result as a square avatar.
 *
 * The mask is drawn as a circle because the puck is a circle - cropping to a square and
 * discovering later that the corners were trimmed is a bad surprise. What you frame is what
 * ends up on the map.
 */
public class AvatarCropView extends View {

    /** Edge of the exported bitmap, px. Matches the puck's source resolution. */
    public static final int EXPORT = AvatarBitmaps.SIZE;

    private Bitmap source;
    private final Matrix matrix = new Matrix();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint scrim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);

    private ScaleGestureDetector scaleDetector;
    private float scale = 1f;
    private float transX;
    private float transY;
    private float lastX;
    private float lastY;
    private boolean initialised;

    public AvatarCropView(Context ctx) {
        super(ctx);
        init(ctx);
    }

    private void init(Context ctx) {
        scrim.setColor(Color.argb(170, 0, 0, 0));
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeWidth(3f);
        ring.setColor(Color.WHITE);
        scaleDetector = new ScaleGestureDetector(ctx,
                new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                    @Override
                    public boolean onScale(ScaleGestureDetector d) {
                        float f = d.getScaleFactor();
                        // Clamp: below 1x the circle would show empty space, and past 8x there
                        // is no detail left to magnify.
                        float want = scale * f;
                        float min = minScale();
                        if (want < min) {
                            want = min;
                        } else if (want > min * 8f) {
                            want = min * 8f;
                        }
                        scale = want;
                        clamp();
                        invalidate();
                        return true;
                    }
                });
    }

    public void setSource(Bitmap bmp) {
        this.source = bmp;
        this.initialised = false;
        invalidate();
    }

    public boolean hasSource() {
        return source != null && !source.isRecycled();
    }

    /** Diameter of the crop circle in view coordinates. */
    private float circle() {
        return Math.min(getWidth(), getHeight()) * 0.8f;
    }

    /** Smallest scale that still covers the whole circle - prevents gaps at the edges. */
    private float minScale() {
        if (!hasSource()) {
            return 1f;
        }
        float c = circle();
        return Math.max(c / source.getWidth(), c / source.getHeight());
    }

    /** Keep the image covering the circle no matter how the user drags it. */
    private void clamp() {
        if (!hasSource()) {
            return;
        }
        float c = circle();
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float w = source.getWidth() * scale;
        float h = source.getHeight() * scale;

        float minX = cx + c / 2f - w;
        float maxX = cx - c / 2f;
        float minY = cy + c / 2f - h;
        float maxY = cy - c / 2f;

        if (transX < minX) {
            transX = minX;
        }
        if (transX > maxX) {
            transX = maxX;
        }
        if (transY < minY) {
            transY = minY;
        }
        if (transY > maxY) {
            transY = maxY;
        }
    }

    private void centre() {
        if (!hasSource()) {
            return;
        }
        scale = minScale();
        transX = (getWidth() - source.getWidth() * scale) / 2f;
        transY = (getHeight() - source.getHeight() * scale) / 2f;
        initialised = true;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (!hasSource()) {
            return;
        }
        if (!initialised && getWidth() > 0) {
            centre();
        }

        matrix.reset();
        matrix.postScale(scale, scale);
        matrix.postTranslate(transX, transY);
        canvas.drawBitmap(source, matrix, paint);

        // Darken everything outside the circle so the framing is unambiguous.
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        float r = circle() / 2f;
        int layer = canvas.saveLayer(0, 0, getWidth(), getHeight(), null);
        canvas.drawRect(0, 0, getWidth(), getHeight(), scrim);
        Paint clear = new Paint(Paint.ANTI_ALIAS_FLAG);
        clear.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.CLEAR));
        canvas.drawCircle(cx, cy, r, clear);
        canvas.restoreToCount(layer);
        canvas.drawCircle(cx, cy, r, ring);
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        scaleDetector.onTouchEvent(ev);
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = ev.getX();
                lastY = ev.getY();
                break;
            case MotionEvent.ACTION_MOVE:
                if (!scaleDetector.isInProgress()) {
                    transX += ev.getX() - lastX;
                    transY += ev.getY() - lastY;
                    lastX = ev.getX();
                    lastY = ev.getY();
                    clamp();
                    invalidate();
                }
                break;
            default:
                break;
        }
        return true;
    }

    /**
     * Render the framed region to a square bitmap.
     *
     * Draws the SOURCE through the same transform rather than grabbing view pixels, so the export
     * is limited by the original image's resolution and not by how big the view happened to be.
     */
    public Bitmap export() {
        if (!hasSource()) {
            return null;
        }
        if (!initialised) {
            centre();
        }
        Bitmap out = Bitmap.createBitmap(EXPORT, EXPORT, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);

        float circle = circle();
        float k = EXPORT / circle;
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;

        Matrix m = new Matrix();
        m.postScale(scale, scale);
        m.postTranslate(transX, transY);
        // Move the circle's top-left corner to the origin, then scale it up to EXPORT px.
        m.postTranslate(-(cx - circle / 2f), -(cy - circle / 2f));
        m.postScale(k, k);

        c.drawBitmap(source, m, paint);
        return out;
    }

    /** Framing rectangle in view space - exposed for tests and layout sanity checks. */
    public RectF circleBounds() {
        float r = circle() / 2f;
        return new RectF(getWidth() / 2f - r, getHeight() / 2f - r,
                getWidth() / 2f + r, getHeight() / 2f + r);
    }
}
