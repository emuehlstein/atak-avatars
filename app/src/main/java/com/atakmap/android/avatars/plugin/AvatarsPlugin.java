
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
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Environment;
import android.preference.PreferenceManager;
import android.widget.CheckBox;
import android.widget.CompoundButton;
import android.widget.SeekBar;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Collections;

import com.atakmap.android.avatars.AvatarCropView;
import com.atakmap.android.avatars.AvatarRenderer;
import com.atakmap.android.avatars.AvatarsOverlay;
import com.atakmap.android.avatars.AvatarShare;
import com.atakmap.android.avatars.AvatarStore;
import com.atakmap.android.ipc.AtakBroadcast;
import com.atakmap.android.ipc.AtakBroadcast.DocumentedIntentFilter;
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

    /** Remembered browse location, so setting a second avatar starts where the first came from. */
    private static final String PREF_LAST_DIR = "avatars.lastBrowseDir";

    /** Remembered avatar size multiplier. */
    private static final String PREF_SCALE = "avatars.userScale";

    /** Whether avatars from peers apply without asking. Off by default. */
    private static final String PREF_AUTO_APPLY = "avatars.autoApply";

    IServiceController serviceController;
    Context pluginContext;
    IHostUIService uiService;
    ToolbarItem toolbarItem;
    Pane templatePane;

    private AvatarRenderer renderer;
    private AvatarsOverlay overlay;
    private BroadcastReceiver receiver;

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
        // Honor the Overlay Manager toggle across restarts: only re-skin if it was left on.
        if (AvatarsOverlay.isEnabled(mapView)) {
            renderer.start();
        }
        restoreScale();

        // Overlay Manager row with a visibility checkbox - global avatars on/off.
        overlay = new AvatarsOverlay(mapView, pluginContext,
                new AvatarsOverlay.Listener() {
                    @Override
                    public void onAvatarsEnabledChanged(boolean enabled) {
                        // start()/stop() are idempotent; stop() restores every stock icon.
                        if (renderer == null)
                            return;
                        if (enabled)
                            renderer.start();
                        else
                            renderer.stop();
                    }
                });
        mapView.getMapOverlayManager().addOverlay(overlay);

        // ATAK fires this on US when someone else's avatar package lands and is extracted.
        receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                AvatarShare.Incoming in = AvatarShare.onReceived(intent, autoApplyEnabled());
                if (in == null) {
                    return;
                }
                if (in.applied) {
                    avatarChanged(in.uid);
                } else {
                    promptApply(in);
                }
            }
        };
        AtakBroadcast.getInstance().registerReceiver(receiver,
                new DocumentedIntentFilter(AvatarShare.ACTION_RECEIVED,
                        "An avatar arrived from another Avatars user"));
    }

    @Override
    public void onStop() {
        if (receiver != null) {
            try {
                AtakBroadcast.getInstance().unregisterReceiver(receiver);
            } catch (Throwable t) {
                Log.w(TAG, "receiver already gone", t);
            }
            receiver = null;
        }

        if (overlay != null) {
            final MapView mv = MapView.getMapView();
            if (mv != null)
                mv.getMapOverlayManager().removeOverlay(overlay);
            overlay = null;
        }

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
        Button setMine = root.findViewById(R.id.avatars_set_mine);
        if (setMine != null) {
            setMine.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pickImage();
                }
            });
        }
        Button broadcast = root.findViewById(R.id.avatars_broadcast);
        if (broadcast != null) {
            broadcast.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    doBroadcast();
                }
            });
        }
        bindSizeBar(root);
        bindAutoApply(root);
        populateList();
    }

    /**
     * Size slider: 0..200 maps to {@link AvatarRenderer#SCALE_MIN}..{@link AvatarRenderer#SCALE_MAX},
     * so the midpoint is 100% and the stored value survives a restart. Applied live while dragging -
     * resizing only changes each icon's declared size, so it is cheap enough to follow a finger.
     */
    private void bindSizeBar(View root) {
        final TextView label = root.findViewById(R.id.avatars_size_label);
        SeekBar bar = root.findViewById(R.id.avatars_size_bar);
        if (bar == null) {
            return;
        }
        float current = renderer != null ? renderer.getUserScale() : 1f;
        bar.setProgress(scaleToProgress(current));
        showScale(label, current);

        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar sb, int progress, boolean fromUser) {
                float scale = progressToScale(progress);
                showScale(label, scale);
                if (fromUser && renderer != null) {
                    renderer.setUserScale(scale);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar sb) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar sb) {
                // Persist on release, not on every tick, to avoid hammering prefs mid-drag.
                storeScale(progressToScale(sb.getProgress()));
            }
        });
    }

    /** Off by default: a peer should not be able to repaint your map without you agreeing. */
    private boolean autoApplyEnabled() {
        try {
            return PreferenceManager.getDefaultSharedPreferences(uiContext())
                    .getBoolean(PREF_AUTO_APPLY, false);
        } catch (Exception e) {
            Log.d(TAG, "could not read auto-apply pref", e);
            return false;
        }
    }

    private void bindAutoApply(View root) {
        CheckBox box = root.findViewById(R.id.avatars_auto_apply);
        if (box == null) {
            return;
        }
        box.setChecked(autoApplyEnabled());
        box.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean checked) {
                try {
                    PreferenceManager.getDefaultSharedPreferences(uiContext())
                            .edit().putBoolean(PREF_AUTO_APPLY, checked).apply();
                } catch (Exception e) {
                    Log.d(TAG, "could not store auto-apply pref", e);
                }
            }
        });
    }

    /** Ask before a staged avatar is allowed onto the map. */
    private void promptApply(final AvatarShare.Incoming in) {
        new AlertDialog.Builder(uiContext())
                .setTitle(R.string.avatars_received_title)
                .setMessage(pluginContext.getString(R.string.avatars_received_prompt, in.uid))
                .setPositiveButton(R.string.avatars_apply, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (AvatarShare.apply(in)) {
                            avatarChanged(in.uid);
                        }
                    }
                })
                .setNegativeButton(R.string.avatars_discard, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        AvatarShare.discard(in);
                        toast(pluginContext.getString(R.string.avatars_discarded, in.uid));
                    }
                })
                .setCancelable(false)
                .show();
    }

    /** Re-skin, refresh the pane and say so - shared by the auto and confirmed paths. */
    private void avatarChanged(String uid) {
        if (renderer != null) {
            renderer.refreshAll();
        }
        populateList();
        toast(pluginContext.getString(R.string.avatars_received, uid));
    }

    private void showScale(TextView label, float scale) {
        if (label != null) {
            label.setText(pluginContext.getString(
                    R.string.avatars_size, Math.round(scale * 100f)));
        }
    }

    private static float progressToScale(int progress) {
        return AvatarRenderer.SCALE_MIN + (progress / 100f);
    }

    private static int scaleToProgress(float scale) {
        return Math.round((scale - AvatarRenderer.SCALE_MIN) * 100f);
    }

    private void storeScale(float scale) {
        try {
            PreferenceManager.getDefaultSharedPreferences(uiContext())
                    .edit().putFloat(PREF_SCALE, scale).apply();
        } catch (Exception e) {
            Log.d(TAG, "could not store avatar scale", e);
        }
    }

    /** Restore the saved size before the first sweep, so pucks never flash at the wrong scale. */
    private void restoreScale() {
        if (renderer == null) {
            return;
        }
        try {
            float scale = PreferenceManager.getDefaultSharedPreferences(uiContext())
                    .getFloat(PREF_SCALE, 1f);
            renderer.setUserScale(scale);
        } catch (Exception e) {
            Log.d(TAG, "could not read avatar scale", e);
        }
    }

    /** Dialogs need the ATAK activity context, not the plugin context, or they come out unthemed. */
    private Context uiContext() {
        MapView mv = MapView.getMapView();
        return mv != null ? mv.getContext() : pluginContext;
    }

    /**
     * Offer the images we can see on local storage.
     *
     * Deliberately not an ACTION_GET_CONTENT activity: a plugin has no Activity of its own to
     * receive onActivityResult, so the usual gallery intent round-trip has nowhere to land.
     * Listing the standard folders ourselves keeps the whole flow inside the plugin.
     */
    private void pickImage() {
        final List<File> found = new ArrayList<>();
        File ext = Environment.getExternalStorageDirectory();
        List<File> dirs = Arrays.asList(
                new File(ext, "DCIM/Camera"),
                new File(ext, "DCIM"),
                new File(ext, "Pictures"),
                new File(ext, "Download"),
                AvatarStore.dir());
        for (File d : dirs) {
            File[] kids = d != null ? d.listFiles() : null;
            if (kids == null) {
                continue;
            }
            for (File k : kids) {
                if (AvatarStore.isImage(k) && !found.contains(k)) {
                    found.add(k);
                }
            }
        }
        if (found.isEmpty()) {
            // Nothing in the usual spots is not a dead end - go straight to the browser.
            toast(pluginContext.getString(R.string.avatars_no_images));
            browse(startDir());
            return;
        }

        // Newest first: the picture you just took is the one you probably want.
        Collections.sort(found, new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });
        while (found.size() > 200) {
            found.remove(found.size() - 1);
        }

        // Entry 0 is the escape hatch: the curated list covers the common case, the browser
        // covers everywhere else the user may have stashed a picture.
        final String[] names = new String[found.size() + 1];
        names[0] = pluginContext.getString(R.string.avatars_browse);
        for (int i = 0; i < found.size(); i++) {
            names[i + 1] = found.get(i).getName();
        }
        new AlertDialog.Builder(uiContext())
                .setTitle(R.string.avatars_pick_title)
                .setItems(names, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        if (which == 0) {
                            browse(startDir());
                        } else {
                            showCrop(found.get(which - 1));
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * Walk the filesystem for an image. Directories first, then images newest-first, with a
     * ".." entry so you can climb out. The last directory you picked from is remembered, because
     * the second avatar you set almost always lives beside the first.
     */
    private void browse(File dir) {
        if (dir == null || !dir.isDirectory()) {
            dir = Environment.getExternalStorageDirectory();
        }
        final File here = dir;
        File[] kids = here.listFiles();

        List<File> subdirs = new ArrayList<>();
        List<File> images = new ArrayList<>();
        if (kids != null) {
            for (File k : kids) {
                if (k.isHidden()) {
                    continue;
                }
                if (k.isDirectory()) {
                    subdirs.add(k);
                } else if (AvatarStore.isImage(k)) {
                    images.add(k);
                }
            }
        }
        Collections.sort(subdirs, new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getName().compareToIgnoreCase(b.getName());
            }
        });
        Collections.sort(images, new java.util.Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(b.lastModified(), a.lastModified());
            }
        });

        final File parent = here.getParentFile();
        final boolean canGoUp = parent != null && parent.isDirectory() && parent.canRead();

        final List<File> targets = new ArrayList<>();
        final List<String> labels = new ArrayList<>();
        if (canGoUp) {
            targets.add(parent);
            labels.add(".. (" + shortPath(parent) + ")");
        }
        for (File d : subdirs) {
            targets.add(d);
            labels.add(d.getName() + "/");
        }
        for (File f : images) {
            targets.add(f);
            labels.add(f.getName());
        }

        if (labels.isEmpty()) {
            // Scoped storage hands back null for places like Android/data rather than erroring.
            toast(pluginContext.getString(R.string.avatars_dir_empty, shortPath(here)));
            return;
        }

        final int firstImage = (canGoUp ? 1 : 0) + subdirs.size();
        new AlertDialog.Builder(uiContext())
                .setTitle(shortPath(here))
                .setItems(labels.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        File picked = targets.get(which);
                        if (which < firstImage) {
                            browse(picked);
                        } else {
                            rememberDir(here);
                            showCrop(picked);
                        }
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Where the browser opens: wherever you were last, falling back to external storage. */
    private File startDir() {
        try {
            String p = PreferenceManager.getDefaultSharedPreferences(uiContext())
                    .getString(PREF_LAST_DIR, null);
            if (p != null) {
                File f = new File(p);
                if (f.isDirectory() && f.canRead()) {
                    return f;
                }
            }
        } catch (Exception e) {
            Log.d(TAG, "could not read stored browse dir", e);
        }
        return Environment.getExternalStorageDirectory();
    }

    private void rememberDir(File dir) {
        try {
            PreferenceManager.getDefaultSharedPreferences(uiContext())
                    .edit().putString(PREF_LAST_DIR, dir.getAbsolutePath()).apply();
        } catch (Exception e) {
            Log.d(TAG, "could not store browse dir", e);
        }
    }

    /** Full paths are unreadable in a dialog title; trim the /storage/emulated/0 boilerplate. */
    private static String shortPath(File f) {
        String p = f.getAbsolutePath();
        try {
            String ext = Environment.getExternalStorageDirectory().getAbsolutePath();
            if (p.equals(ext)) {
                return "Internal storage";
            }
            if (p.startsWith(ext + "/")) {
                return p.substring(ext.length() + 1);
            }
        } catch (Exception e) {
            Log.d(TAG, "could not shorten path", e);
        }
        return p;
    }

    /** Frame the chosen image in a circular crop, then save it as our own avatar. */
    private void showCrop(File src) {
        Bitmap bmp = decodeBounded(src, 1024);
        if (bmp == null) {
            toast("Could not read " + src.getName());
            return;
        }
        final AvatarCropView crop = new AvatarCropView(uiContext());
        crop.setSource(bmp);

        FrameLayout holder = new FrameLayout(uiContext());
        holder.addView(crop, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, 700));

        new AlertDialog.Builder(uiContext())
                .setTitle(R.string.avatars_crop_title)
                .setView(holder)
                .setPositiveButton(android.R.string.ok, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        saveSelfAvatar(crop.export());
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /**
     * Decode no larger than we need. Phone photos are tens of megapixels; loading one at full
     * size to produce a 96px puck is how a plugin gets blamed for ATAK running out of memory.
     */
    private static Bitmap decodeBounded(File f, int maxEdge) {
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), probe);
            int longest = Math.max(probe.outWidth, probe.outHeight);
            int sample = 1;
            while (longest / sample > maxEdge) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        } catch (Throwable t) {
            Log.e(TAG, "decode failed for " + f, t);
            return null;
        }
    }

    private void saveSelfAvatar(Bitmap bmp) {
        File dst = AvatarShare.selfAvatarFile();
        if (bmp == null || dst == null) {
            toast("Could not save avatar.");
            return;
        }
        FileOutputStream out = null;
        try {
            File parent = dst.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                Log.w(TAG, "could not create " + parent);
            }
            out = new FileOutputStream(dst);
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.flush();
        } catch (Throwable t) {
            Log.e(TAG, "failed writing avatar", t);
            toast("Could not save avatar.");
            return;
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
            }
        }
        toast(pluginContext.getString(R.string.avatars_saved));
        if (renderer != null) {
            renderer.refreshAll();
        }
        populateList();
    }

    /** Send our avatar to every team contact we are currently rendering. */
    private void doBroadcast() {
        List<String> uids = new ArrayList<>();
        if (renderer != null) {
            for (AvatarRenderer.Entry e : renderer.snapshot()) {
                if (e.uid != null && !uids.contains(e.uid)) {
                    uids.add(e.uid);
                }
            }
        }
        boolean ok = AvatarShare.broadcast(uiContext(), uids);
        toast(ok
                ? pluginContext.getString(R.string.avatars_sent, uids.size())
                : pluginContext.getString(R.string.avatars_send_failed));
    }

    private void toast(final String msg) {
        try {
            Toast.makeText(uiContext(), msg, Toast.LENGTH_SHORT).show();
        } catch (Throwable t) {
            Log.w(TAG, "toast failed: " + msg, t);
        }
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

        // Our own avatar, so "did Set my avatar actually take?" is answered on sight.
        File self = AvatarShare.selfAvatarFile();
        boolean selfSet = self != null && self.exists() && self.length() > 0;
        LinearLayout selfList = paneRoot.findViewById(R.id.avatars_self);
        if (selfList != null) {
            selfList.removeAllViews();
            MapView mv = MapView.getMapView();
            String me = mv != null ? mv.getDeviceCallsign() : null;
            if (me == null || me.isEmpty()) {
                me = pluginContext.getString(R.string.avatars_mine);
            }
            if (selfSet) {
                selfList.addView(buildRow(selfList,
                        "file://" + self.getAbsolutePath(), me, self.getName()));
            } else {
                selfList.addView(buildRow(selfList, null, me,
                        pluginContext.getString(R.string.avatars_mine_not_set)));
            }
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
        if (selfSet) {
            // Claimed by the row above; keep it out of the orphans list.
            used.add(self.getAbsolutePath());
        }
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
