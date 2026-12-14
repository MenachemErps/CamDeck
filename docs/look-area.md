# The look area: what ML Kit is shown

Settings → Cameras → Movement detection on this tablet → (a camera) → **Add to the look area**. Shown only while
**Tell what moved** is on.

## Why it exists

ML Kit's image labeling is not a person detector. It names everything in the picture it is given ("Car", "Wheel",
"Road", "Person", "Plant"…) and doesn't say where any of it is. Before this change it was given:

- the zoom part around the movement (`CropMath.focus`): the moving blob plus 60% padding on every side, and never
  smaller than 40% of the picture; or
- the **whole picture**, when there was no box, or when the zoom part would have been 85% of the picture or more.

The detection zones decided *whether* something moved, but nothing limited *what ML Kit looked at*. On a city block,
with the road in view, a person walking up to the door was often in a picture that also held parked or passing cars,
and with no person word in the labels (ML Kit's base model often has none for a small figure) the movement was
named **Vehicle**.

## What happens now (`motion/LookArea.kt`, `DetectionLabeler.kindOf`)

1. The camera's look area is the green boxes when any are drawn, else its detection zones, else the whole picture
   (`MotionCamera.lookArea()`).
2. The part cut out for ML Kit is the zoom part (or the whole picture) cut down to the box around the look area, so
   the picture isn't mostly grey.
3. Everything in that part outside the look-area boxes is painted mid grey (`LookArea.GREY`). ML Kit never sees it.
4. If the movement is entirely outside the look area, or what is left is under 24 pixels on a side or under 2% of the
   part, there is **no look**: the detection is kept as plain *Motion*, exactly like any look that can't be done.

The cutting and painting run off the main thread, on a copy of the 480-pixel detection picture; the picture the strip
shows is never changed. The zones and the line still decide whether something moved; the look area changes nothing
about that.

## Show vehicles

*What moved* → **Show vehicles** (on by default, so nothing changes until it is turned off). Off: a movement named
Vehicle is not shown, the same way animals are left out while *Show animals* is off. A person word beats a vehicle
word (`DetectionKinds`), so only a picture with no person word at all is dropped. With it off, the detection waits for
its look (a second or two) before it appears, and a left-out vehicle doesn't start the quiet time.

## The line

A *Line crossed* detection now zooms onto, and shows ML Kit, the blob that crossed (`MotionResult.lineBox`). Before,
when zones were also drawn, it used the box of whatever was moving inside the zones, and when nothing was, the whole
picture.

Known limit: the line still follows the **biggest** moving blob in the whole picture, so a large car passing elsewhere
can be the blob that is followed while a person crosses. Draw the line where cars don't go.

## Saved and backed up

`lookZones` is saved with the camera in the `motion_detect` file as `"look"` (left out when empty; older settings have
none), so it goes wherever the movement settings go. `vehicles` is saved with the What moved switches as `"veh"`
(missing = on).

## Tests

`LookAreaTest` (the cut, the grey, when not to look), `LookAreaConfigTest` (saving, the fallback to zones, Show
vehicles), `LineBoxTest` (the crossing's box).

## Not verified

Built and unit tested only. Not seen on the tablet: whether ML Kit names people better on the grey-painted pieces,
and how often a look is skipped because the piece is too small. Check Settings → What moved → *Last look* and
Diagnostics with More logging → Movement detection on ("only the look area" in each look's line, "No look: …" when
skipped).
