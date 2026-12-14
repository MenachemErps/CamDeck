# Detections: one page for both sources, and one picture per moment

Dec 14. The owner asked: with *skip duplicate photos for detections* on and **both** on-device detections and UniFi detections on, what happens, and could the two be combined, since a moment seen by both should show once; and the settings for the two should be one section, because some settings were on one page and missing from the other.

## What happened before (the answer to "what would happen")

The option the owner means is **Several detections for one visit** (*Show all of them / only the first / only the latest*). It only ever combined **UniFi's detections of the same camera with each other** (`DetectionGrouping`, `collapseDetections`). Detections found by this tablet were never combined with anything: not with each other and not with UniFi's. So with both on, one person walking up to the door could show **two thumbnails** in the strip: UniFi's (its snapshot) and the tablet's (its own frame), and the option did nothing about that. (The tablet's own detections have their *Quiet time*, 20 s by default, so on their own they rarely repeat.)

## What it does now

A UniFi detection and a tablet detection of the same camera that are **within a few seconds of each other count as the same moment, and only one is shown** (`DetectionCrossMerge`, applied in `MotionStrip` on what one tile shows):

- **Show one picture when both see the same moment**: on by default. It does nothing unless a camera has both sources on.
- **Count them as the same moment when they are within**: 3 to 60 seconds, 10 s by default. The end of the window counts.
- **Show**: *UniFi's* (default: Protect's own events are the more reliable of the two), *The tablet's*, or *Whichever came first*.
- **If the one that stays has no picture** (the snapshot didn't come) and the one that was hidden has, it shows the hidden one's picture, the same fallback as within a visit. Nothing is borrowed from further away than the window.
- Order of the steps: UniFi's own visits are combined first (*Several detections for one visit*), then UniFi against the tablet, then the list is cut to *Most shown at once* (so that number counts moments).
- Detections of the same kind never hide each other in this step.

**When it can't tell the cameras apart.** The strip of a tile shows the UniFi detections linked to that camera. With *Detections on <camera>* set to one Protect camera, they are known to be that camera's and are compared. With **All cameras** and **more than one** Protect camera, an event of *another* camera at the same moment would wrongly hide this camera's detection, so **nothing is compared** for that tile (with exactly one Protect camera, it is). The Detections page says which cameras are affected and what to do (choose the Protect camera on the UniFi page, after Test connection).

**Saved detections** are not changed: the hidden one is still kept on the tablet, and the choice is applied again at display time, so changing it applies to what is already there.

## One page for both sources: Settings → Cameras → Detections

Before: the side, the keep time, how many are shown and the close time were on the **UniFi detections** page (and repeated on the **Movement detection** page only while UniFi was off); the *one visit* option was on the UniFi page only; there was nothing for both together. Now they are on one page, once:

| Card | What is in it |
|---|---|
| **Sources** | *Show UniFi detections* (the same switch as on the UniFi page), what each source is doing now (UniFi's live status; how many cameras have movement detection on), and *People only* (UniFi's; the same switch as on the UniFi page) |
| **The strip** | Strip on the left or right · Keep each detection for (up to 24 h) · Most shown at once (2 to 30) · Close the big picture after |
| **One visit, several pictures** | Several detections for one visit (all / first / latest) and its time |
| **The same moment from UniFi and this tablet** | the three settings above |

What stays where it belongs:
- **Cameras → UniFi detections**: the connection (console address, API key, Test connection), the live status, *People only*, the certificate, *Detections on <camera>* (which Protect camera goes with which CamDeck camera) and *Add cameras from Protect*.
- **Cameras → Movement detection on this tablet**: each camera's switch, sensitivity, how often it checks, quiet time, zones and line, and **What moved** (naming, zooming, ignoring plants and shadows).

Both pages have a line pointing to the Detections page. Moving a setting changes nothing that was chosen: every one is saved where it always was (the new same-moment choices are new, in the small settings cache like the one-visit choice).

Not changed, and why: *People only* still applies to UniFi's detections only. The tablet's equivalent is **What moved**: *Tell what moved* names a movement Person, Animal or Vehicle, and *Ignore movement that is only plants, shadows or objects* drops the rest; a "people only" for the tablet would be a separate option on that page, not asked for yet.

## Not verified on a device

The matching rules are unit tested (`DetectionCrossMergeTest`: the window and its end, one UniFi detection hiding several tablet ones, each of the three choices, ties, the picture fallback, the clamp, the can't-tell-the-cameras-apart rule, the saved choice). The page and the strip were not run on a tablet. Things to look at: with both on for a camera, one person at the door shows one thumbnail; with *All cameras* and two Protect cameras the Detections page shows the warning and both thumbnails still show; the strip's scroll-back and the 30-event limit still behave.
