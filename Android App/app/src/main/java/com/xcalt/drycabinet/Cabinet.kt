package com.xcalt.drycabinet

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiNetworkSpecifier
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.URL
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

class NotPaired : IOException()
class Refused(val reason: String) : IOException(reason)

data class State(
    val rh: Float?, val temp: Float?, val drying: Boolean, val fan: Boolean, val light: Boolean, val lightLeft: Int,
    val low: Boolean, val high: Boolean, val lost: Boolean, val stop: Float, val start: Float,
    val up: Long, val rssi: Int, val fw: Int, val fwName: String,
    val k1: Boolean, val k3: Boolean, val k4: Boolean, val testLeft: Int, val isNight: Boolean,
    val dryRun: Long, val fanRun: Long,                // hour meter in seconds, -1 on firmware before 1.0.25
) {
    constructor(j: JSONObject) : this(
        if (j.isNull("rh")) null else j.getDouble("rh").toFloat(),
        if (j.isNull("temp")) null else j.getDouble("temp").toFloat(),
        j.getBoolean("drying"), j.getBoolean("fan"), j.getBoolean("light"), j.getInt("lightLeft"),
        j.getBoolean("low"), j.getBoolean("high"), j.getBoolean("lost"),
        j.getDouble("stop").toFloat(), j.getDouble("start").toFloat(),
        j.getLong("up"), j.getInt("rssi"), j.getInt("fw"), j.getString("fwName"),
        j.optBoolean("k1"), j.optBoolean("k3"), j.optBoolean("k4"), j.optInt("testLeft"), j.optBoolean("isNight"),
        j.optLong("dryRun", -1), j.optLong("fanRun", -1),
    )
}

data class Config(
    val stop: Float, val start: Float, val autoLight: Boolean, val lightRh: Float, val lightMin: Int,
    val alertLow: Float, val alertHigh: Float, val bright: Int, val autoDim: Boolean, val pages: Int, val dark: Boolean,
    val night: Boolean, val nightFrom: Int, val nightTo: Int,
) {
    constructor(j: JSONObject) : this(
        j.getDouble("stop").toFloat(), j.getDouble("start").toFloat(), j.getBoolean("autoLight"),
        j.getDouble("lightRh").toFloat(), j.getInt("lightMin"), j.getDouble("alertLow").toFloat(),
        j.getDouble("alertHigh").toFloat(), j.getInt("bright"), j.getBoolean("autoDim"), j.getInt("pages"), j.optBoolean("dark"),
        j.optBoolean("night"), j.optInt("nightFrom", 1), j.optInt("nightTo", 5),
    )
    fun form() = mapOf(
        "stop" to "$stop", "start" to "$start", "autoLight" to if (autoLight) "1" else "0", "lightRh" to "$lightRh",
        "lightMin" to "$lightMin", "alertLow" to "$alertLow", "alertHigh" to "$alertHigh", "bright" to "$bright",
        "autoDim" to if (autoDim) "1" else "0", "pages" to "$pages",
        "dark" to if (dark) "1" else "0",
        "night" to if (night) "1" else "0", "nightFrom" to "$nightFrom", "nightTo" to "$nightTo",
    )
}

const val SETUP_NAME = "DryCabinet-Setup"
private const val SETUP_HOST = "192.168.4.1"

data class Setup(val scanning: Boolean, val joined: Boolean, val failed: Boolean, val list: List<String>) {
    constructor(j: JSONObject) : this(j.getBoolean("scanning"), j.getBoolean("joined"), j.getBoolean("failed"),
        j.getJSONArray("list").let { a -> List(a.length()) { a.getString(it) } })
}

/** One 12-minute average stored on the cabinet. */
data class Rec(val t: Long, val rh: Float, val temp: Float, val run: Int)

data class Firmware(val bytes: ByteArray, val code: Int, val name: String) {
    companion object {
        private const val MARK = "DRYCABINET-FW1|"
        private const val MAX = 0x140000
        /** Null when the file is not firmware made for this cabinet. */
        fun parse(b: ByteArray): Firmware? {
            if (b.size !in 100_000..MAX || b[0] != 0xE9.toByte()) return null
            val text = String(b, Charsets.ISO_8859_1)
            val at = text.indexOf(MARK)
            if (at < 0) return null
            val parts = text.substring(at + MARK.length, minOf(text.length, at + MARK.length + 40)).split('|')
            if (parts.size < 3) return null
            return Firmware(b, parts[0].toIntOrNull() ?: return null, parts[1])
        }
    }
}

class Cabinet(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("cabinet", Context.MODE_PRIVATE)
    var host: String? = prefs.getString("host", null)
        private set
    private var id: String? = prefs.getString("id", null)
    private var key: String? = prefs.getString("key", null)
    val paired get() = host != null && key != null

    // Address through ZeroTier, set at build time (cabinet.away in local.properties). Empty = home network only.
    private val awayHost = ctx.getString(R.string.away_address)
    private var away = false

    // ---- first setup: the phone joins DryCabinet-Setup only for this app, then goes back by itself ----
    private var setupNet: Network? = null
    private var setupCall: ConnectivityManager.NetworkCallback? = null

    suspend fun joinSetup(password: String): Boolean {
        leaveSetup()
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val got = CompletableDeferred<Network?>()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(n: Network) { got.complete(n) }
            override fun onUnavailable() { got.complete(null) }
            override fun onLost(n: Network) { if (setupNet == n) setupNet = null }
        }
        val spec = WifiNetworkSpecifier.Builder().setSsid(SETUP_NAME).setWpa2Passphrase(password).build()
        setupCall = cb
        cm.requestNetwork(
            NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(spec).build(), cb, 60_000,
        )
        setupNet = got.await()
        if (setupNet == null) leaveSetup()
        return setupNet != null
    }
    fun leaveSetup() {
        setupCall?.let { cb -> runCatching { ctx.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } }
        setupCall = null; setupNet = null
    }
    suspend fun setupInfo() = Setup(call("/api/setup", at = SETUP_HOST).json())
    suspend fun setupScan() { call("/api/setup", mapOf("scan" to "1"), SETUP_HOST) }
    suspend fun setupSend(name: String, password: String) { call("/api/setup", mapOf("ssid" to name, "pass" to password), SETUP_HOST) }

    private fun wifi(): Network? {
        setupNet?.let { return it }
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return cm.allNetworks.firstOrNull {
            val c = cm.getNetworkCapabilities(it)
            c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }
    }
    val onWifi get() = wifi() != null

    private val target get() = if (away) awayHost else host

    private fun open(host: String, path: String, timeout: Int): HttpURLConnection {
        val url = URL("http://$host$path")
        val c = ((if (host == awayHost) null else wifi())?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        c.connectTimeout = timeout
        c.readTimeout = maxOf(timeout, 4000)
        c.useCaches = false
        c.setRequestProperty("Connection", "close")
        key?.let { c.setRequestProperty("X-Key", it) }
        return c
    }

    private fun finish(c: HttpURLConnection): ByteArray {
        val code = c.responseCode
        if (code == 200) return c.inputStream.use { it.readBytes() }
        val body = c.errorStream?.use { it.readBytes().decodeToString() }.orEmpty()
        val reason = runCatching { JSONObject(body).getString("error") }.getOrDefault("error $code")
        if (code == 401) throw NotPaired()
        throw Refused(reason)
    }

    private suspend fun call(path: String, form: Map<String, String>? = null, at: String? = null, timeout: Int = 4000): ByteArray =
        withContext(Dispatchers.IO) {
            val c = open(at ?: target ?: throw IOException("no host"), path, timeout)
            try {
                if (form != null) {
                    val body = form.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }.ifEmpty { "x=1" }.toByteArray()
                    c.requestMethod = "POST"
                    c.doOutput = true
                    c.setFixedLengthStreamingMode(body.size)
                    c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                    c.outputStream.use { it.write(body) }
                }
                finish(c)
            } finally { c.disconnect() }
        }
    private fun ByteArray.json() = JSONObject(decodeToString())

    suspend fun state() = State(call("/api/state").json())
    suspend fun config() = Config(call("/api/settings").json())
    suspend fun save(c: Config) = Config(call("/api/settings", c.form()).json())
    suspend fun light(on: Boolean) = State(call("/api/light", mapOf("on" to if (on) "1" else "0")).json())
    /** Relay 1, 3 or 4; 0 returns everything to automatic. */
    suspend fun test(k: Int, on: Boolean) = State(call("/api/test", mapOf("k" to "$k", "on" to if (on) "1" else "0")).json())
    suspend fun forgetWifi() { call("/api/wifi/forget", emptyMap()) }
    suspend fun history(from: Long): List<Rec> {
        val b = ByteBuffer.wrap(call("/api/history?from=$from", timeout = 10000)).order(ByteOrder.LITTLE_ENDIAN)
        return buildList {
            while (b.remaining() >= 12) {
                val r = Rec(b.int.toLong() and 0xFFFFFFFFL, b.short / 10f, b.short / 10f, b.get().toInt() and 0xFF)
                repeat(3) { b.get() }
                add(r)
            }
        }.sortedBy { it.t }
    }

    suspend fun pairStart() { call("/api/pair/start", emptyMap()) }
    suspend fun pairFinish(code: String) {
        key = call("/api/pair/finish", mapOf("code" to code)).json().getString("key")
        prefs.edit().putString("key", key).apply()
    }
    fun forget() {
        host = null; id = null; key = null; away = false
        prefs.edit().clear().apply()
    }

    private suspend fun hello(at: String, timeout: Int): Boolean {
        val j = runCatching { call("/api/hello", at = at, timeout = timeout).json() }.getOrNull() ?: return false
        if (j.optString("app") != "drycabinet") return false
        val found = j.getString("id")
        if (id != null && id != found) return false          // someone else's cabinet
        id = found; away = at == awayHost
        if (!away || host == null) host = at
        prefs.edit().putString("id", id).putString("host", host).apply()
        return true
    }

    /** Home address when the phone is on WiFi, otherwise the ZeroTier one. */
    suspend fun locate(): Boolean {
        if (onWifi) host?.let { if (it != awayHost && hello(it, 1500)) return true }
        return awayHost.isNotEmpty() && hello(awayHost, 6000)
    }

    /** The known addresses, then the network's own directory (mDNS), then every address of the home network. */
    suspend fun find(): Boolean {
        if (locate()) return true
        if (!onWifi) return false
        mdns()?.let { if (hello(it, 2500)) return true }
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val own = wifi()?.let { cm.getLinkProperties(it) }?.linkAddresses?.map { it.address }?.filterIsInstance<Inet4Address>()?.firstOrNull()
            ?.hostAddress ?: return false
        val base = own.substringBeforeLast('.') + "."
        return coroutineScope {
            (1..254).map { "$base$it" }.filter { it != own }.chunked(8).map { group ->
                async { group.any { hello(it, 700) } }
            }.awaitAll().any { it }
        }
    }

    private suspend fun mdns(): String? {
        val nsd = ctx.getSystemService(NsdManager::class.java)
        val got = CompletableDeferred<String>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(s: NsdServiceInfo) {
                @Suppress("DEPRECATION")
                nsd.resolveService(s, object : NsdManager.ResolveListener {
                    override fun onServiceResolved(r: NsdServiceInfo) { (r.host as? Inet4Address)?.hostAddress?.let { got.complete(it) } }
                    override fun onResolveFailed(r: NsdServiceInfo, e: Int) {}
                })
            }
            override fun onServiceLost(s: NsdServiceInfo) {}
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) {}
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
        }
        return try {
            nsd.discoverServices("_drycabinet._tcp", NsdManager.PROTOCOL_DNS_SD, listener)
            withTimeoutOrNull(4000) { got.await() }
        } catch (_: IllegalArgumentException) { null } finally { runCatching { nsd.stopServiceDiscovery(listener) } }
    }

    suspend fun update(fw: Firmware, progress: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val c = open(target ?: throw IOException("no host"), "/api/update", 5000)
        try {
            c.readTimeout = 30000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setFixedLengthStreamingMode(fw.bytes.size)
            c.setRequestProperty("Content-Type", "application/octet-stream")
            c.setRequestProperty("X-Name", fw.name)
            c.setRequestProperty("X-Size", "${fw.bytes.size}")
            c.setRequestProperty("X-MD5", MessageDigest.getInstance("MD5").digest(fw.bytes).joinToString("") { "%02x".format(it) })
            c.outputStream.use { out ->
                var at = 0
                while (at < fw.bytes.size) {
                    val n = minOf(4096, fw.bytes.size - at)
                    out.write(fw.bytes, at, n)
                    at += n
                    progress(at.toFloat() / fw.bytes.size)
                }
            }
            finish(c)
        } finally { c.disconnect() }
    }
}
