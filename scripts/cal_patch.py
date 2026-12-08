#!/usr/bin/env python3
"""One-time patch for Panels.kt: day cells without overlap, taller rows, grouped holiday list.

Every replacement must match exactly once, or the script stops before writing anything.
"""
from pathlib import Path

p = Path("app/src/main/java/app/camdeck/ui/Panels.kt")
t = p.read_text(encoding="utf-8")


def sub(text, old, new, label):
    n = text.count(old)
    if n != 1:
        raise SystemExit(f"{label}: expected 1 match, found {n}")
    return text.replace(old, new)


def splice(text, start, end, new, label):
    if text.count(start) != 1 or text.count(end) != 1:
        raise SystemExit(f"{label}: markers found {text.count(start)} / {text.count(end)} times")
    a, b = text.index(start), text.index(end)
    if b <= a:
        raise SystemExit(f"{label}: end before start")
    return text[:a] + new + text[b:]


if "HolGroup" in t:
    print("already patched")
    raise SystemExit(0)

# Rows tall enough for the number, the Hebrew day and the dots.
t = sub(t, "            val rowH = if (compact && bounded) maxOf(34.dp, boxH / weeks) else 42.dp\n",
        "            val rowH = if (compact && bounded) maxOf(44.dp, boxH / weeks) else 50.dp\n", "rowH")

# Day cell: number, Hebrew day, dots stacked in one column. Before, the dots were pinned to the
# bottom of the cell on top of the Hebrew day, and covered it whenever the row was short.
t = splice(t, "    Box(modifier.padding(1.5.dp)) {\n        if (cell != null) {", "@Composable\ninternal fun Dot(color: Color) {", r'''    Box(modifier.padding(1.5.dp)) {
        if (cell != null) {
            val isToday = cell.date == today
            val past = cell.date.isBefore(today)
            val major = holidays?.any { it.major } == true
            val holiday = holidays?.any { it.category == "holiday" } == true
            val roshChodesh = holidays?.any { it.category == "roshchodesh" } == true
            val bg = when {
                major -> Palette.Accent2.copy(alpha = 0.13f)
                shabbos -> Palette.CardHi.copy(alpha = 0.7f)
                else -> Color.Transparent
            }
            val heb = when {
                cell.hDay == 1 && hebrewLetters -> cell.hMonthHe
                cell.hDay == 1 -> cell.hMonth.take(5)
                hebrewLetters -> HebrewDate.gematria(cell.hDay)
                else -> "${cell.hDay}"
            }
            Column(
                Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(bg).padding(top = 3.dp, bottom = 3.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    Modifier.size(22.dp).clip(CircleShape).background(if (isToday) Palette.Accent else Color.Transparent),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        "${cell.date.dayOfMonth}",
                        color = when {
                            isToday -> Palette.OnAccent
                            holiday -> Palette.Accent2
                            past -> Palette.TextDim
                            else -> Palette.Text
                        },
                        fontSize = 12.sp, lineHeight = 13.sp,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1, softWrap = false
                    )
                }
                Text(
                    heb,
                    color = if (cell.hDay == 1) Palette.Accent2 else Palette.TextDim.copy(alpha = if (past) 0.6f else 1f),
                    fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip,
                    modifier = Modifier.padding(top = 1.dp)
                )
                Spacer(Modifier.weight(1f))
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (holiday) Dot(Palette.Accent2)
                    if (roshChodesh) Dot(Palette.Accent)
                    if (hasEvent) Dot(Palette.Good)
                    if (hasCustom) Dot(Color(EventStore.RED))
                }
            }
        }
    }
}

''', "daycell")

# Holiday list: one line per holiday with its date range ("Tue 8 – Sat 12  Chanukah") instead of
# one line per night, so more of the month fits and nothing repeats.
t = splice(t, "private fun HolidayList(items: List<HolidayItem>, today: LocalDate, s: AppSettings) {",
           "// ------------------------------------------------------------------ agenda", r'''private fun HolidayList(items: List<HolidayItem>, today: LocalDate, s: AppSettings) {
    val parshaInClock = s.clockShowParsha && s.showHebrewDate && s.clockPlacement != ClockPlacement.OFF
    val groups = mutableListOf<HolGroup>()
    val seen = mutableSetOf<String>()
    for (h in items.sortedBy { it.date }) {
        if (h.date.isBefore(today)) continue
        val take = when (h.category) {
            "candles", "havdalah" -> s.monthListCandles && seen.add(h.category)
            "parashat" -> !parshaInClock && seen.add(h.category)
            "holiday", "roshchodesh" -> true
            else -> false
        }
        if (!take) continue
        val full = if (s.hebrewDateHebrew && h.hebrew.isNotBlank()) h.hebrew else h.title
        // "Chanukah: 5 Candles" / "חנוכה: ה׳ נרות" and "Rosh Chodesh Teves" on two days join up.
        val base = if (h.category == "holiday" || h.category == "roshchodesh") full.substringBefore(":").trim().ifBlank { full } else full
        val g = groups.lastOrNull { it.category == h.category && it.base == base && !h.date.isAfter(it.end.plusDays(1)) }
        if (g != null) {
            if (h.date.isAfter(g.end)) g.end = h.date
            g.major = g.major || h.major
            g.days++
        } else {
            if (groups.size >= 7) break
            groups += HolGroup(h.date, h.date, base, full, h.category, h.major)
        }
    }
    if (groups.isEmpty()) return
    Spacer(Modifier.height(6.dp))
    val loc = Locale.getDefault()
    val day = DateTimeFormatter.ofPattern("EEE d", loc)
    val anyRange = groups.any { it.end != it.start }
    groups.forEach { g ->
        val dateText = when {
            g.end == g.start -> g.start.format(day)
            g.end.month == g.start.month -> g.start.format(day) + "\u2013" + g.end.dayOfMonth
            else -> g.start.format(day) + "\u2013" + g.end.format(DateTimeFormatter.ofPattern("MMM d", loc))
        }
        val now = !g.start.isAfter(today) && !g.end.isBefore(today)
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                dateText, color = if (now) Palette.Accent else Palette.TextDim, fontSize = 12.sp,
                fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1, softWrap = false, modifier = Modifier.width(if (anyRange) 78.dp else 52.dp)
            )
            Text(
                Bidi.ltrLine(if (g.days > 1) g.base else g.full),
                color = if (g.major) Palette.Accent2 else Palette.Text, fontSize = 13.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
        }
    }
}

/** One line of the holiday list: a holiday and the days it covers. */
private class HolGroup(
    val start: LocalDate,
    var end: LocalDate,
    val base: String,
    val full: String,
    val category: String,
    var major: Boolean,
    var days: Int = 1,
)

''', "holidays")

p.write_text(t, encoding="utf-8")
print("patched", p)
