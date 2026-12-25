package com.atakmap.android.avatars;

import com.atakmap.android.maps.MapEvent;
import com.atakmap.android.maps.MapEventDispatcher;
import com.atakmap.android.maps.MapGroup;
import com.atakmap.android.maps.MapItem;
import com.atakmap.android.maps.MapView;
import com.atakmap.android.maps.Marker;
import com.atakmap.coremap.log.Log;
import com.atakmap.coremap.maps.assets.Icon;
import com.atakmap.map.AtakMapView;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Swaps the stock team glyph for an avatar puck, and keeps it swapped.
 *
 * The hard part is not setting the icon - it is that ATAK's contact handler re-derives the glyph
 * from team color + role on every position update, which lands several times a minute per contact.
 * A one-shot setIcon() looks like it works and then silently reverts. So each tracked marker gets
 * an OnIconChangedListener that re-applies whenever something else overwrites us. That is
 * event-driven rather than a polling sweep, and it is why {@link #applying} exists: setIcon()
 * re-enters this listener, and without the guard it is an infinite loop.
 */
public final class AvatarRenderer implements MapEventDispatcher.MapEventDispatchListener,
        Marker.OnIconChangedListener, AtakMapView.OnMapMovedListener {

    private static final String TAG = "AvatarRenderer";

    /** Friendly ground unit - what ATAK emits for team members. */
    private static final String TEAM_TYPE_PREFIX = "a-f-G-U-C";

    /** Self keeps the stock heading arrow: own-course is worth more than own-face. */
    private static final boolean SKIP_SELF = true;

    /**
     * Puck diameter at close zoom, in px.
     *
     * An Icon's declared size is in SCREEN px and ATAK holds it constant across zoom, so a fixed
     * size means the puck covers more and more ground as you zoom out - at city scale one contact
     * can blanket a metro area. Worse, 96px simply out-sized every neighbouring marker, and a
     * marker that is bigger than its peers reads as "more important", which is a lie.
     *
     * Stock icons normally declare {@link Icon#SIZE_DEFAULT} (-1 = "use the bitmap's natural
     * size"), so this constant is the fallback; {@link #adoptBaseSize} overrides it with the real
     * stock number whenever one is actually readable.
     */
    private static final int FULL_SIZE = 64;

    /**
     * Multiplier applied to an adopted stock size. Matching the stock glyph exactly made avatars
     * disappear into the crowd; a face carries more information than a glyph and is worth slightly
     * more screen. Deliberately small - this is prominence, not dominance.
     */
    private static final float STOCK_SCALE = 1.25f;

    /** Floor, as a fraction of {@link #FULL_SIZE} - below this a face stops being recognisable. */
    private static final float MIN_FACTOR = 0.55f;

    /** Map resolution (m/px) at or below which pucks stay full size - roughly street level. */
    private static final double RES_FULL = 4.0;

    /** Map resolution (m/px) at or above which pucks sit on the floor - continental. */
    private static final double RES_MIN = 1200.0;

    /**
     * Quantize the computed size to this many px. onMapMoved() fires on every pan and every
     * animation frame of a zoom; without a step, each one would re-issue setIcon() on every
     * contact. With it, panning is free and a zoom costs a handful of writes.
     */
    private static final int SIZE_STEP = 4;

    private final MapView mapView;

    /** Full-zoom diameter actually in use - {@link #FULL_SIZE} until a stock icon tells us better. */
    private int baseSize = FULL_SIZE;
    private boolean baseSizeLocked;

    /** Current zoom-adjusted diameter in px. */
    private int displaySize = FULL_SIZE;

    /**
     * User size preference, multiplied on top of the zoom taper. Taste varies and screen density
     * varies more, so the automatic sizing is a starting point rather than a verdict.
     */
    private float userScale = 1f;

    /** Bounds for {@link #setUserScale}: half size is still legible, 2.5x already blankets a town. */
    public static final float SCALE_MIN = 0.5f;
    public static final float SCALE_MAX = 2.5f;

    /** uid -> the Icon instance we installed, so we can tell our writes from ATAK's. */
    private final Map<String, Icon> applied = new HashMap<>();
    /** uid -> stock icon, restored on shutdown so uninstall leaves no trace. */
    private final Map<String, Icon> original = new HashMap<>();
    /** Re-entrancy guard: setIcon() synchronously calls onIconChanged(). */
    private final Set<String> applying = new HashSet<>();

    private boolean started;

    public AvatarRenderer(MapView mapView) {
        this.mapView = mapView;
    }

    public synchronized void start() {
        if (started || mapView == null) {
            return;
        }
        started = true;

        MapEventDispatcher d = mapView.getMapEventDispatcher();
        d.addMapEventListener(MapEvent.ITEM_ADDED, this);
        d.addMapEventListener(MapEvent.ITEM_REFRESH, this);
        d.addMapEventListener(MapEvent.ITEM_REMOVED, this);

        mapView.addOnMapMovedListener(this);
        displaySize = sizeForMap();

        sweep();
        Log.d(TAG, "started, " + applied.size() + " contact(s) re-skinned");
    }

    public synchronized void stop() {
        if (!started) {
            return;
        }
        started = false;

        MapEventDispatcher d = mapView.getMapEventDispatcher();
        d.removeMapEventListener(MapEvent.ITEM_ADDED, this);
        d.removeMapEventListener(MapEvent.ITEM_REFRESH, this);
        d.removeMapEventListener(MapEvent.ITEM_REMOVED, this);

        mapView.removeOnMapMovedListener(this);

        // Put every stock icon back - a disabled plugin should look like no plugin.
        MapGroup root = mapView.getRootGroup();
        for (Map.Entry<String, Icon> e : original.entrySet()) {
            MapItem item = root != null ? root.deepFindUID(e.getKey()) : null;
            if (item instanceof Marker) {
                Marker m = (Marker) item;
                m.removeOnIconChangedListener(this);
                applying.add(e.getKey());
                try {
                    m.setIcon(e.getValue());
                } finally {
                    applying.remove(e.getKey());
                }
            }
        }
        applied.clear();
        original.clear();
        Log.d(TAG, "stopped, stock icons restored");
    }

    /** One tracked contact, for display in the plugin pane. */
    public static final class Entry {
        public final String uid;
        public final String callsign;
        public final int ringColor;
        /** Source image, or null when this contact is showing an initials puck. */
        public final File source;
        /** {@code file://} URI of the rendered puck, suitable for a thumbnail. */
        public final String puckUri;
        /** True once we have actually installed our icon on the live marker. */
        public final boolean active;

        Entry(String uid, String callsign, int ringColor, File source, String puckUri,
                boolean active) {
            this.uid = uid;
            this.callsign = callsign;
            this.ringColor = ringColor;
            this.source = source;
            this.puckUri = puckUri;
            this.active = active;
        }
    }

    /**
     * Current team contacts and what each one resolved to.
     *
     * Read fresh off the map rather than from {@link #applied}, so the pane shows what is really
     * out there right now - including contacts that appeared after the last sweep.
     */
    public synchronized List<Entry> snapshot() {
        List<Entry> out = new ArrayList<>();
        MapGroup root = mapView != null ? mapView.getRootGroup() : null;
        if (root == null) {
            return out;
        }
        Collection<MapItem> items = root.getItemsRecursive();
        if (items == null) {
            return out;
        }
        for (MapItem item : items) {
            if (!isTeamMarker(item)) {
                continue;
            }
            Marker m = (Marker) item;
            String uid = m.getUID();
            String callsign = m.getMetaString("callsign", m.getTitle());
            int ring = TeamColors.forMarker(m);
            out.add(new Entry(uid, callsign, ring,
                    AvatarStore.find(uid, callsign),
                    AvatarBitmaps.build(uid, callsign, ring),
                    applied.containsKey(uid)));
        }
        Collections.sort(out, (a, b) -> {
            String x = a.callsign != null ? a.callsign : "";
            String y = b.callsign != null ? b.callsign : "";
            return x.compareToIgnoreCase(y);
        });
        return out;
    }

    /** Re-render everything, e.g. after new avatar files are dropped in. */
    public synchronized void refreshAll() {
        applied.clear();
        sweep();
    }

    private void sweep() {
        MapGroup root = mapView.getRootGroup();
        if (root == null) {
            return;
        }
        Collection<MapItem> items = root.getItemsRecursive();
        if (items == null) {
            return;
        }
        for (MapItem item : items) {
            if (isTeamMarker(item)) {
                apply((Marker) item);
            }
        }
    }

    @Override
    public void onMapEvent(MapEvent event) {
        if (event == null) {
            return;
        }
        MapItem item = event.getItem();
        String type = event.getType();

        if (MapEvent.ITEM_REMOVED.equals(type)) {
            if (item != null) {
                forget(item.getUID());
            }
            return;
        }
        if (isTeamMarker(item)) {
            apply((Marker) item);
        }
    }

    @Override
    public void onIconChanged(Marker marker) {
        if (marker == null) {
            return;
        }
        String uid = marker.getUID();
        if (applying.contains(uid)) {
            // That was us.
            return;
        }
        Icon ours = applied.get(uid);
        if (ours != null && marker.getIcon() != ours) {
            // ATAK's contact handler stomped the glyph. Put it back.
            apply(marker);
        }
    }

    private boolean isTeamMarker(MapItem item) {
        if (!(item instanceof Marker)) {
            return false;
        }
        String type = item.getType();
        if (type == null || !type.startsWith(TEAM_TYPE_PREFIX)) {
            return false;
        }
        // The __group CoT detail is what makes this a team member rather than a generic friendly.
        if (item.getMetaString("team", null) == null) {
            return false;
        }
        if (SKIP_SELF) {
            String self = MapView.getDeviceUid();
            if (self != null && self.equals(item.getUID())) {
                return false;
            }
        }
        return true;
    }

    private synchronized void apply(Marker marker) {
        String uid = marker.getUID();
        if (uid == null || applying.contains(uid)) {
            return;
        }

        String callsign = marker.getMetaString("callsign", marker.getTitle());
        int ring = TeamColors.forMarker(marker);

        String uri = AvatarBitmaps.build(uid, callsign, ring);
        if (uri == null) {
            return;
        }

        // Capture the stock icon first: it is both our restore-on-shutdown copy and the only
        // reliable source for how big ATAK draws everyone else.
        if (!original.containsKey(uid)) {
            Icon stock = marker.getIcon();
            if (stock != null) {
                original.put(uid, stock);
                adoptBaseSize(stock);
            }
        }

        Icon icon = new Icon.Builder()
                .setImageUri(Icon.STATE_DEFAULT, uri)
                // No tint: the ring already carries team color, and ATAK would otherwise
                // multiply the team color over the whole photo.
                .setColor(Icon.STATE_DEFAULT, 0xFFFFFFFF)
                // Display size is decoupled from the bitmap: AvatarBitmaps renders at a fixed
                // high resolution and we scale that one cached PNG down, so zooming never
                // touches the disk.
                .setSize(displaySize, displaySize)
                .setAnchor(Icon.ANCHOR_CENTER, Icon.ANCHOR_CENTER)
                .build();

        applying.add(uid);
        try {
            marker.setIcon(icon);
            applied.put(uid, icon);
            marker.removeOnIconChangedListener(this);
            marker.addOnIconChangedListener(this);
        } catch (Throwable t) {
            Log.e(TAG, "failed to apply avatar to " + uid, t);
        } finally {
            applying.remove(uid);
        }
    }

    /**
     * Zoom changed - rescale every puck we own.
     *
     * Fires on pan too, and on each frame of an animated zoom, so the early-out on an unchanged
     * bucket is what keeps this cheap rather than an optimisation detail.
     */
    @Override
    public void onMapMoved(AtakMapView view, boolean animate) {
        int want = sizeForMap();
        synchronized (this) {
            if (want == displaySize) {
                return;
            }
            displaySize = want;
        }
        resizeAll(want);
    }

    /**
     * Puck diameter for the current zoom: full size at street level, tapering logarithmically to
     * {@link #MIN_FACTOR} at continental scale. Log rather than linear because map resolution
     * spans four orders of magnitude - linear would collapse to the floor almost immediately.
     */
    private int sizeForMap() {
        double res;
        try {
            res = mapView.getMapResolution();
        } catch (Throwable t) {
            return baseSize;
        }
        if (Double.isNaN(res) || Double.isInfinite(res) || res <= 0d) {
            return baseSize;
        }

        double t;
        if (res <= RES_FULL) {
            t = 0d;
        } else if (res >= RES_MIN) {
            t = 1d;
        } else {
            t = (Math.log10(res) - Math.log10(RES_FULL))
                    / (Math.log10(RES_MIN) - Math.log10(RES_FULL));
        }

        double factor = 1d - t * (1d - MIN_FACTOR);
        int px = (int) Math.round(baseSize * factor * userScale);
        px = Math.round(px / (float) SIZE_STEP) * SIZE_STEP;
        return Math.max(SIZE_STEP * 2, px);
    }

    /**
     * Set the user's size multiplier and apply it immediately. Costs nothing but a declared-size
     * change on each icon - the cached PNG is untouched, so dragging a slider does not re-render
     * or hit the disk.
     */
    public synchronized void setUserScale(float scale) {
        if (Float.isNaN(scale) || Float.isInfinite(scale)) {
            return;
        }
        float clamped = Math.max(SCALE_MIN, Math.min(SCALE_MAX, scale));
        if (Math.abs(clamped - userScale) < 0.001f) {
            return;
        }
        userScale = clamped;
        int want = sizeForMap();
        if (want != displaySize) {
            displaySize = want;
            resizeAll(want);
        }
    }

    public synchronized float getUserScale() {
        return userScale;
    }

    /** Resize in place via buildUpon(): same cached PNG, new declared size, no re-render. */
    private synchronized void resizeAll(int size) {
        MapGroup root = mapView != null ? mapView.getRootGroup() : null;
        if (root == null) {
            return;
        }
        for (Map.Entry<String, Icon> e : new ArrayList<>(applied.entrySet())) {
            String uid = e.getKey();
            MapItem item = root.deepFindUID(uid);
            if (!(item instanceof Marker)) {
                continue;
            }
            Marker m = (Marker) item;
            applying.add(uid);
            try {
                Icon resized = e.getValue().buildUpon().setSize(size, size).build();
                m.setIcon(resized);
                applied.put(uid, resized);
            } catch (Throwable t) {
                Log.e(TAG, "failed to resize avatar for " + uid, t);
            } finally {
                applying.remove(uid);
            }
        }
    }

    /**
     * Match the stock glyph's declared size when ATAK gives us a real number, so avatars sit at
     * exactly the same visual weight as every other marker. Most stock icons report
     * {@link Icon#SIZE_DEFAULT} (-1), hence the sanity range and the fallback.
     */
    private void adoptBaseSize(Icon stock) {
        if (baseSizeLocked) {
            return;
        }
        int w = Math.max(stock.getWidth(), stock.getHeight());
        if (w >= 16 && w <= 256) {
            baseSize = Math.round(w * STOCK_SCALE);
            baseSizeLocked = true;
            displaySize = sizeForMap();
            Log.d(TAG, "matched stock marker size: " + w + "px");
        }
    }

    private synchronized void forget(String uid) {
        applied.remove(uid);
        original.remove(uid);
    }
}
