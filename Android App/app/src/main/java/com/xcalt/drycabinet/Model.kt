package com.xcalt.drycabinet

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

enum class Stage { SEARCH, NOT_FOUND, SETUP, PAIR, READY }

sealed interface Update {
    data class Sending(val part: Float) : Update
    data object Restarting : Update
    data class Done(val ok: Boolean, val text: String) : Update
}

class Model(app: Application) : AndroidViewModel(app) {
    private val cab = Cabinet(app)
    var stage by mutableStateOf(if (cab.paired) Stage.READY else Stage.SEARCH); private set
    var state by mutableStateOf<State?>(null); private set
    var config by mutableStateOf<Config?>(null); private set
    var history by mutableStateOf<List<Rec>?>(null); private set
    var offline by mutableStateOf(false); private set
    var message by mutableStateOf<String?>(null)
    var pairError by mutableStateOf<String?>(null); private set
    var update by mutableStateOf<Update?>(null)
    var lightBusy by mutableStateOf(false); private set
    var bundled by mutableStateOf<Firmware?>(null); private set
    var historyAt = 0L; private set
    private var configAt = 0L
    private var editAt = 0L
    private var searchJob: Job? = null
    private var saveJob: Job? = null

    init {
        viewModelScope.launch(Dispatchers.IO) {
            val fw = runCatching { app.assets.open("firmware.bin").use { it.readBytes() } }.getOrNull()?.let(Firmware::parse)
            withContext(Dispatchers.Main) { bundled = fw }
        }
        if (stage == Stage.SEARCH) search()
    }

    fun search() {
        if (searchJob?.isActive == true) return
        stage = Stage.SEARCH
        searchJob = viewModelScope.launch {
            if (cab.find()) startPairing() else stage = Stage.NOT_FOUND
        }
    }

    var networks by mutableStateOf<List<String>>(emptyList()); private set
    var setupError by mutableStateOf<String?>(null); private set
    var setupBusy by mutableStateOf(false); private set

    fun joinSetup(password: String) = viewModelScope.launch {
        setupError = null; setupBusy = true
        if (cab.joinSetup(password)) { networks = emptyList(); stage = Stage.SETUP; loadNetworks() }
        else setupError = "Could not join. Check the password on the cabinet screen and stay close to the cabinet."
        setupBusy = false
    }

    private suspend fun loadNetworks() {
        repeat(12) {
            val s = try { cab.setupInfo() } catch (e: IOException) { null }
            if (s != null && !s.scanning) { networks = s.list; if (s.list.isNotEmpty()) return }
            delay(1000)
        }
        setupError = "No networks found. Scan again."
    }
    fun rescan() = viewModelScope.launch {
        setupError = null; setupBusy = true
        try { cab.setupScan(); delay(3000); loadNetworks() } catch (e: IOException) { setupError = "The cabinet did not answer." }
        setupBusy = false
    }
    fun cancelSetup() { cab.leaveSetup(); setupError = null; stage = Stage.NOT_FOUND }

    fun sendWifi(name: String, password: String) = viewModelScope.launch {
        setupError = null; setupBusy = true
        try { cab.setupSend(name, password) } catch (e: IOException) {
            setupError = "The cabinet did not answer. Try again."; setupBusy = false
            return@launch
        }
        var silent = 0
        for (i in 0 until 20) {
            delay(1000)
            val s = try { cab.setupInfo().also { silent = 0 } } catch (e: IOException) { silent++; null }
            if (s?.failed == true) { setupError = "The cabinet could not join $name. Check the password."; setupBusy = false; return@launch }
            if (s?.joined == true || silent >= 3) break
        }
        cab.leaveSetup()
        stage = Stage.SEARCH
        setupBusy = false
        repeat(4) { delay(4000); if (cab.find()) { startPairing(); return@launch } }
        stage = Stage.NOT_FOUND
    }

    fun startPairing() {
        pairError = null
        stage = Stage.PAIR
        viewModelScope.launch {
            try { cab.pairStart() } catch (e: Refused) {
                pairError = if (e.reason == "wait") "Too many wrong codes. Wait 30 seconds, then ask for a new code." else "Could not get a code."
            } catch (e: IOException) { pairError = "Lost the connection to the cabinet." }
        }
    }

    fun pair(code: String) = viewModelScope.launch {
        try {
            cab.pairFinish(code)
            state = null; config = null; history = null; historyAt = 0
            stage = Stage.READY
        } catch (e: Refused) {
            pairError = if (e.reason == "code") "That code is not right." else "The code has expired. Ask for a new one."
        } catch (e: IOException) { pairError = "Lost the connection to the cabinet." }
    }

    /** Runs while the app is on screen. */
    suspend fun poll() {
        var fails = 0
        if (stage == Stage.READY && update == null) cab.locate()     // home or away, decided each time the app opens
        while (true) {
            if (stage == Stage.READY && (update == null || update is Update.Done)) {
                try {
                    state = cab.state()
                    offline = false; fails = 0
                    // Another phone may have changed a setting, so read them again when nobody is editing here.
                    val t = System.currentTimeMillis()
                    if (config == null || (t - configAt > 10_000 && t - editAt > 5_000)) {
                        val c = cab.config()
                        if (config == null || System.currentTimeMillis() - editAt > 5_000) { config = c; configAt = t }
                    }
                    if (System.currentTimeMillis() - historyAt > 5 * 60_000) loadHistory()
                } catch (e: CancellationException) { throw e
                } catch (e: NotPaired) { startPairing()
                } catch (e: IOException) {
                    if (++fails >= 2) offline = true
                    if (fails % 5 == 2) cab.find()          // the router may have given it a new address
                }
            }
            delay(2000)
        }
    }

    private suspend fun loadHistory() {
        history = cab.history(System.currentTimeMillis() / 1000 - 30L * 86400)
        historyAt = System.currentTimeMillis()
    }

    fun light(on: Boolean) = viewModelScope.launch {
        lightBusy = true
        try { state = cab.light(on) } catch (e: IOException) { message = "The cabinet did not answer. Try again." }
        lightBusy = false
    }

    // ---- relay test ----
    var testStep by mutableStateOf<Int?>(null); private set
    private var testJob: Job? = null

    private suspend fun send(k: Int, on: Boolean) = try { state = cab.test(k, on); true } catch (e: IOException) {
        message = "The cabinet did not answer. Try again."; false
    }
    fun test(k: Int, on: Boolean) { testJob?.cancel(); testStep = null; testJob = viewModelScope.launch { send(k, on) } }
    fun stopTest() { testJob?.cancel(); testStep = null; testJob = viewModelScope.launch { send(0, false) } }
    fun testAll() {
        testJob?.cancel()
        testJob = viewModelScope.launch {
            for (k in listOf(1, 3, 4)) if (!send(k, false)) return@launch
            delay(1500)
            for (k in listOf(1, 3, 4)) {
                testStep = k
                if (!send(k, true)) break
                delay(4000)
                if (!send(k, false)) break
                delay(1500)
            }
            testStep = null
            send(0, false)
        }
    }

    fun edit(c: Config) { config = c; editAt = System.currentTimeMillis() }
    fun save(c: Config) {
        edit(c)
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(250)
            try { config = cab.save(c) } catch (e: IOException) {
                message = "Not saved. The cabinet did not answer."
                config = runCatching { cab.config() }.getOrNull()
            }
        }
    }

    fun changeWifi() = viewModelScope.launch {
        try { cab.forgetWifi(); message = "Follow the steps on the cabinet screen." } catch (e: IOException) { message = "The cabinet did not answer." }
    }
    fun forget() { cab.forget(); state = null; config = null; history = null; search() }

    fun pick(uri: Uri, ready: (Firmware) -> Unit) = viewModelScope.launch {
        val fw = withContext(Dispatchers.IO) {
            runCatching { getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readNBytesCompat(0x140001) } }
                .getOrNull()?.let(Firmware::parse)
        }
        if (fw == null) message = "This file is not Dry Cabinet firmware." else ready(fw)
    }

    fun install(fw: Firmware) = viewModelScope.launch {
        val old = state?.fw
        update = Update.Sending(0f)
        try {
            cab.update(fw) { p -> viewModelScope.launch { if (update is Update.Sending) update = Update.Sending(p) } }
        } catch (e: IOException) {
            update = Update.Done(false, if (e is Refused) "The cabinet refused the file: ${e.reason}." else "The connection dropped. The cabinet keeps its current version.")
            return@launch
        }
        update = Update.Restarting
        delay(5000)                                          // the old version still answers for a moment
        // The cabinet confirms a new version only after it has run well for 30 seconds.
        val end = System.currentTimeMillis() + 120_000
        while (System.currentTimeMillis() < end) {
            delay(2500)
            val s = runCatching { cab.state() }.getOrNull() ?: continue
            state = s
            if (s.up < 40) continue
            update = if (s.fw == fw.code) Update.Done(true, "Now running version ${s.fwName}.")
            else Update.Done(false, "Version ${fw.name} did not start properly. The cabinet returned to ${s.fwName}.")
            if (s.fw == old || s.fw == fw.code) config = runCatching { cab.config() }.getOrNull() ?: config
            return@launch
        }
        update = Update.Done(false, "The cabinet has not come back yet. If the new version cannot join the WiFi, the old one returns within 5 minutes.")
    }
}

private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val b = ByteArray(16384)
    while (out.size() < max) { val n = read(b); if (n < 0) break; out.write(b, 0, n) }
    return out.toByteArray()
}
