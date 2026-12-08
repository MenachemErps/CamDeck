#!/usr/bin/env python3
"""One-time patch: clock-bar overlap, modern month calendar, music player screens, fact/vort settings.

Every replacement must match exactly once, or the script stops before writing anything.
"""
from pathlib import Path

BASE = Path("app/src/main/java/app/camdeck")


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


out = {}

# ============================================================== build.gradle.kts
p = Path("app/build.gradle.kts")
t = p.read_text(encoding="utf-8")
if "media3-session" not in t:
    t = sub(t, '    implementation("androidx.media3:media3-ui:1.8.0")\n',
            '    implementation("androidx.media3:media3-ui:1.8.0")\n'
            '    // Music: play / pause / skip from Bluetooth speakers and headphones\n'
            '    implementation("androidx.media3:media3-session:1.8.0")\n', "gradle")
    out[p] = t

# ============================================================== TorahBitViews.kt
p = BASE / "ui/TorahBitViews.kt"
t = p.read_text(encoding="utf-8")
if "AiKeys.hasAny" not in t:
    t = sub(t, "import app.camdeck.data.ExtraPrefs\n", "import app.camdeck.data.AiKeys\nimport app.camdeck.data.ExtraPrefs\n", "TB import")
    # Smaller chip so it fits beside the Hebrew date.
    t = sub(t, "        label, color = Gold, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,",
            "        label, color = Gold, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,", "TB chip font")
    t = sub(t, "            .padding(horizontal = 8.dp, vertical = 3.dp)\n", "            .padding(horizontal = 7.dp, vertical = 2.dp)\n", "TB chip pad")
    # Backup keys count too; the key now lives in its own section.
    t = sub(t, "    val hasKey = Prefs.current.visionKey.isNotBlank()\n", "    val hasKey = AiKeys.hasAny(Prefs.current)\n", "TB hasKey")
    t = sub(t, r'"They use the AI service and key from Settings \u2192 Calendar & events \u2192 Invitation scanner."',
            r'"They use the AI service and keys from Settings \u2192 AI & API keys (with backups)."', "TB hint")
    out[p] = t

# ============================================================== Panels.kt
p = BASE / "ui/Panels.kt"
t = p.read_text(encoding="utf-8")
if "AnimatedContent" not in t:
    t = sub(t, "import androidx.compose.foundation.background\n",
            "import androidx.compose.animation.AnimatedContent\n"
            "import androidx.compose.animation.core.tween\n"
            "import androidx.compose.animation.fadeIn\n"
            "import androidx.compose.animation.fadeOut\n"
            "import androidx.compose.animation.slideInHorizontally\n"
            "import androidx.compose.animation.slideOutHorizontally\n"
            "import androidx.compose.animation.togetherWith\n"
            "import androidx.compose.foundation.background\n", "P imports")

    # ---- clock bar: buttons beside the Hebrew date, holiday / parsha on its own line
    t = sub(t, "        val hebMax = maxWidth * 0.32f\n", "        val hebMax = maxWidth * 0.36f\n", "P hebMax")
    t = splice(t, "                Column(if (crowded) Modifier.widthIn(max = hebMax) else Modifier.weight(1f)) {",
               "            // Your events in red: up to three lines, the rest counted.", r'''                // Line 1: the Hebrew date with the fact / vort buttons right after it.
                // Line 2: holiday and parsha, with the whole column width to themselves.
                // Before, the buttons shared line 2 with the holiday text, and a right-to-left
                // holiday name ran into the Vort button and was cut off.
                Column(if (crowded) Modifier.widthIn(max = hebMax) else Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            hebDate, color = Palette.Accent, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false)
                        )
                        TorahChip("\uD83D\uDCA1", { torah = TorahBits.Kind.FACT }, Modifier.padding(start = 8.dp))
                        if (isVortDay(today)) TorahChip("\uD83D\uDCDC Vort", { torah = TorahBits.Kind.VORT }, Modifier.padding(start = 4.dp))
                    }
                    if (s.clockShowParsha && extras.isNotEmpty()) {
                        Text(
                            Bidi.join(extras, "  \u00B7  ", rtl = s.hebrewDateHebrew),
                            color = Palette.TextDim, fontSize = 14.sp, lineHeight = 18.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 3.dp)
                        )
                    }
                }
            }

''', "P clock")

    # ---- month calendar: quieter weekday header
    t = sub(t, '''                    dow.getDisplayName(TextStyle.SHORT, Locale.getDefault()),
                    color = if (dow == DayOfWeek.SATURDAY) Palette.Accent else Palette.TextDim,
                    fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(1f)''',
            '''                    dow.getDisplayName(TextStyle.SHORT, Locale.getDefault()).uppercase(Locale.getDefault()),
                    color = if (dow == DayOfWeek.SATURDAY) Palette.Accent else Palette.TextDim,
                    fontSize = 10.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.6.sp,
                    textAlign = TextAlign.Center, modifier = Modifier.weight(1f).padding(bottom = 2.dp)''', "P weekdays")

    # ---- month calendar: months slide in the direction you swiped / tapped
    t = sub(t, '''        val weeks = cells.size / 7
        BoxWithConstraints(Modifier.fillMaxWidth().then(if (compact) Modifier.weight(1f) else Modifier)) {
            val rowH = if (compact && constraints.hasBoundedHeight) maxOf(34.dp, maxHeight / weeks) else 42.dp
            Column(Modifier.fillMaxWidth().then(if (compact) Modifier.fillMaxHeight().verticalScroll(rememberScrollState()) else Modifier)) {
                cells.chunked(7).forEach { week ->''', '''        BoxWithConstraints(Modifier.fillMaxWidth().then(if (compact) Modifier.weight(1f) else Modifier)) {
            val boxH = maxHeight
            val bounded = constraints.hasBoundedHeight
            AnimatedContent(
                targetState = shown,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInHorizontally(tween(260)) { w -> dir * w / 3 } + fadeIn(tween(260))) togetherWith
                        (slideOutHorizontally(tween(200)) { w -> -dir * w / 3 } + fadeOut(tween(200)))
                },
                label = "month"
            ) { ym ->
            val monthCells = remember(ym) { buildCells(ym) }
            val weeks = monthCells.size / 7
            val rowH = if (compact && bounded) maxOf(34.dp, boxH / weeks) else 42.dp
            Column(Modifier.fillMaxWidth().then(if (compact) Modifier.fillMaxHeight().verticalScroll(rememberScrollState()) else Modifier)) {
                monthCells.chunked(7).forEach { week ->''', "P anim open")
    t = sub(t, '''                if (compact) Bottom()
            }
        }
        if (!compact) Bottom()''', '''                if (compact) Bottom()
            }
            }
        }
        if (!compact) Bottom()''', "P anim close")

    # ---- month arrows: round buttons, "Today" as a pill
    t = splice(t, "internal fun NavText(label: String, onClick: () -> Unit) {", "/**\n * One day:", r'''internal fun NavText(label: String, onClick: () -> Unit) {
    val arrow = label.length == 1
    Box(
        Modifier
            .padding(horizontal = 3.dp)
            .then(if (arrow) Modifier.size(44.dp) else Modifier.height(36.dp))
            .clip(if (arrow) CircleShape else RoundedCornerShape(50))
            .background(Palette.CardHi)
            .clickable { onClick() }
            .padding(horizontal = if (arrow) 0.dp else 14.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, color = Palette.Text, fontSize = if (arrow) 26.sp else 13.sp, lineHeight = if (arrow) 26.sp else 15.sp,
            fontWeight = if (arrow) FontWeight.Normal else FontWeight.SemiBold
        )
    }
}

''', "P nav")

    # ---- day cell: centred number (today in a filled circle), Hebrew day under it, dots at the bottom
    t = splice(t, "    Box(modifier.padding(1.dp)) {\n        if (cell != null) {", "@Composable\ninternal fun Dot(color: Color) {", r'''    Box(modifier.padding(1.5.dp)) {
        if (cell != null) {
            val isToday = cell.date == today
            val past = cell.date.isBefore(today)
            val major = holidays?.any { it.major } == true
            val holiday = holidays?.any { it.category == "holiday" } == true
            val roshChodesh = holidays?.any { it.category == "roshchodesh" } == true
            val bg = when {
                major -> Palette.Accent2.copy(alpha = 0.16f)
                shabbos -> Palette.CardHi.copy(alpha = 0.7f)
                else -> Color.Transparent
            }
            val heb = when {
                cell.hDay == 1 && hebrewLetters -> cell.hMonthHe
                cell.hDay == 1 -> cell.hMonth.take(5)
                hebrewLetters -> HebrewDate.gematria(cell.hDay)
                else -> "${cell.hDay}"
            }
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(bg)) {
                Column(Modifier.fillMaxSize().padding(top = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(20.dp).clip(CircleShape).background(if (isToday) Palette.Accent else Color.Transparent),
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
                        fontSize = 10.sp, lineHeight = 11.sp, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip
                    )
                }
                Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    if (holiday) Dot(Palette.Accent2)
                    if (roshChodesh) Dot(Palette.Accent)
                    if (hasEvent) Dot(Palette.Good)
                    if (hasCustom) Dot(Color(EventStore.RED))
                }
            }
        }
    }
}

''', "P daycell")
    out[p] = t

# ============================================================== MusicViews.kt
p = BASE / "ui/MusicViews.kt"
t = p.read_text(encoding="utf-8")
if "MpQueue" not in t:
    t = sub(t, "import androidx.compose.foundation.Canvas\n",
            "import androidx.compose.animation.animateColorAsState\n"
            "import androidx.compose.animation.core.LinearEasing\n"
            "import androidx.compose.animation.core.RepeatMode\n"
            "import androidx.compose.animation.core.animateFloat\n"
            "import androidx.compose.animation.core.infiniteRepeatable\n"
            "import androidx.compose.animation.core.rememberInfiniteTransition\n"
            "import androidx.compose.animation.core.tween\n"
            "import androidx.compose.foundation.Canvas\n"
            "import androidx.compose.foundation.horizontalScroll\n"
            "import androidx.compose.ui.graphics.Brush\n", "MV imports")

    # Tile: elapsed / remaining time and the sleep timer under the progress bar.
    t = sub(t, '''            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
        }''', '''            LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            if (!compact) {
                Row(Modifier.fillMaxWidth().padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(mpTime(st.positionMs), color = cs.onSurfaceVariant, fontSize = 11.sp)
                    Spacer(Modifier.weight(1f))
                    if (st.sleepText.isNotBlank()) Text("\\uD83C\\uDF19 " + st.sleepText, color = cs.primary, fontSize = 11.sp, maxLines = 1)
                    Spacer(Modifier.weight(1f))
                    Text("-" + mpTime(st.durationMs - st.positionMs), color = cs.onSurfaceVariant, fontSize = 11.sp)
                }
            }
        }''', "MV tile")

    # Big player: background tinted from the album art, slightly bigger art.
    t = sub(t, "    var tab by rememberSaveable { mutableIntStateOf(0) }\n",
            "    var tab by rememberSaveable { mutableIntStateOf(0) }\n"
            "    val nowSt by MusicPlayer.state.collectAsState()\n"
            "    val tint = rememberArtTint(nowSt.current)\n", "MV tint state")
    t = sub(t, "                val art = minOf(pane - 48.dp, h * 0.30f)\n", "                val art = minOf(pane - 72.dp, h * 0.34f)\n", "MV art size")
    t = sub(t, "                    MpNowPlaying(true, art, Modifier.width(pane).fillMaxHeight().verticalScroll(rememberScrollState()))\n",
            "                    MpNowPlaying(\n"
            "                        true, art,\n"
            "                        Modifier.width(pane).fillMaxHeight().clip(RoundedCornerShape(24.dp))\n"
            "                            .background(Brush.verticalGradient(listOf(tint, Color.Transparent)))\n"
            "                            .padding(horizontal = 12.dp, vertical = 8.dp).verticalScroll(rememberScrollState())\n"
            "                    )\n", "MV pane")

    # Up next tab.
    t = sub(t, 'listOf("Library", "Bluetooth", "Settings")', 'listOf("Library", "Up next", "Bluetooth", "Settings")', "MV tabs")
    t = sub(t, "        0 -> MpLibrary(modifier)\n        1 -> MpBluetooth(modifier)\n",
            "        0 -> MpLibrary(modifier)\n        1 -> MpQueue(modifier)\n        2 -> MpBluetooth(modifier)\n", "MV tab body")

    # Shuffle / repeat / sleep timer chips (scroll sideways if the pane is narrow).
    t = sub(t, '''        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = st.shuffle''', '''        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            FilterChip(selected = st.shuffle''', "MV chips row")
    t = sub(t, '''            FilterChip(selected = st.repeat != MusicPlayer.Repeat.OFF, onClick = { MusicPlayer.cycleRepeat() }, label = { Text(st.repeat.label) }, enabled = !locked)
''', '''            FilterChip(selected = st.repeat != MusicPlayer.Repeat.OFF, onClick = { MusicPlayer.cycleRepeat() }, label = { Text(st.repeat.label) }, enabled = !locked)
            FilterChip(
                selected = st.sleepText.isNotBlank(), onClick = { MusicPlayer.cycleSleep() },
                label = { Text(if (st.sleepText.isBlank()) "\\uD83C\\uDF19 Sleep timer" else "\\uD83C\\uDF19 " + st.sleepText) },
                enabled = cur != null
            )
''', "MV sleep chip")

    # Track list: moving bars on the track that is playing (instead of its length).
    t = sub(t, '''        if (t.durationMs > 0) Text(mpTime(t.durationMs), color = cs.onSurfaceVariant, fontSize = 12.sp)
    }
}''', '''        val playingNow = MusicPlayer.state.collectAsState().value.playing
        if (current && playingNow) EqBars(cs.primary)
        else if (t.durationMs > 0) Text(mpTime(t.durationMs), color = cs.onSurfaceVariant, fontSize = 12.sp)
    }
}''', "MV eq")

    t = t.rstrip("\n") + "\n" + r'''
// ------------------------------------------------------------------ up next, now-playing touches

/** The Up next tab: the track playing, then what follows in play order (shuffle included). Tap one to jump to it. */
@Composable
private fun MpQueue(modifier: Modifier) {
    val st by MusicPlayer.state.collectAsState()
    val cs = MaterialTheme.colorScheme
    val locked = st.lockUntil != null
    val next = remember(st.current, st.shuffle, st.repeat, st.queueSize) { MusicPlayer.upNext(200) }
    Column(modifier) {
        val cur = st.current
        if (cur == null) {
            Text("Nothing is playing. Pick something in the Library tab.", color = cs.onSurfaceVariant, fontSize = 14.sp, modifier = Modifier.padding(8.dp))
            return@Column
        }
        Text("Now playing", color = cs.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
        MpTrackRow(cur, true, enabled = true) {}
        Text(
            when {
                next.isNotEmpty() -> "Up next \u00B7 ${next.size}${if (next.size >= 200) "+" else ""} " + if (next.size == 1) "track" else "tracks"
                st.repeat == MusicPlayer.Repeat.ALL -> "Up next: the queue starts again"
                else -> "Nothing after this track"
            },
            color = cs.primary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp, top = 12.dp, bottom = 4.dp)
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
            itemsIndexed(next, key = { i, (qi, _) -> "q${qi}_$i" }) { _, (qi, t) ->
                MpTrackRow(t, false, enabled = !locked) { MusicPlayer.jumpTo(qi) }
            }
        }
    }
}

/** Three bouncing bars, like other players show on the track that is playing. Drawn by the app, so it looks the same on every Android version. */
@Composable
private fun EqBars(color: Color) {
    val tr = rememberInfiniteTransition(label = "eq")
    val a by tr.animateFloat(0.3f, 1f, infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    val b by tr.animateFloat(1f, 0.35f, infiniteRepeatable(tween(520, easing = LinearEasing), RepeatMode.Reverse), label = "b")
    val c by tr.animateFloat(0.5f, 0.9f, infiniteRepeatable(tween(360, easing = LinearEasing), RepeatMode.Reverse), label = "c")
    Canvas(Modifier.size(18.dp)) {
        val bw = size.width / 5f
        listOf(a, b, c).forEachIndexed { i, f ->
            val h = size.height * f
            drawRoundRect(color, Offset(bw * (i * 2), size.height - h), GSize(bw, h), CornerRadius(bw / 2))
        }
    }
}

/**
 * A soft colour taken from the album art (its average colour), used behind the now-playing pane,
 * the way Apple Music and YouTube Music tint the player. Fades when the track changes. No blur
 * effect is used, so it looks the same on every Android version. Tracks without art: no tint.
 */
@Composable
private fun rememberArtTint(track: MusicPlayer.Track?): Color {
    val context = LocalContext.current
    val target by produceState(Color.Transparent, track?.id) {
        value = try {
            val b = if (track == null) null else MusicPlayer.art(context, track, 128)
            if (b == null) Color.Transparent else {
                val soft = if (b.config == Bitmap.Config.HARDWARE) b.copy(Bitmap.Config.ARGB_8888, false) else b
                Color(Bitmap.createScaledBitmap(soft, 1, 1, true).getPixel(0, 0)).copy(alpha = 0.42f)
            }
        } catch (_: Throwable) {
            Color.Transparent
        }
    }
    val c by animateColorAsState(target, tween(600), label = "artTint")
    return c
}
'''
    out[p] = t

for path, text in out.items():
    path.write_text(text, encoding="utf-8")
    print(f"patched {path}")
print("done" if out else "nothing to patch")
