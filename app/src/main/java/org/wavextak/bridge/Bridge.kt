package org.wavextak.bridge

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Shared state between the service and the screen: a status line and a rolling log. */
object Bridge {
    private val log = ArrayDeque<String>()
    private val fmt = SimpleDateFormat("HH:mm:ss", Locale.US)
    private val main = Handler(Looper.getMainLooper())

    @Volatile var status = "Stopped"
        private set
    @Volatile var radio = ""
        private set
    var listener: (() -> Unit)? = null
    /** 0 = stopped, 1 = looking / connecting, 2 = talking to the radio */
    @Volatile var linkState = 0
    @Volatile var heard = 0
    @Volatile var sent = 0
    @Volatile var lastHeard = ""

    @Synchronized fun add(s: String) {
        log.addLast(fmt.format(Date()) + "  " + s)
        while (log.size > 300) log.removeFirst()
        changed()
    }

    fun setStatus(s: String, state: Int) { status = s; linkState = state; changed() }
    fun setRadio(s: String) { radio = s; changed() }

    @Synchronized fun clear() { log.clear(); changed() }

    // ---- firmware update over Bluetooth
    @Volatile var radioVer = ""
    @Volatile var otaImage: Ota.Image? = null
    @Volatile var otaFileName = ""
    /** idle, starting, running, done */
    @Volatile var otaState = "idle"
    @Volatile var otaMsg = ""
    @Volatile var otaBad = false
    @Volatile var otaProgress = 0f
    @Volatile var otaWaiting: Int? = null
    fun ota(msg: String, bad: Boolean = false) { otaMsg = msg; otaBad = bad; changed() }

    /** The screen is showing: no notification for new texts. */
    @Volatile var uiVisible = false

    // ---- the radio's latest status, for the Remote and Tune pages
    @Volatile var st: RadioStatus? = null
    fun setRadioStatus(s: RadioStatus?) {
        val old = st
        st = s
        val sampled = s != null && addLevel(s)
        if (s != old || sampled) changed()     // identical status lines don't redraw; a new graph point (2 a second) does
    }

    // The last minute of signal for the graph: one sample per half second, from the radio's own status lines.
    class Lvl(val v: Int, val open: Boolean, val tx: Boolean)
    private val levels = ArrayDeque<Lvl>()
    private var lastLvlAt = 0L
    @Volatile var levelVersion = 0
        private set
    private fun addLevel(s: RadioStatus): Boolean {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastLvlAt < 450) return false
        lastLvlAt = now
        synchronized(levels) { levels.addLast(Lvl(s.level, s.open, s.tx)); while (levels.size > 120) levels.removeFirst() }
        levelVersion++
        return true
    }
    fun levelList(): List<Lvl> = synchronized(levels) { levels.toList() }
    fun clearLevels() { synchronized(levels) { levels.clear() }; levelVersion++ }

    // ---- chat history for the Messages page
    class Msg(val out: Boolean, val text: String, val t: Long, @Volatile var state: String = "")
    private val msgs = ArrayList<Msg>()
    @Volatile var msgVersion = 0
        private set
    fun addMsg(m: Msg) { synchronized(msgs) { msgs += m; while (msgs.size > 200) msgs.removeAt(0) }; msgVersion++; changed() }
    /** K, X, OK or ERR for the text going out now. */
    fun markOut(state: String) {
        synchronized(msgs) { msgs.lastOrNull { it.out && (it.state == "sending" || it.state == "sent") }?.state = state }
        msgVersion++; changed()
    }
    fun msgList(): List<Msg> = synchronized(msgs) { msgs.toList() }
    fun clearMsgs() { synchronized(msgs) { msgs.clear() }; msgVersion++; changed() }

    // ---- the radio's channel list for the Channels page
    private val chans = ArrayList<Channel>()
    @Volatile var chLoading = false
    @Volatile var chVersion = 0
        private set
    fun chanStart() { synchronized(chans) { chans.clear() }; chLoading = true; chVersion++; changed() }
    fun chanAdd(c: Channel) { synchronized(chans) { if (chans.none { it.idx == c.idx }) chans += c }; chVersion++; changed() }
    fun chanDone() { chLoading = false; chVersion++; changed() }
    fun chanList(): List<Channel> = synchronized(chans) { chans.sortedBy { it.idx } }

    @Synchronized fun text(): String = log.reversed().joinToString("\n")

    // At most one screen update every 150 ms, however many lines arrive (status comes several times a second).
    private val pending = java.util.concurrent.atomic.AtomicBoolean(false)
    private fun changed() {
        if (pending.compareAndSet(false, true)) main.postDelayed({ pending.set(false); listener?.invoke() }, 150)
    }
}

class Prefs(ctx: Context) {
    private val p = ctx.getSharedPreferences("bridge", Context.MODE_PRIVATE)

    var callsign: String
        get() = p.getString("callsign", "") ?: ""
        set(v) = p.edit().putString("callsign", v).apply()
    var radioName: String
        get() = p.getString("radioName", "walkie-talkie") ?: "walkie-talkie"
        set(v) = p.edit().putString("radioName", v).apply()
    /** Minutes between automatic position texts; 0 = off. */
    var beaconMin: Int
        get() = p.getInt("beaconMin", 5)
        set(v) = p.edit().putInt("beaconMin", v).apply()
    /** Also multicast RF users to the whole mesh, not just this phone's ATAK. */
    var meshShare: Boolean
        get() = p.getBoolean("meshShare", false)
        set(v) = p.edit().putBoolean("meshShare", v).apply()
    var cotHost: String
        get() = p.getString("cotHost", "127.0.0.1") ?: "127.0.0.1"
        set(v) = p.edit().putString("cotHost", v).apply()
    var cotPort: Int
        get() = p.getInt("cotPort", 4242)
        set(v) = p.edit().putInt("cotPort", v).apply()

    /** Length and CRC32 of the firmware an update started with; the radio's updater only finishes with that file. */
    var otaLen: Int
        get() = p.getInt("otaLen", 0)
        set(v) = p.edit().putInt("otaLen", v).apply()
    var otaCrc: Long
        get() = p.getLong("otaCrc", 0L)
        set(v) = p.edit().putLong("otaCrc", v).apply()
    var otaVer: String
        get() = p.getString("otaVer", "") ?: ""
        set(v) = p.edit().putString("otaVer", v).apply()

    data class Fav(val label: String, val hz: Long)
    var favs: List<Fav>
        get() {
            val raw = p.getString("favs", null) ?: return DEFAULT_FAVS
            return try {
                val a = org.json.JSONArray(raw)
                (0 until a.length()).map { a.getJSONObject(it).let { o -> Fav(o.getString("l"), o.getLong("hz")) } }
            } catch (e: Exception) { DEFAULT_FAVS }
        }
        set(v) {
            val a = org.json.JSONArray()
            v.forEach { a.put(org.json.JSONObject().put("l", it.label).put("hz", it.hz)) }
            p.edit().putString("favs", a.toString()).apply()
        }

    companion object {
        val DEFAULT_FAVS = listOf(
            Fav("GMRS 18", 462_625_000L), Fav("GMRS 1", 462_562_500L), Fav("2 m call", 146_520_000L),
            Fav("70 cm call", 446_000_000L), Fav("NOAA WX1", 162_550_000L), Fav("GMRS 15", 462_550_000L),
        )
    }
}
