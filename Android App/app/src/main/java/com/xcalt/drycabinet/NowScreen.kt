package com.xcalt.drycabinet

import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

@Composable
fun NowScreen(m: Model) {
    val s = m.state
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (m.offline) Banner(Icons.Rounded.WifiOff, "Not connected", "Connect this phone to your home WiFi, or turn on ZeroTier when you are away. The cabinet keeps working by itself.", Amber)
        if (s == null) {
            if (!m.offline) Box(Modifier.fillMaxWidth().height(360.dp), Alignment.Center) { CircularProgressIndicator() }
            return@Column
        }
        if (!m.offline) Alerts.title(s)?.let { Banner(Icons.Rounded.Warning, it, Alerts.text(s), if (s.lost) Red else Amber) }
        val fade = Modifier.alpha(if (m.offline) 0.45f else 1f)
        Gauge(s, m.offline, fade)
        Row(fade.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Tile("Temperature", s.temp?.let { "%.1f °C".format(it) } ?: "No reading", Modifier.weight(1f)) {
                Icon(Icons.Rounded.Thermostat, null, tint = Dim, modifier = Modifier.size(26.dp))
            }
            Tile("Fan", if (s.fan) "Running" else "Off", Modifier.weight(1f)) { Fan(s.fan) }
        }
        SwitchRow(
            Icons.Rounded.Lightbulb, Color(0xFFFFD66B), "Light",
            if (!s.light) "Off" else if (s.lightLeft > 0) "On. Turns off in %d:%02d".format(s.lightLeft / 60, s.lightLeft % 60) else "On",
            s.light, !m.lightBusy && !m.offline, fade,
        ) { m.light(it) }
        val c = m.config
        if (c != null && s.fw >= 105) SwitchRow(
            Icons.Rounded.Monitor, Blue, "Cabinet screen",
            if (s.isNight) "Night hours. Back on at ${hour(c.nightTo)}." else if (c.dark) "Off. Humidity control keeps running." else "On",
            !c.dark && !s.isNight, !m.offline && !s.isNight, fade,
        ) { m.save(c.copy(dark = !it)) }
    }
}

@Composable
private fun Gauge(s: State, offline: Boolean, modifier: Modifier) {
    val rh by animateFloatAsState(s.rh ?: 30f, tween(900), label = "rh")
    val color by animateColorAsState(when { s.rh == null -> Dim; s.high || s.low -> Amber; s.drying -> Blue; else -> Green }, label = "c")
    Box(modifier.fillMaxWidth().widthIn(max = 380.dp).aspectRatio(1.12f), Alignment.Center) {
        val sea = remember { Sea() }
        Water(s, offline, sea, Modifier.fillMaxSize().padding(12.dp))
        Canvas(Modifier.fillMaxSize().padding(12.dp)) {
            val w = 16.dp.toPx()
            val d = minOf(size.width, size.height * 1.12f) - w
            val at = Offset((size.width - d) / 2, w / 2)
            fun angle(v: Float) = 140f + 260f * ((v - 20) / 60).coerceIn(0f, 1f)
            val box = Size(d, d)
            drawArc(Line, 140f, 260f, false, at, box, style = Stroke(w, cap = StrokeCap.Round))
            drawArc(Green.copy(alpha = 0.55f), angle(s.stop), angle(s.start) - angle(s.stop), false, at, box, style = Stroke(w))
            if (s.rh != null) {
                val a = Math.toRadians(angle(rh).toDouble())
                val p = Offset(at.x + d / 2 + d / 2 * cos(a).toFloat(), at.y + d / 2 + d / 2 * sin(a).toFloat())
                drawCircle(Bg, w * 0.98f, p)
                drawCircle(color, w * 0.72f, p)
            }
        }
        Column(Modifier.offset(y = (-24).dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Humidity", color = Dim, fontSize = 16.sp)
            if (s.rh == null) Text("No reading", fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
            else Row {
                Text("%.1f".format(rh), Modifier.alignByBaseline().onGloballyPositioned { sea.at[0] = it }, onTextLayout = { sea.text[0] = it }, fontSize = 72.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum"))
                Text(" %", Modifier.alignByBaseline().onGloballyPositioned { sea.at[1] = it }, onTextLayout = { sea.text[1] = it }, fontSize = 26.sp, color = Dim)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(10.dp).background(color, RoundedCornerShape(5.dp)))
                Text(if (s.drying) "Dehumidifying" else "Normal", fontSize = 20.sp, fontWeight = FontWeight.Medium)
            }
            Spacer(Modifier.height(6.dp))
            Text("Target %.0f to %.0f %%".format(s.stop, s.start), color = Dim, fontSize = 15.sp)
        }
    }
}

private class Sea {
    var work = -1f; var rh = 0f; var last = 0L
    var own: LayoutCoordinates? = null
    val at = arrayOfNulls<LayoutCoordinates>(2)      // the number and the percent sign
    val text = arrayOfNulls<TextLayoutResult>(2)
    val z = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD }

    /** Where a drop lets go: the lowest point of every character of the reading, in pixels of the drawing. */
    fun tips(): List<Offset> {
        val own = own?.takeIf { it.isAttached } ?: return emptyList()
        return (0..1).flatMap { n ->
            val at = at[n]?.takeIf { it.isAttached }; val t = text[n]
            if (at == null || t == null) return@flatMap emptyList()
            val zero = own.localPositionOf(at, Offset.Zero); val chars = t.layoutInput.text
            chars.indices.filter { chars[it] != ' ' }.map { i ->
                val b = t.getBoundingBox(i)
                val part = when (chars[i]) { '1' -> 0.55f; '2' -> 0.3f; '4' -> 0.7f; '7' -> 0.35f; '%' -> 0.78f; else -> 0.5f }
                zero + Offset(b.left + b.width * part, t.firstBaseline)
            }
        }
    }
}

/** Water behind the reading, the same scene as on the cabinet's own screen. It stands higher when the air is more humid. */
@Composable
private fun Water(s: State, offline: Boolean, sea: Sea, modifier: Modifier) {
    val resolver = LocalContext.current.contentResolver
    val still = offline || remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val frame = remember { mutableLongStateOf(0L) }
    LaunchedEffect(still) { while (!still) withFrameNanos { frame.longValue = it } }          // sleeps while the app is not on screen
    Canvas(modifier.onGloballyPositioned { sea.own = it }) {
        val now = frame.longValue
        val want = if (s.drying) 1f else 0f; val rh = s.rh ?: 30f
        if (sea.work < 0) { sea.work = want; sea.rh = rh }
        val ease = if (still) 1f else 1 - exp(-2 * ((now - sea.last) / 1e9f).coerceIn(0f, 0.1f))
        sea.last = now; sea.work += (want - sea.work) * ease; sea.rh += (rh - sea.rh) * ease
        val work = sea.work; val sec = if (still) 0.62 else now / 1e9
        // Drawn in the units of the web page: the ring has its centre at 150, 150 and a radius of 131.
        val edge = 8.dp.toPx(); val d = minOf(size.width, size.height * 1.12f) - 2 * edge; val u = d / 262; val mid = size.width / 2
        val zero = Offset(mid - 150 * u, edge + d / 2 - 150 * u)
        val from = if (s.rh == null) emptyList() else sea.tips().map { (it - zero) / u }
        withTransform({
            translate(zero.x, zero.y); scale(u, u, Offset.Zero)
            clipPath(Path().apply { addOval(Rect(Offset(150f, 150f), 116f)) })
        }) {
            val top = 236 - 34 * ((sea.rh - 30) / 30).coerceIn(0f, 1f); val amp = 1 + 2.2f * work
            for ((i, tip) in from.withIndex()) {
                val f = ((sec / 2.3 + i * 0.382) % 1).toFloat(); val t = (f - 0.45f) / 0.55f; val x = tip.x; val y = tip.y + 2.6f + t * t * 230
                val r0 = 3.6f * f / 0.45f * work
                if (f < 0.45f) drawCircle(Blue, r0, Offset(x, tip.y + 0.7f * r0), 0.75f * work)
                else if (y < top) drawPath(Path().apply {
                    val r = 3.6f
                    moveTo(x, y - r * 2.5f); quadraticTo(x + r * 0.3f, y - r * 1.2f, x + r * 0.88f, y - r * 0.48f)
                    arcTo(Rect(Offset(x, y), r), -28.6f, 237.2f, false)
                    quadraticTo(x - r * 0.3f, y - r * 1.2f, x, y - r * 2.5f)
                }, Blue, 0.6f * work)
                else {
                    val q = (y - top) / 60
                    if (q > 1) continue
                    val a = 0.7f * work * (1 - q)
                    for (k in -1..1) drawCircle(Blue, 1.5f, Offset(x + k * (4 + 12 * q), top - 4 - (if (k == 0) 36 else 26) * q * (1 - q)), a)
                    drawOval(Blue, Offset(x - 4 - 20 * q, top - 3 * q), Size(8 + 40 * q, 2 + 6 * q), a, Stroke(1.2f))
                }
            }
            for ((a, v, shift) in listOf(Triple(0.16f, 2.1, 2f), Triple(0.26f, -3.0, 0f))) drawPath(Path().apply {
                moveTo(30f, 274f)
                for (x in 30..270 step 4) lineTo(x.toFloat(), top - shift + amp * (sin(x * 0.058 + sec * v) + 0.6 * sin(x * 0.031 - sec * v * 0.7)).toFloat())
                lineTo(270f, 274f); close()
            }, Blue, a)
            if (work < 0.4f) repeat(3) { i ->
                val f = ((sec / 3.6 + i / 3.0) % 1).toFloat()
                sea.z.color = Dim.copy(alpha = (1 - work / 0.4f) * sin(PI * f).toFloat() * 0.8f).toArgb(); sea.z.textSize = 9 + 8 * f
                drawContext.canvas.nativeCanvas.drawText("z", 190 + 18 * f + 2 * sin(f * 9f), 78 - 22 * f, sea.z)
            }
        }
    }
}

@Composable
private fun Fan(on: Boolean) {
    val turn = if (on) {
        val t = rememberInfiniteTransition(label = "fan")
        t.animateFloat(0f, 360f, infiniteRepeatable(tween(750, easing = LinearEasing)), label = "a").value
    } else 0f
    val color = if (on) Blue else Dim
    Canvas(Modifier.size(26.dp)) {
        val r = size.minDimension / 2
        repeat(3) { k ->
            rotate(turn + k * 120f) {
                val p = Path().apply {
                    moveTo(center.x, center.y)
                    cubicTo(center.x - r * 0.55f, center.y - r * 0.45f, center.x - r * 0.35f, center.y - r * 1.05f, center.x + r * 0.2f, center.y - r)
                    cubicTo(center.x + r * 0.7f, center.y - r * 0.85f, center.x + r * 0.35f, center.y - r * 0.3f, center.x, center.y)
                }
                drawPath(p, color)
            }
        }
        drawCircle(Card, r * 0.2f)
        drawCircle(color, r * 0.12f)
    }
}

@Composable
private fun SwitchRow(icon: ImageVector, lit: Color, title: String, text: String, on: Boolean, enabled: Boolean, modifier: Modifier, set: (Boolean) -> Unit) {
    val tint by animateColorAsState(if (on) lit else Dim, label = "l")
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).toggleable(on, enabled, Role.Switch, set)
            .padding(horizontal = 22.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(30.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text(text, color = Dim, fontSize = 14.sp)
        }
        Switch(on, null, enabled = enabled)
    }
}

@Composable
fun Tile(label: String, value: String, modifier: Modifier = Modifier, icon: (@Composable () -> Unit)? = null) {
    Column(modifier.fillMaxHeight().background(Card, RoundedCornerShape(20.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        icon?.invoke()
        Text(label, color = Dim, fontSize = 14.sp)
        Text(value, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun Banner(icon: ImageVector, title: String, text: String, tint: Color) {
    Row(
        Modifier.fillMaxWidth().background(Card, RoundedCornerShape(18.dp)).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint)
        Column { Text(title, fontWeight = FontWeight.SemiBold); Text(text, color = Dim, fontSize = 14.sp) }
    }
}

@Composable
fun ConnectScreen(m: Model) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).imePadding().padding(28.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    ) {
        when (m.stage) {
            Stage.SEARCH -> {
                CircularProgressIndicator()
                Text("Looking for your cabinet", fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold)
                Text("This phone and the cabinet must be on the same home WiFi.", color = Dim)
            }
            Stage.NOT_FOUND -> {
                var pass by rememberSaveable { mutableStateOf("") }
                Text("Cabinet not found", fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold)
                Text("Already set up? Connect this phone to the same home WiFi.", color = Dim)
                Button({ m.search() }, Modifier.fillMaxWidth().height(54.dp), enabled = !m.setupBusy) { Text("Search again", fontSize = 16.sp) }
                Spacer(Modifier.height(12.dp))
                Text("First time", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text("Stand near the cabinet and enter the setup password shown on its screen.", color = Dim)
                OutlinedTextField(
                    pass, { pass = it.filter(Char::isDigit).take(8) }, Modifier.fillMaxWidth(), singleLine = true, enabled = !m.setupBusy,
                    isError = m.setupError != null, label = { Text("Setup password") }, supportingText = m.setupError?.let { { Text(it) } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedButton({ m.joinSetup(pass) }, Modifier.fillMaxWidth().height(54.dp), enabled = pass.length == 8 && !m.setupBusy) {
                    Text(if (m.setupBusy) "Joining" else "Set up the cabinet", fontSize = 16.sp)
                }
            }
            Stage.SETUP -> {
                var name by rememberSaveable { mutableStateOf("") }
                var pass by rememberSaveable { mutableStateOf("") }
                var show by rememberSaveable { mutableStateOf(false) }
                Text("Choose your home WiFi", fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold)
                Text("Only 2.4 GHz networks are listed.", color = Dim)
                if (m.networks.isEmpty() && m.setupError == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                Column {
                    m.networks.forEach { n ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(enabled = !m.setupBusy, role = Role.RadioButton) { name = n }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) { RadioButton(name == n, null, Modifier.padding(10.dp)); Text(n, fontSize = 17.sp) }
                    }
                }
                OutlinedTextField(
                    pass, { pass = it.take(63) }, Modifier.fillMaxWidth(), singleLine = true, enabled = !m.setupBusy, label = { Text("WiFi password") },
                    isError = m.setupError != null, supportingText = m.setupError?.let { { Text(it) } },
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = { TextButton({ show = !show }) { Text(if (show) "Hide" else "Show") } },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                Button({ m.sendWifi(name, pass) }, Modifier.fillMaxWidth().height(54.dp), enabled = name.isNotEmpty() && !m.setupBusy) {
                    Text(if (m.setupBusy) "Connecting" else "Connect", fontSize = 16.sp)
                }
                Row {
                    TextButton({ m.rescan() }, enabled = !m.setupBusy) { Text("Scan again") }
                    TextButton({ m.cancelSetup() }, enabled = !m.setupBusy) { Text("Cancel") }
                }
            }
            else -> {
                var code by rememberSaveable { mutableStateOf("") }
                Text("Enter the code", fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                Text("The cabinet screen shows six digits for two minutes.", color = Dim)
                OutlinedTextField(
                    code, { v -> code = v.filter(Char::isDigit).take(6); if (code.length == 6) m.pair(code) },
                    Modifier.fillMaxWidth(), singleLine = true, isError = m.pairError != null, label = { Text("Pairing code") },
                    supportingText = m.pairError?.let { { Text(it) } },
                    textStyle = TextStyle(fontSize = 30.sp, letterSpacing = 8.sp, textAlign = TextAlign.Center, color = Ink),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                Button({ m.pair(code) }, Modifier.fillMaxWidth().height(54.dp), enabled = code.length == 6) { Text("Pair", fontSize = 16.sp) }
                TextButton({ code = ""; m.startPairing() }) { Text("Show a new code") }
            }
        }
    }
}
