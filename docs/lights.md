# Lighting (HS220 / legacy Kasa switches)

Testing phase. Runs on the tablet; the hardware tests below are still open.

## Files (`app/src/main/java/app/camdeck/lights/`)

| File | Role |
|---|---|
| `LegacyKasa.kt` | `LegacyKasaClient`: the old password-free protocol on local port 9999 (sysinfo, on/off, brightness, preset brightness while off, schedule rules, clock) |
| `LegacyPlan.kt` | Which rules each switch should hold (`want`), the add/delete difference from what it holds (`diff`), and the one-rule-per-time checks (`clash`) |
| `LegacyTools.kt` | Hands-on tools for the Test dialog: check connection, on/off, read rules, remove CamDeck's rules |
| `SmartRules.kt` | `SmartRule` (Smart-Action style: scope, time, per-switch actions, backup) and `RuleCompiler` (turns rules into dated events, resolves overrides, reports clashes, builds weekly backup rules) |
| `SmartRuleJson.kt` | Saving and loading rules as JSON; damaged entries are skipped |
| `LightStore.kt` | Switches, rules, rules mode, scan network, history log; preference file `camdeck_lights` |
| `LightPlanner.kt` | Zmanim, Shabbos / Yom Tov days, the "locked" window (no writing from an hour before candle lighting until it ends) |
| `LightSync.kt` | When to sync (after each change and every 3 hours). In rules mode it hands off to `RuleSync`; otherwise it runs the older AES / Kasa-account path, for switches not marked `legacy` only |
| `RuleSync.kt` | Writes the next 7 days to each switch as one-time rules (plus backups), reads them back, retries up to 3 rounds, sets brightness while off, finds switches and moved switches |
| `LightSubnet.kt` | Parsing the network to search ("172.16.0.x") |
| `TpLinkClient.kt` | Newer TP-Link protocols on port 80 (Kasa-account path); not used by the HS220 v3 switches |

UI: `ui/LightRulesScreen.kt` (rules screen, editor, Test dialog, 3-week preview) opened from `ui/KasaTile.kt` through `LightingDialog`.

## How a rule reaches a switch

Rules screen -> `LightStore.updateRules` (JSON) -> `LightSync.requestSync` -> `RuleSync.run` -> `RuleCompiler.compile` (next 7 days) -> `LegacyPlan.want` / `diff` -> `LegacyKasaClient` add/delete -> read back and compare.

## Rules

- A rule for one particular Shabbos or Yom Tov overrides the every-Shabbos / every-Yom-Tov rules for the switches it names, that day only. A Yom Tov rule overrides a Shabbos rule. "Skip" leaves a switch out on one day.
- One rule per time: a switch refuses a rule at the same weekday and minute as one it holds (error -12). CamDeck never sends two of its own for one slot, deletes its old rule in a slot before adding the new one, and reports (doesn't send) a rule whose slot is held by another app's schedule.
- Brightness: a switch rule only turns on or off. CamDeck (the app, not the switch) sets the next ON's level while the light is off, after every OFF and at each sync: the next ON's level, or 100% when it has none. If the light is on at that moment it tries again every 2 minutes until it is off. When the tablet is off the switch's rules still fire, at the level last set.
- Backup: optional weekly rule kept in the switch itself, for when the tablet is off. On/off only.
- CamDeck's rules on a switch are named starting with `camdeck:`. Rules made in other apps are never touched.
- Tapo / Kasa Smart Actions are not stored in the switches (they run from the cloud), so CamDeck can't see them. When CamDeck writes new rules to a switch, its status reminds the user to turn off the matching Smart Action.

## Switches

- Only switches marked `legacy` (they answer on port 9999) are used in rules mode; the Kasa-account path uses the others.
- One switch listed twice (same MAC in any notation, or same IP) is synced once and reported.
- "Remove CamDeck's rules" (one switch or all) waits for a sync that is writing, so the sync can't put rules back. Removing from all switches also turns "Keep the switches up to date" off.

## Errors

Only network failures mark a switch unreachable and start a search for its new address by MAC. A rule the switch refuses is reported by its time and the switch's other rules are still written. Other failures are shown on the switch and logged to Diagnostics under "Lights".

## Still to verify on hardware

The internet-unplugged test (T1) and the other tests in the HS220 handoff, rule capacity, daylight saving, a rule whose minute has already started, then one real rule from the tablet.
