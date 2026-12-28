package com.atakmap.android.avatars;

import android.content.Context;
import android.content.Intent;

import com.atakmap.android.maps.MapView;
import com.atakmap.android.missionpackage.api.MissionPackageApi;
import com.atakmap.android.missionpackage.api.SaveAndSendCallback;
import com.atakmap.android.missionpackage.file.MissionPackageConfiguration;
import com.atakmap.android.missionpackage.file.MissionPackageContent;
import com.atakmap.android.missionpackage.file.MissionPackageManifest;
import com.atakmap.android.missionpackage.file.NameValuePair;
import com.atakmap.coremap.filesystem.FileSystemUtils;
import com.atakmap.coremap.log.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.UUID;

/**
 * Moves avatars between ATAK users over the native Mission Package (data package) transport.
 *
 * Why not CoT: there is no image field in the position stream, and a PNG rides along on EVERY
 * position update if you force one in - several KB per contact per second on a shared network.
 * An avatar changes approximately never, so it wants a one-shot file transfer, not a stream.
 *
 * The receiving side is driven by {@link MissionPackageConfiguration#PARAMETER_OnReceiveAction}:
 * ATAK fires our intent on the receiver once the package has landed and been extracted, so no
 * polling, no directory watching, and no dependency on where ATAK chose to unpack it.
 *
 * Files are named by the SENDER'S UID inside the package, so a received avatar can only ever
 * become the avatar of the person who sent it - you cannot hand someone a picture and have it
 * attach to a third party.
 */
public final class AvatarShare {

    private static final String TAG = "AvatarShare";

    /** Fired by ATAK on the RECEIVING device once a package from us has been extracted. */
    public static final String ACTION_RECEIVED = "com.atakmap.android.avatars.AVATAR_RECEIVED";

    private AvatarShare() {
    }

    /** The avatar we broadcast: our own UID, so receivers key it to us and nobody else. */
    public static File selfAvatarFile() {
        String uid = MapView.getDeviceUid();
        if (FileSystemUtils.isEmpty(uid)) {
            return null;
        }
        return new File(AvatarStore.dir(), uid + ".png");
    }

    /**
     * Send our avatar to the given contact UIDs.
     *
     * @return false if there is nothing to send or no one to send it to.
     */
    public static boolean broadcast(Context ctx, List<String> uids) {
        File avatar = selfAvatarFile();
        if (avatar == null || !avatar.exists() || avatar.length() <= 0) {
            Log.w(TAG, "no self avatar to broadcast");
            return false;
        }
        if (uids == null || uids.isEmpty()) {
            Log.w(TAG, "no recipients");
            return false;
        }

        try {
            String name = "avatar-" + MapView.getDeviceUid();
            MissionPackageManifest mf = new MissionPackageManifest(
                    name, AvatarStore.dir().getAbsolutePath());
            mf.setName(name);

            // onReceiveDelete=true: the package is a courier, not a document. Leaving copies in
            // the receiver's package list is clutter they never asked for.
            // onReceiveImport=false: ATAK's generic importer would not know what to do with a
            // bare PNG; our own receiver places it instead.
            mf.getConfiguration().setImportInstructions(true, false, ACTION_RECEIVED);

            MissionPackageContent content = new MissionPackageContent();
            // The manifest UID is the zip entry name; without it isValid() fails and
            // MissionPackageApi silently drops the content ("Cannot send with invalid contents").
            content.setManifestUid(avatar.getName());
            content.setParameter(new NameValuePair(
                    MissionPackageContent.PARAMETER_LOCALPATH, avatar.getAbsolutePath()));
            content.setParameter(new NameValuePair(
                    MissionPackageContent.PARAMETER_NAME, avatar.getName()));
            content.setIsCoT(false);
            mf.getContents().setContent(content);

            String[] to = uids.toArray(new String[0]);
            // Cast disambiguates two overloads that differ only in a null-able third arg.
            boolean ok = MissionPackageApi.SendUIDs(
                    ctx, mf, (Class<? extends SaveAndSendCallback>) null, to, false);
            Log.d(TAG, "broadcast avatar to " + to.length + " contact(s): " + ok);
            return ok;
        } catch (Throwable t) {
            Log.e(TAG, "broadcast failed", t);
            return false;
        }
    }

    /**
     * Handle ATAK's post-extraction callback: copy the delivered image into the avatar directory.
     *
     * @return the UID whose avatar changed, or null if nothing usable arrived.
     */
    /** An avatar that arrived from a peer, either already applied or staged awaiting consent. */
    public static class Incoming {
        public final String uid;
        public final File file;
        public final boolean applied;

        Incoming(String uid, File file, boolean applied) {
            this.uid = uid;
            this.file = file;
            this.applied = applied;
        }
    }

    /**
     * Staging area for avatars the user has not accepted yet. A sibling of the existing cache dir
     * rather than the avatars dir itself, so an unaccepted image is never picked up by a sweep.
     */
    public static File pendingDir() {
        File d = new File(AvatarStore.dir(), "pending");
        if (!d.exists() && !d.mkdirs()) {
            Log.w(TAG, "could not create pending dir " + d);
        }
        return d;
    }

    /** Accept a staged avatar: move it into the avatars dir under the sender's uid. */
    public static boolean apply(Incoming in) {
        if (in == null || in.applied || in.file == null) {
            return false;
        }
        try {
            File dst = new File(AvatarStore.dir(), in.file.getName());
            copy(in.file, dst);
            if (!in.file.delete()) {
                Log.w(TAG, "could not remove staged avatar " + in.file);
            }
            Log.d(TAG, "applied avatar for " + in.uid + " -> " + dst);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "failed to apply staged avatar", t);
            return false;
        }
    }

    /** Reject a staged avatar and delete it. */
    public static void discard(Incoming in) {
        if (in == null || in.applied || in.file == null) {
            return;
        }
        if (!in.file.delete()) {
            Log.w(TAG, "could not discard staged avatar " + in.file);
        }
    }

    public static Incoming onReceived(Intent intent, boolean autoApply) {
        if (intent == null) {
            return null;
        }
        try {
            Object extra = intent.getParcelableExtra(
                    MissionPackageApi.INTENT_EXTRA_MISSIONPACKAGEMANIFEST);
            if (!(extra instanceof MissionPackageManifest)) {
                Log.w(TAG, "receive intent carried no manifest");
                return null;
            }
            MissionPackageManifest mf = (MissionPackageManifest) extra;

            Incoming changed = null;
            for (MissionPackageContent c : mf.getContents().getContents(false)) {
                NameValuePair p = c.getParameter(MissionPackageContent.PARAMETER_LOCALPATH);
                if (p == null || FileSystemUtils.isEmpty(p.getValue())) {
                    continue;
                }
                File src = new File(p.getValue());
                if (!AvatarStore.isImage(src)) {
                    continue;
                }

                // The sender named it after their own UID; keep that name and nothing else, so a
                // crafted package cannot overwrite an unrelated contact or escape the directory.
                String uid = stripExtension(src.getName());
                if (FileSystemUtils.isEmpty(uid) || uid.contains(File.separator)
                        || uid.contains("..")) {
                    Log.w(TAG, "refusing suspicious avatar name: " + src.getName());
                    continue;
                }

                // Auto-apply off means the file lands in staging and nothing changes on the map
                // until the user says so - consent before a peer can repaint your display.
                File parent = autoApply ? AvatarStore.dir() : pendingDir();
                File dst = new File(parent, uid + extension(src.getName()));
                copy(src, dst);
                Log.d(TAG, "received avatar for " + uid + " -> " + dst
                        + (autoApply ? " (applied)" : " (pending)"));
                changed = new Incoming(uid, dst, autoApply);
            }
            return changed;
        } catch (Throwable t) {
            Log.e(TAG, "failed to handle received avatar", t);
            return null;
        }
    }

    private static String stripExtension(String n) {
        int i = n.lastIndexOf('.');
        return i > 0 ? n.substring(0, i) : n;
    }

    private static String extension(String n) {
        int i = n.lastIndexOf('.');
        return i > 0 ? n.substring(i) : ".png";
    }

    private static void copy(File src, File dst) throws Exception {
        File tmp = new File(dst.getParentFile(), "." + UUID.randomUUID() + ".tmp");
        InputStream in = null;
        OutputStream out = null;
        try {
            in = new FileInputStream(src);
            out = new FileOutputStream(tmp);
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            out.flush();
        } finally {
            if (in != null) {
                try {
                    in.close();
                } catch (Exception ignored) {
                }
            }
            if (out != null) {
                try {
                    out.close();
                } catch (Exception ignored) {
                }
            }
        }
        // Rename last: a half-written avatar is worse than an old one.
        if (dst.exists() && !dst.delete()) {
            Log.w(TAG, "could not replace " + dst);
        }
        if (!tmp.renameTo(dst) && !tmp.delete()) {
            Log.w(TAG, "could not clean up " + tmp);
        }
    }
}
