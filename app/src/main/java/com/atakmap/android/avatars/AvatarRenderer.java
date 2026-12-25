package com.atakmap.android.avatars;

import com.atakmap.android.maps.MapEvent;
import com.atakmap.android.maps.MapEventDispatcher;
import com.atakmap.android.maps.MapGroup;
import com.atakmap.android.maps.MapItem;
import com.atakmap.android.maps.MapView;
import com.atakmap.android.maps.Marker;
import com.atakmap.coremap.log.Log;
import com.atakmap.coremap.maps.assets.Icon;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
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
        Marker.OnIconChangedListener {

    private static final String TAG = "AvatarRenderer";

    /** Friendly ground unit - what ATAK emits for team members. */
    private static final String TEAM_TYPE_PREFIX = "a-f-G-U-C";

    /** Self keeps the stock heading arrow: own-course is worth more than own-face. */
    private static final boolean SKIP_SELF = true;

    private final MapView mapView;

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

        Icon icon = new Icon.Builder()
                .setImageUri(Icon.STATE_DEFAULT, uri)
                // No tint: the ring already carries team color, and ATAK would otherwise
                // multiply the team color over the whole photo.
                .setColor(Icon.STATE_DEFAULT, 0xFFFFFFFF)
                .setSize(AvatarBitmaps.SIZE, AvatarBitmaps.SIZE)
                .setAnchor(Icon.ANCHOR_CENTER, Icon.ANCHOR_CENTER)
                .build();

        if (!original.containsKey(uid)) {
            Icon stock = marker.getIcon();
            if (stock != null) {
                original.put(uid, stock);
            }
        }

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

    private synchronized void forget(String uid) {
        applied.remove(uid);
        original.remove(uid);
    }
}
