# atak-avatars

Render ATAK team-member contacts as circular avatar "pucks" with a team-color ring —
the Google / Apple Maps look — instead of the stock blue-force glyph.

> **Status: working, early.** Verified end-to-end on a real device 2026-12-24: the plugin
> loads, and team contacts render as circular image pucks with a team-color ring. The
> `onIconChanged` re-apply guard is not yet exercised against a moving contact.
> See [Status](#status).

## Screenshots

A team contact rendered as a photo puck with its team-color ring (ATAK CIV 5.9):

![Avatar puck on the map](docs/images/map-puck.png)

The plugin pane: set or capture your own avatar, broadcast it to the team, adjust
puck size, and see which contacts resolved an image:

![Avatars pane and map](docs/images/pane-and-map.png)

## Why this needs a plugin

ATAK has no native support for per-contact imagery:

- The team glyph is **re-derived from team color + role on every position update**, so
  anything written into the marker's icon is clobbered on the next CoT.
- A contact's `<usericon>` is overwritten by the same path.
- CoT has no image field for this; there is nowhere to put an avatar in the message.

The only durable path is a plugin that overrides `marker.setIcon()` and **re-applies on
`onIconChanged`**, winning the race against ATAK's contact handler. That re-apply guard
remains the central design risk; it has not yet been exercised against sustained CoT
updates from a moving contact.

## How it works

| File | Role |
|---|---|
| `AvatarStore.java` | Loads `/sdcard/atak/avatars/<CALLSIGN>.png` |
| `AvatarBitmaps.java` | Center-crops to square, masks to a circle, draws the team-color ring |
| `TeamColors.java` | Maps ATAK team names to ring colors (15 names, hardcoded) |
| `AvatarRenderer.java` | Watches map items, applies icons, re-applies on `onIconChanged` |

Only `a-f-G-U-C` markers carrying a `<__group>` are touched. The self marker is skipped
(`SKIP_SELF = true`) — own-course beats own-face.

## 🔴 Install order matters — ATAK must be RUNNING

This cost an entire debugging session, so it is the first thing worth knowing.

**Install the plugin while ATAK is running.** ATAK only offers its *"Load plugin"* prompt
when it receives Android's `PACKAGE_ADDED` broadcast **in a live process**. Install with
ATAK stopped and it files the package as *found but not enabled*, never prompts again, and
**the plugin does not appear in the plugin-management list at all** — so there is no way to
enable it from the UI, and on an unrooted device the preference cannot be written over adb
either. The plugin looks broken while being perfectly correct.

```sh
# WRONG — plugin registers but is unreachable forever
adb shell am force-stop com.atakmap.app.civ
adb install -r plugin.apk

# RIGHT — ATAK is already running and prompts you
adb install -r -g -d plugin.apk
# then tap OK on "Load plugin: Avatars" on the device
```

The symptom of the wrong order is this log line, which is **not** a rejection:

```
D AtakPluginRegistry: !should load, skipping Lifecycle plugins extensions:
  com.atakmap.android.avatars.plugin: [...]
```

It means only that the `shouldLoad-<package>` preference is unset. `plugin.xml` parsed
fine and the entry class resolved; there is no `signature mismatch` and no
`api version mismatch`. Other working plugins on the same device log it too.

Installed correctly, you get these instead:

```
D AtakPluginRegistry: Plugin has not been scanned, scanning now: ...avatars.plugin
D AtakPluginRegistry: Loaded com.atakmap.android.avatars.plugin.AvatarsPlugin
D AtakPluginRegistry: Loading new Kernel plugin: ...AvatarsPlugin@db255f8
D AtakPluginRegistry: Loaded plugin: ...avatars.plugin, with extension count: 2
```

## Status

Verified on-device 2026-12-24 (ATAK CIV 5.9.0.4, Galaxy Tab A9+):

- ✅ Plugin loads and instantiates
- ✅ Team contacts render as **circular pucks**, correctly centered on position
- ✅ **Team-color ring** drawn around the puck
- ✅ **Initials fallback** when no image file is present
- ✅ Plugin pane with a *Reload avatars* control
- ✅ **Image avatars** from `/sdcard/atak/avatars/` — distinct images render per contact,
  circular-cropped, with the ring composited around them
- ⏳ `onIconChanged` re-apply guard under sustained CoT updates — untested
- ⏳ Center-crop of non-square sources — untested
- ⏳ `TeamColors` table checked against all 15 live team names — untested

## Build

```sh
export JAVA_HOME=/opt/homebrew/opt/openjdk@17
./build.sh 5.9.0 assembleCivDebug     # also: ./build.sh 5.8.0
```

`build.sh` keeps `local.properties` and `-PatakVersion` in sync. They must agree: the
registry matches the declared plugin-api triple against the running ATAK exactly, and a
mismatch is a hard refusal to load.

Requires an ATAK CIV SDK. Copy `template.local.properties` to `local.properties` and set
`sdk.dir`. **Omit `takrepo.url`** unless you have tak.gov credentials — its presence flips
takdev into DevKit mode and the build then demands them.

## Avatars

`/sdcard/atak/avatars/<CALLSIGN>.png` or `<UID>.png`, matched case-sensitively.
Non-square images are center-cropped. Any size works; they are scaled at load.

Use the **Reload avatars** button in the plugin pane after adding files — the store does
not watch the directory.

Match the contact's **callsign**, which is not necessarily the device's own callsign: on
the test tablet the self marker is `eric-tablet10muehl` while the contact other devices
see is `MUEHL-eric-tablet`.

Contacts with no matching file fall back to initials derived from the callsign, so the
puck shape and ring still apply.

## Verified environment

Tested against ATAK CIV **5.9.0.4 (b0a0326)**, versionCode 1796354137, on a Samsung
Galaxy Tab A9+ (SM-X218U).
