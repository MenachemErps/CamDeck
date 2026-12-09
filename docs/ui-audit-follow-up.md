# UI audit follow-up

This supplements `ui-audit.md`.

## Landed

- Home grid placement and decoding now use the same bounds. Older layouts can retain tiles below the previous row limit. A move that would push a neighbor out of bounds leaves the layout unchanged. The add scan includes the last legal row. Saved collisions are repaired where there is room.
- JVM regression tests cover resize and save/reload, legacy migration, collisions, the final row, and all presets. The APK workflow runs release unit tests before publishing.
- Classic placement choices are replaced by edit-home guidance in grid mode. Zmanim field destinations remain available. Shared settings headings and wrapping controls have improved accessibility and RTL layout.
- Calendar event details use labeled Material controls, responsive sizing, and a separate reading text size under Settings > Screen layout. Edit, delete confirmation, and invitation photo viewing remain available.

## Still open

- Review any classic-only height controls that do not use the shared placement selector, particularly Photos. Keep saved classic preferences intact.
- Finish the full calendar and weather icon pass, remaining feature-specific Light-mode contrast, and independent typography for other screens and individual clock lines.
- Consolidate the classic, wide, and tall clock formatting without changing Hebrew date rollover, event visibility, or Zmanim behavior.
- On the tablet, resize Google/Samsung widgets and reboot, check the largest text settings in small tiles, and enter and exit edit mode while a camera is live. A passing build and JVM tests do not verify these behaviors.
