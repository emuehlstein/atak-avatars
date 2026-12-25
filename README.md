# atak-avatars

Render ATAK team-member contacts as circular avatar "pucks" with a team-color ring —
the Google / Apple Maps look — instead of the stock blue-force glyph.

> **Status: INCOMPLETE / work in progress.** Builds, installs, and is discovered by
> ATAK's plugin registry on a real device, but it has **never been observed loading or
> rendering**. See [Current blocker](#current-blocker). Do not treat this as working code.

## Why this needs a plugin

ATAK has no native support for per-contact imagery:

- The team glyph is **re-derived from team color + role on every position update**, so
  anything written into the marker's icon is clobbered on the next CoT.
- A contact's `<usericon>` is overwritten by the same path.
- CoT has no image field for this; there is nowhere to put an avatar in the message.

The only durable path is a plugin that overrides `marker.setIcon()` and **re-applies on
`onIconChanged`**, winning the race against ATAK's contact handler. That re-apply guard is
the central design risk and is **still unverified at runtime**.

## How it works

| File | Role |
|---|---|
| `AvatarStore.java` | Loads `/sdcard/atak/avatars/<CALLSIGN>.png` |
| `AvatarBitmaps.java` | Center-crops to square, masks to a circle, draws the team-color ring |
| `TeamColors.java` | Maps ATAK team names to ring colors (15 names, hardcoded) |
| `AvatarRenderer.java` | Watches map items, applies icons, re-applies on `onIconChanged` |

Only `a-f-G-U-C` markers carrying a `<__group>` are touched. The self marker is skipped
(`SKIP_SELF = true`) — own-course beats own-face.

## Current blocker

ATAK **discovers the plugin and rejects nothing**, but never starts it:

```
D AtakPluginRegistry: !should load, skipping Lifecycle plugins extensions:
  com.atakmap.android.avatars.plugin:
  [Extension type=gov.tak.api.plugin.IPlugin,
   impl=com.atakmap.android.avatars.plugin.AvatarsPlugin]
```

What this line proves:

- `plugin.xml` parsed; entry class `AvatarsPlugin` resolved
- plugin count went 7 → **8**, so it is in the registry
- **no `signature mismatch`**, **no `api version mismatch`**

`!should load` means the `shouldLoad-com.atakmap.android.avatars.plugin` preference is not
set — ATAK's default for a newly sideloaded plugin. Two other installed plugins on the same
device (`mapdepot`, `atlasmdm.atak`) log the identical line.

**Open problem:** the plugin does not appear in ATAK's plugin-management list, so it cannot
be enabled from the UI, and the device is not rooted so the preference cannot be written
over adb. Unresolved as of 2026-12-24.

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

`/sdcard/atak/avatars/<CALLSIGN>.png`, matched case-sensitively to the contact callsign.
Non-square images are center-cropped. Any size works; they are scaled at load.

## Verified environment

Tested against ATAK CIV **5.9.0.4 (b0a0326)**, versionCode 1796354137, on a Samsung
Galaxy Tab A9+ (SM-X218U).
