package org.wavextak.bridge

import java.util.Locale
import kotlin.math.abs

/**
 * Text formats on the air (WaveX radio texts, 50 printable ASCII characters max).
 *
 *  Position, from this app:     N0CALL@+010.12345,-020.12345   (callsign@lat,lon)
 *  Position, plain WaveX radio: @+010.12345,-020.12345         (no callsign: "where I am")
 *  Chat, from this app:         N0CALL: on my way
 *  Anything else:               shown in ATAK as from "WaveX RF"
 */
object Protocol {
    private val posRe = Regex("^([A-Za-z0-9/-]{1,12})?@([+-]\\d{3}\\.\\d{5}),([+-]\\d{3}\\.\\d{5})$")
    private val chatRe = Regex("^([A-Za-z0-9/-]{3,12}): ?(.+)$")
    private val pingRe = Regex("^PING \\d{3}$")

    sealed class In {
        data class Pos(val call: String?, val lat: Double, val lon: Double) : In()
        data class Chat(val call: String?, val text: String) : In()
        object Ping : In()
    }

    fun parse(t: String): In {
        val s = t.trim()
        posRe.matchEntire(s)?.let { m ->
            val lat = m.groupValues[2].toDouble()
            val lon = m.groupValues[3].toDouble()
            if (lat in -90.0..90.0 && lon in -180.0..180.0) {
                val call = m.groupValues[1].ifEmpty { null }?.uppercase(Locale.US)
                return In.Pos(call, lat, lon)
            }
        }
        if (pingRe.matches(s)) return In.Ping
        chatRe.matchEntire(s)?.let { m -> return In.Chat(m.groupValues[1].uppercase(Locale.US), m.groupValues[2]) }
        return In.Chat(null, s)
    }

    fun cleanCall(s: String): String =
        s.uppercase(Locale.US).filter { it in 'A'..'Z' || it in '0'..'9' || it == '-' || it == '/' }.take(12)

    fun posText(call: String, lat: Double, lon: Double): String = call + "@" + coord(lat) + "," + coord(lon)

    private fun coord(v: Double): String =
        (if (v < 0) "-" else "+") + String.format(Locale.US, "%09.5f", abs(v))

    fun chatText(call: String, msg: String): String {
        val clean = msg.trim().map { if (it.code in 0x20..0x7e) it else '?' }.joinToString("")
        return "$call: $clean".take(50)
    }
}

/** The radio's status line: S;hz;name;bars;open;tx;battery;lat,lon;mode;chan+1;level;sql;scan;dual;screen */
data class RadioStatus(
    val hz: Long, val name: String, val battery: Int?, val lat: Double?, val lon: Double?, val tx: Boolean,
    val open: Boolean = false, val mode: String = "", val chan: Int = 0, val sql: Int? = null, val screen: Int? = null,
    val bars: Int = 0, val levelRaw: Int? = null, val scan: Boolean = false, val dual: Boolean = false,
) {
    /** Signal level on the radio's own scale (S9 = 134 = -73 dBm, 12 a S unit, 2 a dB); FM broadcast reads 0. */
    val level: Int get() = when {
        mode == "F" -> 0
        levelRaw != null -> levelRaw
        bars <= 9 -> if (bars > 0) 26 + 12 * bars else 0
        else -> 134 + 20 * (bars - 9)
    }
    val modeText: String get() = when (mode) { "C" -> "CH $chan"; "V" -> "VFO"; "F" -> "FM radio"; else -> "" }
    val screenName: String get() = screen?.let { SCREENS.getOrNull(it) ?: "Screen $it" } ?: ""
    val freq: String get() = if (hz > 0) String.format(Locale.US, "%.4f MHz", hz / 1e6) else ""

    companion object {
        /** The radio's screens by number, as the Link page names them. */
        val SCREENS = listOf("Home", "Settings", "Signal hunter", "Spectrum", "Apps", "GPS", "Range test", "Flappy Bird",
            "Waypoints", "Snake", "Messages", "Tetris", "DTMF", "Pac-Man", "Satellites", "APRS", "S-meter")

        fun parse(line: String): RadioStatus? {
            if (!line.startsWith("S;")) return null
            val f = line.split(';')
            val hz = f.getOrNull(1)?.toLongOrNull() ?: return null
            val gps = f.getOrNull(7).orEmpty().split(',')
            val lat = if (gps.size == 2) gps[0].toDoubleOrNull()?.div(1e5) else null
            val lon = if (gps.size == 2) gps[1].toDoubleOrNull()?.div(1e5) else null
            val ok = lat != null && lon != null && !(lat == 0.0 && lon == 0.0)
            return RadioStatus(hz, f.getOrNull(2).orEmpty(), f.getOrNull(6)?.toIntOrNull(),
                if (ok) lat else null, if (ok) lon else null, f.getOrNull(5) == "1",
                open = f.getOrNull(4) == "1", mode = f.getOrNull(8).orEmpty(), chan = f.getOrNull(9)?.toIntOrNull() ?: 0,
                sql = f.getOrNull(11)?.toIntOrNull(), screen = f.getOrNull(14)?.toIntOrNull(),
                bars = f.getOrNull(3)?.toIntOrNull() ?: 0, levelRaw = f.getOrNull(10)?.toIntOrNull(),
                scan = f.getOrNull(12) == "1", dual = f.getOrNull(13) == "1")
        }
    }
}

/** Joins the radio's Bluetooth notifications (any size, split anywhere) into whole lines. Lines with
 *  non-printable bytes are dropped: that is what arrives while WaveX is still matching serial speed. */
class LineBuffer {
    private val buf = StringBuilder()

    fun feed(s: String): List<String> {
        val out = ArrayList<String>()
        buf.append(s)
        while (true) {
            val i = buf.indexOfFirst { it == '\r' || it == '\n' }
            if (i < 0) break
            val line = buf.substring(0, i).trim()
            buf.delete(0, i + 1)
            if (line.isEmpty()) continue
            if (line.any { it.code < 0x20 || it.code > 0x7e }) continue
            out += line
        }
        if (buf.length > 600) buf.setLength(0)
        return out
    }

    fun clear() = buf.setLength(0)
}

/** Texts to send over RF, one at a time: the radio takes the next only after K, X or ERR for the last. */
class TxQueue(
    private val sendLine: (String) -> Unit,
    private val log: (String) -> Unit,
    private val max: Int = 5,
    private val timeoutMs: Long = 20_000,
) {
    private val q = ArrayDeque<String>()
    var busy = false
        private set
    private var since = 0L
    val size: Int get() = q.size

    fun add(text: String, ready: Boolean, now: Long) {
        while (q.size >= max) q.removeFirst()          // don't let beacons pile up while the link is down
        q.addLast(text)
        pump(ready, now)
    }

    /** The radio answered K, X or ERR. */
    fun done(ready: Boolean, now: Long) { busy = false; pump(ready, now) }

    /** Called every second: gives up on a text the radio never answered for. */
    fun tick(ready: Boolean, now: Long) {
        if (busy && now - since > timeoutMs) busy = false
        pump(ready, now)
    }

    fun clear() { q.clear(); busy = false }

    private fun pump(ready: Boolean, now: Long) {
        if (busy || !ready || q.isEmpty()) return
        val t = q.removeFirst()
        busy = true
        since = now
        sendLine("T$t")
        log("→ RF: $t")
    }
}

/** One line of the radio's channel list: c;index;number;hz;name;flags (flag 2 = receive only). */
data class Channel(val idx: Int, val num: Int, val hz: Long, val name: String, val rxOnly: Boolean) {
    companion object {
        fun parse(line: String): Channel? {
            val f = line.split(';')
            if (f.size < 5 || f[0] != "c") return null
            val idx = f[1].toIntOrNull() ?: return null
            return Channel(idx, f[2].toIntOrNull() ?: idx + 1, f[3].toLongOrNull() ?: return null, f[4],
                ((f.getOrNull(5)?.toIntOrNull() ?: 0) and 2) != 0)
        }
    }
}

/** The radio's key codes for K<code> (WaveX docs/BLUETOOTH.md). */
object Keys {
    const val BACK = 0; const val OK = 1; const val HASH = 7; const val STAR = 15
    const val UP = 16; const val DOWN = 17; const val P2 = 18; const val P1 = 19
    val DIGIT = mapOf('0' to 11, '1' to 12, '2' to 8, '3' to 4, '4' to 13, '5' to 9, '6' to 5, '7' to 14, '8' to 10, '9' to 6)
}

/** The S-meter's scale, the same as the radio's app and the Link page. */
object Meter {
    fun sText(v: Int): String = when {
        v < 38 -> "S0"
        v < 134 -> "S" + (v - 26) / 12
        else -> { val over = Math.round((v - 134) / 20.0).toInt() * 10; if (over > 0) "S9+$over" else "S9" }
    }

    fun dBm(v: Int): Int = Math.round(v / 2.0 - 140).toInt()

    /** Needle angle in degrees: 140 (left, S0) to 40 (right, S9+60). */
    fun angle(v: Float): Float {
        val f = when {
            v <= 26f -> 0f
            v <= 134f -> (v - 26f) * 600f / 108f
            else -> 600f + minOf(120f, v - 134f) * 400f / 120f
        }
        return 140f - f * 0.1f
    }
}
