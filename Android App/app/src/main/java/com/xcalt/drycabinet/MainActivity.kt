package com.xcalt.drycabinet

import android.graphics.Color as AColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ShowChart
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle

val Bg = Color(0xFF0A121C)
val Card = Color(0xFF13202F)
val Line = Color(0xFF24364A)
val Ink = Color(0xFFEAF2FB)
val Dim = Color(0xFF9DB1C6)
val Blue = Color(0xFF4DA3FF)
val Green = Color(0xFF45C48B)
val Amber = Color(0xFFF2B84B)
val Red = Color(0xFFFF7A70)

private val scheme = darkColorScheme(
    primary = Blue, onPrimary = Color(0xFF04182D), primaryContainer = Color(0xFF1B3B5E), onPrimaryContainer = Ink,
    secondaryContainer = Color(0xFF1B3B5E), onSecondaryContainer = Ink,
    background = Bg, onBackground = Ink, surface = Bg, onSurface = Ink, onSurfaceVariant = Dim,
    surfaceVariant = Card, surfaceContainer = Color(0xFF0F1A27), surfaceContainerHigh = Card, surfaceContainerHighest = Line,
    outline = Color(0xFF5B7188), outlineVariant = Line, error = Red,
)

class MainActivity : ComponentActivity() {
    private val model: Model by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(SystemBarStyle.dark(AColor.TRANSPARENT), SystemBarStyle.dark(AColor.TRANSPARENT))
        setContent { MaterialTheme(colorScheme = scheme) { App(model) } }
    }
}

@Composable
private fun App(m: Model) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val snack = remember { SnackbarHostState() }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { m.poll() } }
    LaunchedEffect(m.message) { m.message?.let { snack.showSnackbar(it); m.message = null } }
    val ready = m.stage == Stage.READY
    Scaffold(
        containerColor = Bg,
        snackbarHost = { SnackbarHost(snack) },
        bottomBar = {
            if (ready) NavigationBar {
                listOf("Now" to Icons.Rounded.WaterDrop, "History" to Icons.AutoMirrored.Rounded.ShowChart, "Test" to Icons.Rounded.Checklist, "Settings" to Icons.Rounded.Tune)
                    .forEachIndexed { i, (name, icon) ->
                        NavigationBarItem(selected = tab == i, onClick = { tab = i }, icon = { Icon(icon, null) }, label = { Text(name) })
                    }
            }
        },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            if (!ready) ConnectScreen(m)
            else when (tab) {
                0 -> NowScreen(m)
                1 -> HistoryScreen(m)
                2 -> TestScreen(m)
                else -> SettingsScreen(m)
            }
        }
    }
    UpdateDialog(m)
}
