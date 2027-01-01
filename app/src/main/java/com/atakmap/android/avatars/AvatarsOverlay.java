package com.atakmap.android.avatars;

import android.content.Context;
import android.content.SharedPreferences;
import android.preference.PreferenceManager;
import android.widget.BaseAdapter;

import com.atakmap.android.hierarchy.HierarchyListFilter;
import com.atakmap.android.hierarchy.HierarchyListItem;
import com.atakmap.android.hierarchy.action.Visibility;
import com.atakmap.android.hierarchy.items.AbstractChildlessListItem;
import com.atakmap.android.maps.DeepMapItemQuery;
import com.atakmap.android.maps.MapGroup;
import com.atakmap.android.maps.MapView;
import com.atakmap.android.overlay.AbstractMapOverlay2;

import com.atakmap.android.avatars.plugin.R;

/**
 * Overlay Manager entry: a single "Avatars" row with a visibility checkbox that turns the
 * avatar pucks on and off globally.
 *
 * The checkbox drives {@link AvatarRenderer#start()} / {@link AvatarRenderer#stop()}, so
 * unchecking restores every stock icon immediately - same code path as a plugin unload.
 * State persists in ATAK's default shared preferences under {@link #PREF_ENABLED}, which is
 * read back at plugin start so the choice survives a restart.
 *
 * Deliberately NOT a per-contact tree: per-contact control already lives in the plugin pane,
 * and Overlay Manager checkboxes are the established place users look for "get this off my
 * map" (same spot as Legacy Altitude Rendering, lollipops, etc.).
 */
public final class AvatarsOverlay extends AbstractMapOverlay2 {

    /** Global on/off. Default true: installing the plugin means you want the pucks. */
    public static final String PREF_ENABLED = "avatars.enabled";

    private static final String OVERLAY_ID = "avatars";

    /** Reads the persisted toggle; safe before the overlay itself exists. */
    public static boolean isEnabled(MapView mapView) {
        return prefs(mapView.getContext()).getBoolean(PREF_ENABLED, true);
    }

    private static SharedPreferences prefs(Context atakContext) {
        // Same store the rest of the plugin uses (scale, auto-apply): ATAK's default prefs,
        // keyed off the host context - NOT the plugin context.
        return PreferenceManager.getDefaultSharedPreferences(atakContext);
    }

    /** Fired on the user toggling the checkbox, after the pref is written. */
    public interface Listener {
        void onAvatarsEnabledChanged(boolean enabled);
    }

    private final ToggleItem item;
    private final String name;

    public AvatarsOverlay(MapView mapView, Context pluginContext, Listener listener) {
        this.name = pluginContext.getString(R.string.app_name);
        this.item = new ToggleItem(mapView.getContext(), pluginContext, name, listener);
    }

    @Override
    public String getIdentifier() {
        return OVERLAY_ID;
    }

    @Override
    public String getName() {
        return name;
    }

    @Override
    public MapGroup getRootGroup() {
        return null;
    }

    @Override
    public DeepMapItemQuery getQueryFunction() {
        return null;
    }

    @Override
    public HierarchyListItem getListModel(BaseAdapter adapter, long capabilities,
            HierarchyListFilter filter) {
        item.syncRefresh(adapter, filter);
        return item;
    }

    /** The single Overlay Manager row. */
    private static final class ToggleItem extends AbstractChildlessListItem
            implements Visibility {

        private final Context atakContext;
        private final Context pluginContext;
        private final String title;
        private final Listener listener;

        ToggleItem(Context atakContext, Context pluginContext, String title,
                Listener listener) {
            this.atakContext = atakContext;
            this.pluginContext = pluginContext;
            this.title = title;
            this.listener = listener;
        }

        @Override
        public String getTitle() {
            return title;
        }

        @Override
        public String getDescription() {
            return isVisible()
                    ? "Team contacts drawn as avatar pucks"
                    : "Avatars off - stock icons";
        }

        @Override
        public String getUID() {
            return OVERLAY_ID;
        }

        @Override
        public String getIconUri() {
            return "android.resource://" + pluginContext.getPackageName()
                    + "/" + R.drawable.ic_launcher;
        }

        @Override
        public Object getUserObject() {
            return this;
        }

        @Override
        public boolean isVisible() {
            return prefs(atakContext).getBoolean(PREF_ENABLED, true);
        }

        @Override
        public boolean setVisible(boolean visible) {
            if (visible == isVisible()) {
                return false;
            }
            prefs(atakContext).edit().putBoolean(PREF_ENABLED, visible).apply();
            if (listener != null) {
                listener.onAvatarsEnabledChanged(visible);
            }
            return true;
        }

        @Override
        protected void refreshImpl() {
            // Nothing to compute: state is a single pref read.
        }

        @Override
        public boolean hideIfEmpty() {
            // A toggle row is never "empty"; without this the row vanishes under some filters.
            return false;
        }
    }
}
