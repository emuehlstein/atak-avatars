#import "@preview/polylux:0.4.0": *
#import "formatting.typ": *

#show: userguide.with(
   plugin-name: "Avatars",
   plugin-version: "0.2.0",
   platform: "ATAK",
   platform-version: "5.9.0",
)

#tak-slide[
  = Overview
#toolbox.side-by-side(columns: (.75fr, 9fr))[
#image("plugin_icon.png", width: 70%)
][
Avatars renders your team members as circular photo "pucks" with a team-color
ring — the look familiar from consumer map applications — in place of the stock
blue-force team glyph.

- Each team contact with an image renders as a circular, cropped avatar.
- Contacts without an image get an *initials puck* derived from their callsign.
- The ring around every puck keeps the contact's ATAK *team color*, so team
  affiliation stays readable at a glance.
- Pucks scale with map zoom to match the size of stock markers.

Only team-member contacts are changed. Your own marker is left untouched, so
your own course and heading remain visible.
]
]

#tak-slide[
  = Installation
+ Install the plugin from your TAK product repository or MDM, or sideload the
  APK.
+ *ATAK must be running when the plugin is installed.* ATAK only offers its
  "Load plugin" prompt for packages installed into a live process. If the
  plugin was installed while ATAK was stopped and does not appear in the
  plugin list, uninstall it, start ATAK, and install it again.
+ Accept the *Load plugin: Avatars* prompt.
+ The Avatars toolbar icon appears in the ATAK toolbar. Tap it to open the
  plugin pane.

No special permissions are required beyond storage access for reading avatar
images.
]

#tak-slide[
  = Avatar images
Avatars are plain image files in the device folder:

#align(center)[`/sdcard/atak/avatars/`]

- Name each file after the contact's *callsign* (case-sensitive) or its
  *uid*, e.g. `HAWK-1.png` or `ANDROID-1aceb8b7ccf26360.png`.
- PNG and JPEG work. Non-square images are center-cropped to a circle; any
  resolution is accepted and scaled at load.
- The folder is read when the plugin starts. After adding or changing files,
  tap *Reload avatars* in the pane.

Note that a contact's callsign as seen by other devices may differ from the
callsign shown on its own self marker. Use the callsign shown in your contacts
list, or the uid, which is unambiguous.
]

#tak-slide[
  = The plugin pane
The pane shows the current state of every avatar the plugin manages:

- *Team contacts (N)* — each team member with a thumbnail of the puck as
  rendered, the callsign, and the resolved source: the matched image filename,
  or "initials — no image file" when none matched.
- *Unmatched image files (N)* — files in the avatars folder that match no
  contact uid or callsign, with a rename hint. A misnamed file is silently
  ignored otherwise, so this list is the fastest way to find a typo.
- *Reload avatars* — re-reads the folder and re-applies all pucks.
- *Avatar size* — a slider scaling all pucks relative to stock marker size.

The lists are rebuilt from the live map every time the pane opens.
]

#tak-slide[
  = Setting your own avatar
Tap *Set my avatar…* in the pane to choose your own picture:

+ Pick an image from DCIM, Pictures, Download or the avatars folder, or tap
  *Browse files…* to select any image on the device.
+ Frame the image in the crop view — drag and pinch until the circle contains
  the portion you want.
+ The cropped avatar is saved locally.

Your own marker is *not* changed on your own screen; your avatar exists to be
shared with teammates, whose devices will render it on your contact marker.
]

#tak-slide[
  = Sharing avatars with the team
After setting your avatar, tap *Broadcast to team* to send it to your current
team contacts over the TAK network.

On the receiving device:

- By default the recipient is asked: "#emph[callsign] sent you an avatar.
  Apply it?" with *Apply* and *Discard* options. Nothing is applied without
  consent.
- Checking *Apply avatars from team without asking* in the pane auto-applies
  future avatars from teammates.

Received avatars are stored in the avatars folder like any hand-placed file
and can be inspected or removed there.
]

#tak-slide[
  = Troubleshooting
#table(
  columns: (1fr, 1.4fr),
  inset: 6pt,
  [*Symptom*], [*Cause / fix*],
  [Plugin never appears in the plugin list],
  [Installed while ATAK was stopped. Uninstall, start ATAK, reinstall, accept
   the prompt.],
  [A contact still shows initials],
  [Filename does not match the callsign (case-sensitive) or uid. Check the
   *Unmatched image files* list in the pane and rename accordingly.],
  [New image file not picked up],
  [The folder is not watched. Tap *Reload avatars*.],
  [My own marker has no avatar],
  [Intentional — the self marker is skipped so own-course stays visible.],
  [Broadcast says "set your avatar first"],
  [Use *Set my avatar…* before *Broadcast to team*.],
)
]
