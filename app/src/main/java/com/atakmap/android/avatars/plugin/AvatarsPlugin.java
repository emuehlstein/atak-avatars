
package com.atakmap.android.avatars.plugin;

import android.content.Context;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.atak.plugins.impl.PluginContextProvider;
import com.atak.plugins.impl.PluginLayoutInflater;
import com.atakmap.android.avatars.AvatarRenderer;
import com.atakmap.android.avatars.AvatarStore;
import com.atakmap.android.maps.MapView;
import com.atakmap.coremap.log.Log;

import gov.tak.api.plugin.IPlugin;
import gov.tak.api.plugin.IServiceController;
import gov.tak.api.ui.IHostUIService;
import gov.tak.api.ui.Pane;
import gov.tak.api.ui.PaneBuilder;
import gov.tak.api.ui.ToolbarItem;
import gov.tak.api.ui.ToolbarItemAdapter;
import gov.tak.platform.marshal.MarshalManager;

public class AvatarsPlugin implements IPlugin {

    private static final String TAG = "AvatarsPlugin";

    IServiceController serviceController;
    Context pluginContext;
    IHostUIService uiService;
    ToolbarItem toolbarItem;
    Pane templatePane;

    private AvatarRenderer renderer;

    public AvatarsPlugin(IServiceController serviceController) {
        this.serviceController = serviceController;
        final PluginContextProvider ctxProvider = serviceController
                .getService(PluginContextProvider.class);
        if (ctxProvider != null) {
            pluginContext = ctxProvider.getPluginContext();
            pluginContext.setTheme(R.style.ATAKPluginTheme);
        }

        // obtain the UI service
        uiService = serviceController.getService(IHostUIService.class);

        // initialize the toolbar button for the plugin

        // create the button and set the identifier to be well known
        // if you fail to do this, the toolbar configuration will never
        // be able to find it again after the user moves the icon.
        toolbarItem = new ToolbarItem.Builder(
                pluginContext.getString(R.string.app_name),
                MarshalManager.marshal(
                        pluginContext.getResources().getDrawable(R.drawable.ic_launcher),
                        android.graphics.drawable.Drawable.class,
                        gov.tak.api.commons.graphics.Bitmap.class))
                .setListener(new ToolbarItemAdapter() {
                    @Override
                    public void onClick(ToolbarItem item) {
                        showPane();
                    }
                }).setIdentifier(pluginContext.getPackageName())
                .build();
    }

    @Override
    public void onStart() {
        // the plugin is starting, add the button to the toolbar
        if (uiService == null)
            return;

        uiService.addToolbarItem(toolbarItem);

        // MapView is not injected by IPlugin, so grab the singleton here rather than in the
        // constructor - at construction time the map may not exist yet.
        final MapView mapView = MapView.getMapView();
        if (mapView == null) {
            Log.w(TAG, "no MapView at onStart; avatars disabled this session");
            return;
        }
        renderer = new AvatarRenderer(mapView);
        renderer.start();
    }

    @Override
    public void onStop() {
        // the plugin is stopping, remove the button from the toolbar
        if (renderer != null) {
            renderer.stop();
            renderer = null;
        }

        if (uiService == null)
            return;

        uiService.removeToolbarItem(toolbarItem);
    }

    private void showPane() {
        // instantiate the plugin view if necessary
        if(templatePane == null) {
            final View root = PluginLayoutInflater.inflate(pluginContext,
                    R.layout.main_layout, null);
            bindPane(root);
            // Remember to use the PluginLayoutInflator if you are actually inflating a custom view
            // In this case, using it is not necessary - but I am putting it here to remind
            // developers to look at this Inflator

            templatePane = new PaneBuilder(root)
                    // relative location is set to default; pane will switch location dependent on
                    // current orientation of device screen
                    .setMetaValue(Pane.RELATIVE_LOCATION, Pane.Location.Default)
                    // pane will take up 50% of screen width in landscape mode
                    .setMetaValue(Pane.PREFERRED_WIDTH_RATIO, 0.5D)
                    // pane will take up 50% of screen height in portrait mode
                    .setMetaValue(Pane.PREFERRED_HEIGHT_RATIO, 0.5D)
                    .build();
        }

        // Contacts come and go between openings, so re-read rather than show a stale list.
        populateList();

        // if the plugin pane is not visible, show it!
        if(!uiService.isPaneVisible(templatePane)) {
            uiService.showPane(templatePane, null);
        }
    }

    private View paneRoot;

    private void bindPane(View root) {
        paneRoot = root;

        TextView status = root.findViewById(R.id.avatars_status);
        if (status != null) {
            status.setText(pluginContext.getString(R.string.avatars_status,
                    String.valueOf(AvatarStore.dir())));
        }
        Button refresh = root.findViewById(R.id.avatars_refresh);
        if (refresh != null) {
            refresh.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (renderer != null) {
                        renderer.refreshAll();
                    }
                    populateList();
                }
            });
        }
        populateList();
    }

    /**
     * Fill the pane with one row per team contact, plus any image files that matched nothing.
     *
     * That second list is the point: {@link AvatarStore#find} silently ignores a file whose name
     * is not a uid or callsign, so a typo looks exactly like a plugin that does not work. Showing
     * the leftovers turns that into something you can see.
     */
    private void populateList() {
        if (paneRoot == null) {
            return;
        }

        LinearLayout list = paneRoot.findViewById(R.id.avatars_list);
        LinearLayout orphanList = paneRoot.findViewById(R.id.avatars_orphans);
        TextView orphanHeader = paneRoot.findViewById(R.id.avatars_orphans_header);
        if (list == null) {
            return;
        }
        list.removeAllViews();
        if (orphanList != null) {
            orphanList.removeAllViews();
        }

        List<AvatarRenderer.Entry> entries = renderer != null
                ? renderer.snapshot()
                : new ArrayList<AvatarRenderer.Entry>();

        TextView header = paneRoot.findViewById(R.id.avatars_contacts_header);
        if (header != null) {
            header.setText(pluginContext.getString(R.string.avatars_contacts)
                    + " (" + entries.size() + ")");
        }

        if (entries.isEmpty()) {
            TextView empty = new TextView(pluginContext);
            empty.setText(R.string.avatars_none);
            empty.setTextSize(12f);
            list.addView(empty);
        }

        Set<String> used = new HashSet<>();
        for (AvatarRenderer.Entry e : entries) {
            if (e.source != null) {
                used.add(e.source.getAbsolutePath());
            }

            String subtitle;
            if (e.source == null) {
                subtitle = pluginContext.getString(R.string.avatars_initials);
            } else {
                subtitle = e.source.getName();
            }
            if (!e.active) {
                subtitle = subtitle + " · "
                        + pluginContext.getString(R.string.avatars_inactive);
            }
            list.addView(buildRow(list, e.puckUri, e.callsign, subtitle));
        }

        // Anything in the directory nobody claimed.
        List<File> orphans = new ArrayList<>();
        for (File f : AvatarStore.listImages()) {
            if (!used.contains(f.getAbsolutePath())) {
                orphans.add(f);
            }
        }
        boolean show = !orphans.isEmpty() && orphanList != null;
        if (orphanHeader != null) {
            orphanHeader.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) {
                orphanHeader.setText(pluginContext.getString(R.string.avatars_orphans)
                        + " (" + orphans.size() + ")");
            }
        }
        if (show) {
            TextView hint = new TextView(pluginContext);
            hint.setText(R.string.avatars_orphan_hint);
            hint.setTextSize(11f);
            orphanList.addView(hint);
            for (File f : orphans) {
                orphanList.addView(buildRow(orphanList, "file://" + f.getAbsolutePath(),
                        f.getName(), String.valueOf(f.length() / 1024) + " kB"));
            }
        }
    }

    private View buildRow(ViewGroup parent, String imageUri, String title, String subtitle) {
        View row = PluginLayoutInflater.inflate(pluginContext, R.layout.avatar_row, null);

        TextView t = row.findViewById(R.id.row_title);
        if (t != null) {
            t.setText(title != null ? title : "(no callsign)");
        }
        TextView s = row.findViewById(R.id.row_subtitle);
        if (s != null) {
            s.setText(subtitle);
        }
        ImageView iv = row.findViewById(R.id.row_puck);
        if (iv != null) {
            Bitmap bmp = decodeUri(imageUri);
            if (bmp != null) {
                iv.setImageBitmap(bmp);
            }
        }
        return row;
    }

    /** Thumbnails are small and already on disk; subsample rather than decode full size. */
    private static Bitmap decodeUri(String uri) {
        if (uri == null) {
            return null;
        }
        String path = uri.startsWith("file://") ? uri.substring("file://".length()) : uri;
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= 96) {
                sample *= 2;
            }
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = sample;
            return BitmapFactory.decodeFile(path, d);
        } catch (Throwable t) {
            Log.w(TAG, "could not decode " + path, t);
            return null;
        }
    }
}
