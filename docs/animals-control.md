# Animals in the tablet's movement detection: Show animals, and how sure it must be

Dec 14. The owner reported: the tablet's movement detection shows "Animal" when there is none; there should be a control for the percentage it shows at, and animals should be off unless switched on.

## Which detections this is about

The thumbnails in the owner's photo said *Animal*, *Vehicle* and *Motion*. UniFi's *People only* was on in the log, so UniFi would have shown people only: these are the **tablet's own detections**, named by Google ML Kit (**Settings → Cameras → Movement detection on this tablet → What moved → Tell what moved**). If animals ever show from UniFi (with *People only* off), that is UniFi's own label and is controlled by *People only* on the UniFi detections page; this page does not change it.

## Why it said Animal

`DetectionLabeler` asks ML Kit for what is in the picture and accepts **any guess at 45% or more**. `DetectionKinds` then looks for the guess in word lists, and a word from the **animal list** (animal, pet, dog, cat, bird, fox, deer, mammal, wildlife, carnivore, **fur, snout, whiskers, paw, tail**, bear ...) made the movement an **Animal**, ahead of every person word except the strong ones (person, face, smile ...). A shadow, a night picture or a parked car can come back as "Fur" or "Mammal" at 46%, and then it is an Animal. I can't see which labels your tablet gave; the line under the switch (**Last look**) and Diagnostics show them.

## What changed (Settings → Cameras → Movement detection on this tablet → What moved, visible while *Tell what moved* is on)

- **Show animals** (**off by default**). Off: a movement that turns out to be an animal is **not shown at all**. On: it is shown as *Animal*, as before.
- **Call it an animal only when at least N% sure** (50 to 95%, 80 by default). An animal guess under N% is **not counted**, as if ML Kit had not given it. So a weak "Fur 46%" no longer makes a movement an animal, and no longer beats a weak person word (a person at night labeled "Clothing" with a faint "Fur" used to be an Animal). What else is in the picture decides; with nothing else, the movement stays plain **Motion** (it is not dropped).

So: with Show animals off, **raise the number** and fewer things are called animals (fewer are dropped, more stay as plain Motion); **lower it** and more are called animals and dropped. The strong person words (person, face, smile, human ...) still win over any animal guess, so a person is not lost to an animal.

## What it does to timing

With *Tell what moved* on and *Show animals* off (the default after this change), a detection **waits for the look at its picture** (a second or two, at most about four) before it appears, because the look can drop it. Before, with only *Tell what moved* on, the detection appeared at once as *Motion* and was renamed a moment later; an animal can't be dropped after it is already on screen, so waiting is the clean way. With Show animals **on** (and *ignore plants and shadows* off) it is added at once and named afterwards, as before. A dropped movement does not start the quiet time, so a person arriving right after an animal is still reported (after a three-second pause), like a shadow.

## Safe by default

- The new switches are saved in the small settings cache (`motion_ai`: `animals`, `ap`). A choice saved before has neither: it keeps its switches, **animals are off** and the percentage is 80.
- A look that can't be done (busy, timed out, an error) still leaves the detection as plain *Motion*: nothing is dropped unless ML Kit gave a clear answer.
- The percentage is held to 50 to 95 when it is read and when it is used.
- The log says once, and then every 25th time, how many movements were left out for being animals (**Settings → Diagnostics**); with *More logging* → *Movement detection on this tablet* every look is written, with the labels and the percentage in use.

Code: `motion/DetectionKinds.kt` (`classify(labels, animalMin)`, pure and tested in `AnimalControlTest`), `motion/MotionAiConfig.kt` (the switches, `waitsForLook`), `motion/DetectionLabeler.kt`, `motion/MotionEngine.kt` (`report`, `nameLater`), `ui/MotionSettings.kt`.

## Not verified on a device

The rules are unit tested; the model's real answers are not. Things to look at: with Show animals off and 80%, the thumbnails that said Animal stop appearing; a person at the door at night still shows; the *Last look* line shows what ML Kit said. If real animals still slip through (or a person is dropped), tell me the *Last look* line and I'll tune the lists and the default.
