#!/usr/bin/env python3
"""One-time patch: the Immich photo card becomes a normal dashboard card (it scrolls with the side
panel instead of being pinned under it), and the card order can be changed in Settings.
Every block must match exactly; otherwise nothing is written."""
import pathlib, sys
ROOT = pathlib.Path(__file__).resolve().parent.parent
edits = {}
def edit(rel, old, new, count=1):
    edits.setdefault(rel, []).append((old, new, count))

P = "app/src/main/java/app/camdeck/ui/Panels.kt"
edit(P, """    data object Music : PanelItem()
    data class Widget""", """    data object Music : PanelItem()
    data object Photos : PanelItem()      // Immich memories
    data class Widget""")
edit(P, """        PanelItem.Music -> "music"
        is PanelItem.Widget -> "w${slot.id}\"""", """        PanelItem.Music -> "music"
        PanelItem.Photos -> "photos"
        is PanelItem.Widget -> "w${slot.id}\"""")
edit(P, """    "music" to "Music player",
)""", """    "music" to "Music player",
    "photos" to "Photos (Immich)",
)""")
edit(P, """    "music" -> 12
    else -> 10""", """    "music" -> 12
    "photos" -> 16
    else -> 10""")
edit(P, """    if (ExtraPrefs.current.musicPlacement == where) out += PanelItem.Music
""", """    if (ExtraPrefs.current.musicPlacement == where) out += PanelItem.Music
    if (ExtraPrefs.current.immichPlacement == where) out += PanelItem.Photos
""")
edit(P, """    if (!CrashGuard.safeMode) s.widgets.filter { it.placement == where }.forEach { out += PanelItem.Widget(it) }
    return out
}""", """    if (!CrashGuard.safeMode) s.widgets.filter { it.placement == where }.forEach { out += PanelItem.Widget(it) }
    // In the order chosen in Settings → Screen layout → Card order.
    return CardOrder.sort(out, s)
}""")
edit(P, """            val h = if (item is PanelItem.Widget) 0 else settings.cardHeights[item.sizeKey] ?: 0
""", """            val h = when (item) {
                is PanelItem.Widget -> 0
                // The photo card has no natural height, so it always gets one (Card sizes, or Settings → Photos).
                PanelItem.Photos -> settings.cardHeights["photos"] ?: ExtraPrefs.current.immichCardDp.coerceIn(140, 600)
                else -> settings.cardHeights[item.sizeKey] ?: 0
            }
""")
edit(P, """        PanelItem.Music -> MusicCard(compact, modifier)
        is PanelItem.Widget""", """        PanelItem.Music -> MusicCard(compact, modifier)
        PanelItem.Photos -> ImmichCard(modifier.fillMaxHeight())
        is PanelItem.Widget""")

D = "app/src/main/java/app/camdeck/ui/Dashboard.kt"
edit(D, """            // Immich photo card (Settings → Photos): at the end of the side panel or of a strip.
            val photosAt = ExtraPrefs.current.immichPlacement
            val photoCardDp = ExtraPrefs.current.immichCardDp
            val hasSide = side.isNotEmpty() || photosAt == Placement.SIDE
            val hasTop = top.isNotEmpty() || photosAt == Placement.TOP
            val hasBottom = bottom.isNotEmpty() || photosAt == Placement.BOTTOM

            @Composable
            fun DashSideColumn(modifier: Modifier) {
                if (photosAt != Placement.SIDE) {
                    SidePanel(activity, settings, side, modifier)
                } else {
                    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (side.isNotEmpty()) SidePanel(activity, settings, side, Modifier.weight(1f).fillMaxWidth())
                        ImmichCard(
                            if (side.isEmpty()) Modifier.weight(1f).fillMaxWidth()
                            else Modifier.fillMaxWidth().height(photoCardDp.coerceIn(140, 600).dp)
                        )
                    }
                }
            }

            @Composable
            fun DashStripRow(isTop: Boolean) {
                val items = if (isTop) top else bottom
                if (photosAt != (if (isTop) Placement.TOP else Placement.BOTTOM)) {
                    Strip(activity, settings, items, Modifier.fillMaxWidth().heightIn(max = stripHeight))
                } else {
                    Row(Modifier.fillMaxWidth().height(stripHeight), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (items.isNotEmpty()) Strip(activity, settings, items, Modifier.weight(1f).fillMaxHeight())
                        ImmichCard(
                            if (items.isEmpty()) Modifier.weight(1f).fillMaxHeight()
                            else Modifier.width(stripHeight * 1.6f).fillMaxHeight()
                        )
                    }
                }
            }
""", """            // The Immich photo card is an ordinary card in these lists, so it scrolls with the rest.
            val hasSide = side.isNotEmpty()
            val hasTop = top.isNotEmpty()
            val hasBottom = bottom.isNotEmpty()

            @Composable
            fun DashSideColumn(modifier: Modifier) {
                SidePanel(activity, settings, side, modifier)
            }

            @Composable
            fun DashStripRow(isTop: Boolean) {
                Strip(activity, settings, if (isTop) top else bottom, Modifier.fillMaxWidth().heightIn(max = stripHeight))
            }
""")

S = "app/src/main/java/app/camdeck/ui/SettingsScreen.kt"
edit(S, """    SectionHeader("Card sizes", \"""", """    CardOrderSettings(s)
    SectionHeader("Card sizes", \"""")
edit(S, "Each card's own position is set in its section (Weather, Calendar & events, Zmanim, Music, Widgets).",
     "Each card's own position is set in its section (Weather, Calendar & events, Zmanim, Music, Photos, Widgets); their order is set below.")

def main():
    out, errors = {}, []
    for rel, items in edits.items():
        p = ROOT / rel
        t = p.read_text(encoding="utf-8")
        for old, new, n in items:
            c = t.count(old)
            if c != n:
                errors.append(f"{rel}: expected {n}, found {c}:\n{old[:200]}")
                continue
            t = t.replace(old, new)
        out[p] = t
    if errors:
        print("PATCH FAILED, nothing written:\n\n" + "\n\n".join(errors)); sys.exit(1)
    for p, t in out.items():
        p.write_text(t, encoding="utf-8"); print("patched", p.relative_to(ROOT))
main()
