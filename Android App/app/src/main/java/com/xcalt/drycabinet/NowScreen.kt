package com.xcalt.drycabinet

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lightbulb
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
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
        Gauge(s, fade)
        Row(fade.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Tile("Temperature", s.temp?.let { "%.1f °C".format(it) } ?: "No reading", Modifier.weight(1f)) {
                Icon(Icons.Rounded.Thermostat, null, tint = Dim, modifier = Modifier.size(26.dp))
            }
            Tile("Fan", if (s.fan) "Running" else "Off", Modifier.weight(1f)) { Fan(s.fan) }
        }
        LightButton(m, s, fade)
        val c = m.config
        if (c != null && s.fw >= 105) Row(
            fade.fillMaxWidth().background(Card, RoundedCornerShape(20.dp)).padding(horizontal = 22.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Cabinet screen", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(if (s.isNight) "Night hours. Back on at ${hour(c.nightTo)}." else if (c.dark) "Off. Humidity control keeps running." else "On", color = Dim, fontSize = 14.sp)
            }
            Switch(!c.dark && !s.isNight, { m.save(c.copy(dark = !it)) }, enabled = !m.offline && !s.isNight)
        }
    }
}

@Composable
private fun Gauge(s: State, modifier: Modifier) {
    val rh by animateFloatAsState(s.rh ?: 30f, tween(900), label = "rh")
    val color by animateColorAsState(when { s.rh == null -> Dim; s.high || s.low -> Amber; s.drying -> Blue; else -> Green }, label = "c")
    Box(modifier.fillMaxWidth().widthIn(max = 380.dp).aspectRatio(1.12f), Alignment.Center) {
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
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Humidity", color = Dim, fontSize = 16.sp)
            if (s.rh == null) Text("No reading", fontSize = 34.sp, fontWeight = FontWeight.SemiBold)
            else Row {
                Text("%.1f".format(rh), Modifier.alignByBaseline(), fontSize = 72.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum"))
                Text(" %", Modifier.alignByBaseline(), fontSize = 26.sp, color = Dim)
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

@Composable
private fun Fan(on: Boolean) {
    val turn = if (on) {
        val t = rememberInfiniteTransition(label = "fan")
        t.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "a").value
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
private fun LightButton(m: Model, s: State, modifier: Modifier) {
    val back by animateColorAsState(if (s.light) Color(0xFFFFD66B) else Card, label = "l")
    val ink = if (s.light) Color(0xFF3A2A00) else Ink
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(back)
            .clickable(enabled = !m.lightBusy && !m.offline, role = Role.Switch, onClickLabel = if (s.light) "Turn light off" else "Turn light on") { m.light(!s.light) }
            .padding(horizontal = 22.dp, vertical = 22.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Icon(Icons.Rounded.Lightbulb, null, tint = if (s.light) ink else Dim, modifier = Modifier.size(34.dp))
        Column(Modifier.weight(1f)) {
            Text("Light", color = ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
            Text(
                when {
                    !s.light -> "Tap to turn on"
                    s.lightLeft > 0 -> "Turns off in %d:%02d".format(s.lightLeft / 60, s.lightLeft % 60)
                    else -> "Tap to turn off"
                }, color = if (s.light) ink else Dim, fontSize = 15.sp,
            )
        }
        Text(if (s.light) "On" else "Off", color = ink, fontSize = 20.sp, fontWeight = FontWeight.Medium)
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
