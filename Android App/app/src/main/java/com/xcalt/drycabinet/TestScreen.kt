package com.xcalt.drycabinet

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun TestScreen(m: Model) {
    val s = m.state
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Relay test", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        if (s == null || m.offline) { Text("The cabinet is not connected.", color = Dim); return@Column }
        if (s.fw < 103) {
            Text("Update the cabinet first", fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text("Open Settings, then Firmware. Relay tests need version 1.0.3.", color = Dim)
            return@Column
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Lamp("K1", "Fan", s.k1, m.testStep == 1, Modifier.weight(1f))
            Lamp("K2", "Not used", null, false, Modifier.weight(1f))
            Lamp("K3", "Light", s.k3, m.testStep == 3, Modifier.weight(1f))
            Lamp("K4", "Dry", s.k4, m.testStep == 4, Modifier.weight(1f))
        }
        Text("Shows the command sent to each relay. Listen for the click to confirm it.", color = Dim, fontSize = 14.sp)

        Item("Fan", "K1 on = fan runs", s.k1) { m.test(1, it) }
        Item("Light", "K3 on = light on", s.k3) { m.test(3, it) }
        // K4 works the other way round: the relay pulls in to stop the drying.
        Item("Dehumidifier", "K4 off = runs, K4 on = stops", !s.k4) { m.test(4, !it) }

        Button({ m.testAll() }, Modifier.fillMaxWidth().height(54.dp), enabled = m.testStep == null) {
            Text(if (m.testStep == null) "Test all, one by one" else "Testing K${m.testStep}", fontSize = 16.sp)
        }
        OutlinedButton({ m.stopTest() }, Modifier.fillMaxWidth().height(54.dp), enabled = s.testLeft > 0) { Text("Back to automatic", fontSize = 16.sp) }
        Text(
            if (s.testLeft > 0) "Test mode. Returns to automatic in %d:%02d.".format(s.testLeft / 60, s.testLeft % 60) else "Automatic. Humidity controls the relays.",
            color = if (s.testLeft > 0) Amber else Dim, fontSize = 15.sp,
        )
    }
}

@Composable
private fun Lamp(name: String, use: String, on: Boolean?, active: Boolean, modifier: Modifier) {
    val color by animateColorAsState(if (on == true) Green else Line, label = "lamp")
    Column(
        modifier.background(Card, RoundedCornerShape(18.dp)).border(2.dp, if (active) Blue else Color.Transparent, RoundedCornerShape(18.dp)).padding(vertical = 14.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(22.dp).background(color, CircleShape))
        Text(name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text(when (on) { true -> "ON"; false -> "OFF"; null -> "-" }, color = if (on == true) Green else Dim, fontWeight = FontWeight.Medium)
        Text(use, color = Dim, fontSize = 13.sp, maxLines = 1)
    }
}

@Composable
private fun Item(title: String, note: String, on: Boolean, set: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(Card, RoundedCornerShape(20.dp)).padding(horizontal = 18.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) { Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold); Text(note, color = Dim, fontSize = 14.sp) }
        Text(if (on) "On" else "Off", color = Dim)
        Switch(on, set)
    }
}
