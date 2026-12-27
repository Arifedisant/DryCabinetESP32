package com.xcalt.drycabinet

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

private val RANGES = listOf("24 hours" to 1, "7 days" to 7, "30 days" to 30)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(m: Model) {
    var pick by rememberSaveable { mutableIntStateOf(0) }
    val days = RANGES[pick].second
    val now = System.currentTimeMillis() / 1000
    val list = remember(m.history, days) { m.history.orEmpty().filter { it.t > now - days * 86400L && it.t <= now + 600 } }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            RANGES.forEachIndexed { i, r ->
                SegmentedButton(pick == i, { pick = i }, SegmentedButtonDefaults.itemShape(i, RANGES.size), icon = {}) { Text(r.first) }
            }
        }
        if (list.size < 2) {
            Text("No history yet", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 40.dp))
            Text("The cabinet saves one point every 12 minutes. The graph appears after two points.", color = Dim)
            return@Column
        }
        val s = m.state
        // End the line at the reading of this moment, so a power outage shows at once instead of after the next saved record.
        val live = s?.takeIf { !it.lost && !m.offline && now * 1000 - m.historyAt < 600_000 }
        Chart("Humidity", "%", list, { it.rh }, live?.rh, days, now, Blue, s?.let { it.stop..it.start })
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Tile("Lowest", "%.1f %%".format(list.minOf { it.rh }), Modifier.weight(1f))
            Tile("Average", "%.1f %%".format(list.map { it.rh }.average()), Modifier.weight(1f))
            Tile("Highest", "%.1f %%".format(list.maxOf { it.rh }), Modifier.weight(1f))
        }
        val minutes = list.sumOf { it.run } * 12 / 100
        Row(Modifier.height(IntrinsicSize.Min)) {
            Tile("Time spent dehumidifying", "${minutes / 60} h ${minutes % 60} min  (${list.sumOf { it.run } / list.size} %)", Modifier.fillMaxWidth())
        }
        Chart("Temperature", "°C", list, { it.temp }, live?.temp, days, now, Color(0xFFF08A4B), null)
    }
}

@Composable
private fun Chart(title: String, unit: String, list: List<Rec>, value: (Rec) -> Float, live: Float?, days: Int, now: Long, color: Color, band: ClosedFloatingPointRange<Float>?) {
    // Long ranges are averaged so the line stays readable.
    val step = days * 86400L / if (days == 1) 120 else 240
    val saved = remember(list) { list.groupBy { it.t / step }.map { (_, g) -> g.map { it.t }.average().toLong() to g.map(value).average().toFloat() }.sortedBy { it.first } }
    val pts = if (live != null && now > saved.last().first) saved + (now to live) else saved
    val shown by rememberUpdatedState(pts)
    var touch by remember(list) { mutableStateOf<Pair<Long, Float>?>(null) }
    val measure = rememberTextMeasurer()
    val label = TextStyle(color = Dim, fontSize = 12.sp)
    val from = now - days * 86400L
    Column(Modifier.fillMaxWidth().background(Card, RoundedCornerShape(20.dp)).padding(16.dp)) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Text(touch?.let { "%.1f %s  ".format(it.second, unit) + SimpleDateFormat("d MMM, HH:mm", Locale.ENGLISH).format(Date(it.first * 1000)) }
                ?: if (band != null) "Shaded: target range" else "", color = if (touch != null) Ink else Dim, fontSize = 14.sp)
        }
        Spacer(Modifier.height(10.dp))
        Canvas(Modifier.fillMaxWidth().height(if (band != null) 230.dp else 160.dp).pointerInput(list) {
            val left = 34.dp.toPx()
            fun set(x: Float) { val t = from + ((x - left) / (size.width - left) * days * 86400).toLong(); touch = shown.minByOrNull { abs(it.first - t) } }
            awaitEachGesture {
                val d = awaitFirstDown()
                set(d.position.x)
                horizontalDrag(d.id) { set(it.position.x); it.consume() }
            }
        }) {
            val left = 34.dp.toPx(); val bottom = size.height - 22.dp.toPx(); val top = 8.dp.toPx()
            var lo = minOf(pts.minOf { it.second }, band?.start ?: 99f); var hi = maxOf(pts.maxOf { it.second }, band?.endInclusive ?: -99f)
            val tick = when { hi - lo > 30 -> 10f; hi - lo > 8 -> 5f; else -> 2f }
            lo = floor(lo / tick) * tick; hi = ceil(hi / tick) * tick
            if (hi - lo < tick * 2) hi = lo + tick * 2
            fun x(t: Long) = left + (t - from).toFloat() / (days * 86400f) * (size.width - left)
            fun y(v: Float) = bottom - (v - lo) / (hi - lo) * (bottom - top)
            band?.let { drawRect(Green.copy(alpha = 0.16f), Offset(left, y(it.endInclusive)), Size(size.width - left, y(it.start) - y(it.endInclusive))) }
            var v = lo
            while (v <= hi + 0.01f) {
                drawLine(Line, Offset(left, y(v)), Offset(size.width, y(v)), 1.dp.toPx())
                val t = measure.measure("%.0f".format(v), label)
                drawText(t, topLeft = Offset(left - t.size.width - 8.dp.toPx(), y(v) - t.size.height / 2))
                v += tick
            }
            val f = SimpleDateFormat(if (days == 1) "HH:mm" else "d MMM", Locale.ENGLISH)
            for (i in 0..3) {
                val at = from + days * 86400L * i / 4
                val t = measure.measure(f.format(Date(at * 1000)), label)
                drawText(t, topLeft = Offset(x(at), size.height - t.size.height))
            }
            val path = Path()
            val far = maxOf(step, 720L) * 5 / 2
            pts.forEachIndexed { i, p ->
                if (i == 0 || p.first - pts[i - 1].first > far) path.moveTo(x(p.first), y(p.second)) else path.lineTo(x(p.first), y(p.second))
            }
            drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            // Nothing was measured while the cabinet had no power: bridge the gap with dots and name the long ones.
            val gaps = pts.zipWithNext().filter { (a, b) -> b.first - a.first > far }
            val dots = PathEffect.dashPathEffect(floatArrayOf(1.dp.toPx(), 7.dp.toPx()))
            gaps.forEach { (a, b) -> drawLine(color.copy(alpha = 0.55f), Offset(x(a.first), y(a.second)), Offset(x(b.first), y(b.second)), 2.5.dp.toPx(), StrokeCap.Round, dots) }
            gaps.forEach { (a, b) ->
                val t = measure.measure("Power Outage", label.copy(fontSize = 10.dp.toSp(), lineHeight = 12.dp.toSp()))
                val pill = Size(t.size.width + 12.dp.toPx(), 16.dp.toPx())
                val room = x(b.first) - x(a.first)
                if (b.first - a.first < 3600 || room < pill.width * 0.2f) return@forEach
                val atX = ((x(a.first) + x(b.first) - pill.width) / 2).coerceIn(left, size.width - pill.width)
                // On the dots when it fits, otherwise just above the line, or below it when there is no space above.
                val space = 7.dp.toPx()
                val near = (pts.filter { x(it.first) in atX - space..atX + pill.width + space } + a + b).map { y(it.second) }
                val over = near.min() - space - pill.height
                val at = Offset(atX, if (room > pill.width * 0.95f) (y(a.second) + y(b.second) - pill.height) / 2 else if (over >= top) over else minOf(near.max() + space, bottom - pill.height))
                drawRoundRect(Color(0xFF1B2C40), at, pill, CornerRadius(pill.height / 2))
                drawText(t, topLeft = Offset(at.x + 6.dp.toPx(), at.y + (pill.height - t.size.height) / 2))
            }
            val mark = touch ?: pts.last()
            if (touch != null) drawLine(Dim, Offset(x(mark.first), top), Offset(x(mark.first), bottom), 1.dp.toPx())
            drawCircle(Card, 6.dp.toPx(), Offset(x(mark.first), y(mark.second)))
            drawCircle(color, 4.dp.toPx(), Offset(x(mark.first), y(mark.second)))
        }
    }
}
