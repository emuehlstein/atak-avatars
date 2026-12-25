# Roadmap

Ideas queued for `atak-avatars`, roughly in the order they'd be built.
Nothing here is implemented yet.

## 1. Device-type badge overlay

A small glyph in a corner of the puck showing what kind of device the contact is
carrying — phone, tablet, handheld radio, vehicle, aircraft.

Requested by Eric, 2026-12-24.

**Where the data comes from.** No new wire format is needed. Team-member CoT already
carries a `<takv>` element describing the sending platform:

```xml
<takv device="SAMSUNG SM-X218U"
      platform="ATAK-CIV"
      os="35"
      version="5.9.0.4"/>
```

`device` is the hardware string and `platform` distinguishes ATAK-CIV / ATAK-MIL /
iTAK / WinTAK. A lookup from those two fields to a badge icon covers most cases;
unknown devices fall back to a generic marker rather than drawing nothing.

**Rendering.** Composite onto the existing avatar bitmap after the team ring is drawn,
bottom-right, sized to roughly a quarter of the puck diameter, with a contrasting
outline so it stays legible over a busy avatar. Badge drawing must stay inside the
cached bitmap so the per-frame cost does not change.

**Open questions.**
- Vehicle and aircraft contacts often are not `a-f-G-U-C`, so they fall outside the
  current type filter. Decide whether to widen the filter or keep avatars
  ground-unit-only.
- `<takv>` is absent for contacts relayed through some servers. Needs a fallback.

## 2. Heading arrow for moving contacts

A directional indicator — a triangle or chevron outside the ring — showing course over
ground, shown only while the contact is actually moving. Matches how stock CoT markers
already convey direction.

Requested by Eric, 2026-12-24.

**Where the data comes from.** The `<track>` element on the same CoT event:

```xml
<track course="222.4" speed="1.3"/>
```

`course` is degrees true, `speed` is metres per second.

**Behaviour.** Gate the arrow on `speed` exceeding a small threshold so stationary
contacts stay clean and GPS jitter does not spin the arrow. Something around
0.5 m/s is a reasonable starting point, tuned on real data.

**Rendering.** Unlike the badge, the arrow rotates with heading, so baking it into the
cached bitmap would mean re-rendering on every course change. Two options:

1. Draw the arrow into the bitmap and re-render only when course changes by more than
   a few degrees — simple, bounded churn.
2. Keep the arrow as a separate rotating marker layer — cleaner, more plumbing.

Option 1 first.

**Open question.** Whether the arrow should track course over ground or device heading
when the two disagree. Course is what CoT reliably provides.

## 3. Smaller items

- Avatar sourced from a contact's TAK server profile picture rather than a file
  dropped on the SD card.
- Per-team override of the ring colour for teams that do not map onto ATAK's palette.
- Graceful handling of very large source images — currently decoded at full size
  before being scaled down.
