package com.xcalt.drycabinet

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(m: Model) {
    val c = m.config
    val s = m.state
    val ctx = LocalContext.current
    if (c == null || s == null || m.offline) {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Settings live on the cabinet", fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text("Connect this phone to your home WiFi, or turn on ZeroTier when you are away.", color = Dim)
            OutlinedButton({ m.forget() }) { Text("Search for the cabinet again") }
        }
        return
    }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var alerts by remember { mutableStateOf(Alerts.enabled(ctx) && Alerts.allowed(ctx)) }
    val permit = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) { Alerts.enable(ctx, true); alerts = true } else m.message = "Allow notifications for Dry Cabinet in Android settings."
    }
    fun install(fw: Firmware) {
        ask = Ask("Install version ${fw.name}?", "This takes about a minute. Keep the cabinet powered.", "Install") { m.install(fw) }
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) m.pick(uri, ::install) }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Group("Humidity") {
            Line2("Stop at ${c.stop.roundToInt()} %", "Start again at ${c.start.roundToInt()} %")
            RangeSlider(
                value = c.stop..c.start, valueRange = 35f..60f, steps = 24,
                onValueChange = { r ->
                    var a = r.start.roundToInt().toFloat(); var b = r.endInclusive.roundToInt().toFloat()
                    if (b - a < 3) { if (a != c.stop) a = b - 3 else b = a + 3 }
                    if (a >= 35 && b <= 60) m.edit(c.copy(stop = a, start = b))
                },
                onValueChangeFinished = { m.config?.let(m::save) },
            )
            Text("40 to 50 % suits cameras and lenses.", color = Dim, fontSize = 14.sp)
        }
        Group("Light") {
            Toggle("Turn on when the door opens", "On above ${c.lightRh.roundToInt()} %. Off at ${c.lightRh.roundToInt() - 1} % or after ${if (c.lightMin == 0) 5 else c.lightMin} minutes.", c.autoLight) { m.save(c.copy(autoLight = it)) }
            if (c.autoLight) Slide(c.lightRh, (c.start + 1)..80f, { m.edit(c.copy(lightRh = it)) }) { m.config?.let(m::save) }
            Text("Turn off after")
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(5, 10, 20, 30, 60, 0).forEach { v ->
                    FilterChip(c.lightMin == v, { m.save(c.copy(lightMin = v)) }, { Text(if (v == 0) "Never" else "$v min") })
                }
            }
            if (c.lightMin == 0) Text("A light turned on by the door still goes off after 5 minutes.", color = Dim, fontSize = 14.sp)
        }
        Group("Alerts") {
            Toggle("Notify this phone", "Checked about every 15 minutes at home, or away while ZeroTier is on.", alerts) { on ->
                when {
                    !on -> { Alerts.enable(ctx, false); alerts = false }
                    Alerts.allowed(ctx) -> { Alerts.enable(ctx, true); alerts = true }
                    Build.VERSION.SDK_INT >= 33 -> permit.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            Text("Too dry below ${c.alertLow.roundToInt()} %")
            Slide(c.alertLow, 20f..(c.stop - 2), { m.edit(c.copy(alertLow = it)) }) { m.config?.let(m::save) }
            Text("Too humid above ${c.alertHigh.roundToInt()} %")
            Slide(c.alertHigh, (c.start + 3)..85f, { m.edit(c.copy(alertHigh = it)) }) { m.config?.let(m::save) }
        }
        Group("Cabinet screen") {
            Text("Brightness ${c.bright} %")
            Slide(c.bright.toFloat(), 10f..100f, { m.edit(c.copy(bright = it.roundToInt())) }) { m.config?.let(m::save) }
            Toggle("Dim after 10 minutes", null, c.autoDim) { m.save(c.copy(autoDim = it)) }
            Toggle("Show clock and date", null, c.pages and 2 != 0) { m.save(c.copy(pages = c.pages xor 2)) }
        }
        if (s.fw >= 108) Group("Night") {
            Toggle("Quiet hours", "Screen off and no automatic light. The Light button still works.", c.night) { m.save(c.copy(night = it)) }
            if (c.night) {
                Hour("From", c.nightFrom) { m.save(c.copy(nightFrom = it)) }
                Hour("To", c.nightTo) { m.save(c.copy(nightTo = it)) }
                if (c.nightFrom == c.nightTo) Text("Choose two different hours.", color = Amber, fontSize = 14.sp)
            }
        }
        Group("Firmware") {
            val b = m.bundled
            val newer = b != null && b.code > s.fw
            Line2("Version ${s.fwName}", if (newer) "Version ${b!!.name} is ready to install" else "Up to date")
            if (newer) Button({ install(b!!) }, Modifier.fillMaxWidth()) { Text("Update to ${b!!.name}") }
            OutlinedButton({ file.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth()) { Text("Choose a .bin file") }
        }
        Group("Connection") {
            Text(when { s.rssi > -60 -> "Strong WiFi signal"; s.rssi > -72 -> "Good WiFi signal"; else -> "Weak WiFi signal" } + " (${s.rssi} dBm)", color = Dim)
            OutlinedButton({
                ask = Ask("Change the cabinet's WiFi?", "It forgets the current network and shows DryCabinet-Setup again. Your settings and history stay.", "Change WiFi") { m.changeWifi() }
            }, Modifier.fillMaxWidth()) { Text("Change WiFi") }
            OutlinedButton({ ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }, Modifier.fillMaxWidth()) { Text("Notification settings") }
            TextButton({
                ask = Ask("Unpair this phone?", "You will need a new code from the cabinet screen to use the app again.", "Unpair") { m.forget() }
            }, Modifier.fillMaxWidth()) { Text("Unpair this phone", color = Red) }
        }
    }
    ask?.let { a ->
        AlertDialog({ ask = null }, title = { Text(a.title) }, text = { Text(a.text) },
            confirmButton = { TextButton({ ask = null; a.run() }) { Text(a.button) } },
            dismissButton = { TextButton({ ask = null }) { Text("Cancel") } })
    }
}

private class Ask(val title: String, val text: String, val button: String, val run: () -> Unit)

@Composable
private fun Group(title: String, body: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().background(Card, RoundedCornerShape(20.dp)).padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        body()
    }
}

@Composable
private fun Line2(a: String, b: String) {
    Column { Text(a, fontSize = 17.sp); Text(b, color = Dim, fontSize = 15.sp) }
}

@Composable
private fun Toggle(title: String, note: String?, on: Boolean, set: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title)
            if (note != null) Text(note, color = Dim, fontSize = 14.sp)
        }
        Switch(on, set)
    }
}

fun hour(h: Int) = "${if (h % 12 == 0) 12 else h % 12} ${if (h < 12) "AM" else "PM"}"

@Composable
private fun Hour(name: String, h: Int, set: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.weight(1f))
        FilledTonalButton({ set((h + 23) % 24) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(48.dp)) { Text("-", fontSize = 20.sp) }
        Text(hour(h), Modifier.width(84.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        FilledTonalButton({ set((h + 1) % 24) }, contentPadding = PaddingValues(0.dp), modifier = Modifier.size(48.dp)) { Text("+", fontSize = 20.sp) }
    }
}

@Composable
private fun Slide(v: Float, range: ClosedFloatingPointRange<Float>, change: (Float) -> Unit, done: () -> Unit) {
    Slider(v.coerceIn(range), { change(it.roundToInt().toFloat()) }, valueRange = range, onValueChangeFinished = done)
}

@Composable
fun UpdateDialog(m: Model) {
    val u = m.update ?: return
    AlertDialog(
        onDismissRequest = { if (u is Update.Done) m.update = null },
        title = { Text(when (u) { is Update.Sending -> "Updating"; Update.Restarting -> "Restarting"; is Update.Done -> if (u.ok) "Update finished" else "Not updated" }) },
        text = {
            when (u) {
                is Update.Sending -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("${(u.part * 100).toInt()} %. Keep the app open and the cabinet powered.")
                    LinearProgressIndicator({ u.part }, Modifier.fillMaxWidth())
                }
                Update.Restarting -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Checking that the new version runs well. This takes about 40 seconds.")
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                is Update.Done -> Text(u.text)
            }
        },
        confirmButton = { if (u is Update.Done) TextButton({ m.update = null }) { Text("Done") } },
    )
}
