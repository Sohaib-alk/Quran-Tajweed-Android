package com.qurantajweed.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.cos
import kotlin.math.sin

/** A clock with a looping arrow: the "reading history" icon. */
@Composable
fun HistoryIcon(color: Color, modifier: Modifier = Modifier.size(22.dp)) {
    Canvas(modifier) {
        val w = size.width
        val stroke = w * 0.095f
        val c = Offset(w / 2f, size.height / 2f)
        val r = w * 0.37f
        drawArc(
            color = color,
            startAngle = 205f,
            sweepAngle = 315f,
            useCenter = false,
            topLeft = Offset(c.x - r, c.y - r),
            size = Size(2 * r, 2 * r),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        // arrow head where the arc ends (at 160°), pointing along the circle
        val a = Math.toRadians(160.0)
        val e = Offset(c.x + r * cos(a).toFloat(), c.y + r * sin(a).toFloat())
        val t = Offset(-sin(a).toFloat(), cos(a).toFloat())
        val n = Offset(cos(a).toFloat(), sin(a).toFloat())
        val tip = Offset(e.x + t.x * r * 0.5f, e.y + t.y * r * 0.5f)
        val b1 = Offset(e.x + n.x * r * 0.34f, e.y + n.y * r * 0.34f)
        val b2 = Offset(e.x - n.x * r * 0.34f, e.y - n.y * r * 0.34f)
        drawPath(Path().apply { moveTo(tip.x, tip.y); lineTo(b1.x, b1.y); lineTo(b2.x, b2.y); close() }, color, style = Fill)
        // clock hands
        drawLine(color, c, Offset(c.x, c.y - r * 0.55f), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(color, c, Offset(c.x + r * 0.42f, c.y + r * 0.22f), strokeWidth = stroke, cap = StrokeCap.Round)
    }
}

private fun dayKey(ms: Long): Int {
    val c = Calendar.getInstance().apply { timeInMillis = ms }
    return c.get(Calendar.YEAR) * 1000 + c.get(Calendar.DAY_OF_YEAR)
}

/** The automatic reading history as a full page: every reading session, newest first, grouped by day. */
@Composable
fun ReadingHistoryPage(
    repo: QuranRepository,
    refreshKey: Int,
    onOpen: (surahId: Int, verse: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalThemeColors.current
    val strings = LocalAppStrings.current
    var version by remember { mutableIntStateOf(0) }
    val sessions = remember(version, refreshKey) { ReadingLogCore.group(repo.getReadingSessions()) }
    var confirmClear by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(setOf<String>()) }
    val locale = if (strings.isArabic) Locale("ar") else Locale.ENGLISH
    val timeFmt = remember(locale) { DateFormat.getTimeInstance(DateFormat.SHORT, locale) }
    val dateFmt = remember(locale) { DateFormat.getDateInstance(DateFormat.LONG, locale) }
    val todayKey = remember(version, refreshKey) { dayKey(System.currentTimeMillis()) }
    val yesterdayKey = remember(version, refreshKey) { dayKey(System.currentTimeMillis() - 24L * 3600 * 1000) }

    BackHandler(onBack = onDismiss)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .pointerInput(Unit) { detectTapGestures { } }
            .windowInsetsPadding(WindowInsets.safeDrawing)
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.cardSurface)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(colors.pillBackground)
                    .border(1.dp, colors.pillBorder, CircleShape)
                    .clickable { onDismiss() },
                contentAlignment = Alignment.Center
            ) {
                Text(text = if (strings.isArabic) "→" else "←", color = colors.textPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(text = strings.historyTitle, color = colors.textPrimary, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold)
                Text(text = strings.historySubtitle, color = colors.textSubtle, fontSize = 12.sp)
            }
            if (sessions.isNotEmpty() && !confirmClear) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, colors.pillBorder, RoundedCornerShape(12.dp))
                        .clickable { confirmClear = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(text = strings.historyClearAll, color = colors.textSubtle, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(colors.cardBorder))

        if (confirmClear) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0x22F87171))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(text = strings.historyClearConfirm, color = colors.textPrimary, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFFF87171))
                        .clickable { repo.clearReadingLog(); confirmClear = false; version++ }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) { Text(text = strings.historyClearYes, color = Color.Black, fontSize = 12.5.sp, fontWeight = FontWeight.Bold) }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, colors.pillBorder, RoundedCornerShape(10.dp))
                        .clickable { confirmClear = false }
                        .padding(horizontal = 14.dp, vertical = 8.dp)
                ) { Text(text = strings.historyCancel, color = colors.textPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Bold) }
            }
        }

        if (sessions.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HistoryIcon(color = colors.textSubtle, modifier = Modifier.size(56.dp))
                    Text(text = strings.historyEmpty, color = colors.textPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(text = strings.historyEmptyHint, color = colors.textSubtle, fontSize = 12.5.sp, lineHeight = 18.sp, textAlign = TextAlign.Center)
                }
            }
        } else {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                LazyColumn(
                    modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    var lastDay = -1
                    val rows = ArrayList<Pair<String?, HistoryRow>>()
                    for (s in sessions) {
                        val k = dayKey(s.lastMs)
                        var header: String? = null
                        if (k != lastDay) {
                            lastDay = k
                            header = when (k) {
                                todayKey -> strings.historyToday
                                yesterdayKey -> strings.historyYesterday
                                else -> dateFmt.format(Date(s.lastMs))
                            }
                        }
                        rows.add(Pair(header, s))
                    }
                    items(rows.size, key = { rows[it].second.ids.first() }) { i ->
                        val (header, s) = rows[i]
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (header != null) {
                                Text(
                                    text = header,
                                    color = colors.textSubtle,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = if (i == 0) 0.dp else 10.dp)
                                )
                            }
                            val name = try { strings.surahName(repo.getSurah(s.surah)) } catch (_: Exception) { "${s.surah}" }
                            val key = s.ids.first()
                            val multi = s.parts.size > 1
                            val open = multi && key in expanded
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(colors.pillBackground.copy(alpha = 0.55f))
                                    .border(1.dp, colors.cardBorder, RoundedCornerShape(16.dp))
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { onOpen(s.surah, if (multi) (s.parts.maxByOrNull { it.startMs }?.to ?: s.to) else s.to) }
                                        .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(text = strings.surahTitlePrefix(name), color = colors.textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                        val tags = s.sources.mapNotNull { strings.sourceName(it) }.joinToString(" • ")
                                        Text(
                                            text = if (s.from == s.to) strings.historyVerse(s.from) else strings.historyVerseRange(s.from, s.to),
                                            color = colors.accentEmerald,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (tags.isNotEmpty()) {
                                            Text(text = tags, color = colors.textSubtle, fontSize = 11.5.sp)
                                        }
                                        if (multi) {
                                            // A clear chip: this card joins several readings, tap to see each one.
                                            Row(
                                                modifier = Modifier
                                                    .padding(top = 6.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(colors.accentEmerald.copy(alpha = 0.14f))
                                                    .border(1.dp, colors.accentEmerald.copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                                                    .clickable { expanded = if (open) expanded - key else expanded + key }
                                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(text = strings.historyParts(s.parts.size), color = colors.accentEmerald, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                Text(text = if (open) "▲" else "▼", color = colors.accentEmerald, fontSize = 12.sp)
                                            }
                                        }
                                    }
                                    Text(text = timeFmt.format(Date(s.lastMs)), color = colors.textSubtle, fontSize = 12.sp)
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .clickable { s.ids.forEach { repo.deleteReadingSession(it) }; version++ },
                                        contentAlignment = Alignment.Center
                                    ) { Text(text = "✕", color = colors.textSubtle, fontSize = 13.sp) }
                                }
                                if (open) {
                                    for (part in s.parts.sortedByDescending { it.startMs }) {
                                        Box(modifier = Modifier.fillMaxWidth().height(1.dp).background(colors.cardBorder))
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { onOpen(part.surah, part.to) }
                                                .padding(start = 22.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = if (part.from == part.to) strings.historyVerse(part.from) else strings.historyVerseRange(part.from, part.to),
                                                    color = colors.textPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold
                                                )
                                                strings.sourceName(part.src)?.let { Text(text = it, color = colors.textSubtle, fontSize = 11.5.sp) }
                                            }
                                            Text(text = timeFmt.format(Date(part.startMs)), color = colors.textSubtle, fontSize = 12.sp)
                                            Box(
                                                modifier = Modifier
                                                    .size(32.dp)
                                                    .clip(CircleShape)
                                                    .clickable { repo.deleteReadingSession(part.id); version++ },
                                                contentAlignment = Alignment.Center
                                            ) { Text(text = "✕", color = colors.textSubtle, fontSize = 12.sp) }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
