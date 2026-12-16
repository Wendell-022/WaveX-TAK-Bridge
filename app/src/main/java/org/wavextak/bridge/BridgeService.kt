package org.wavextak.bridge

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.util.Locale

/** Keeps the radio link up with the screen off and moves traffic between the radio and ATAK. */
class BridgeService : Service() {
    companion object {
        const val ACT_START = "org.wavextak.bridge.START"
        const val ACT_STOP = "org.wavextak.bridge.STOP"
        const val ACT_POS = "org.wavextak.bridge.POS"
        const val ACT_MSG = "org.wavextak.bridge.MSG"
        /** Any radio command from the Remote, Tune, Channels or Console page: K16, F462562500, G3, C0, … */
        const val ACT_RAW = "org.wavextak.bridge.RAW"
        /** Start a firmware update with Bridge.otaImage. */
        const val ACT_OTA = "org.wavextak.bridge.OTA"
        /** A file was picked while the radio waits in its updater: carry on if it's the same file. */
        const val ACT_OTA_RESUME = "org.wavextak.bridge.OTA_RESUME"
        const val EXTRA_TEXT = "text"
        @Volatile var running = false
            private set
    }

    private lateinit var prefs: Prefs
    private lateinit var cot: CotOut
    private val h = Handler(Looper.getMainLooper())
    private var link: RadioLink? = null
    private var lm: LocationManager? = null
    private var phoneLoc: Location? = null
    private var radioLat: Double? = null
    private var radioLon: Double? = null
    private var freq = ""

    // Texts wait their turn: the radio sends one at a time.
    private val tx = TxQueue({ line ->
        acks.addLast('T')
        link?.send(line)
        Bridge.addMsg(Bridge.Msg(true, line.substring(1), now(), "sending"))
    }, { Bridge.sent++; Bridge.add(it) })

    // Which command each OK / ERR from the radio answers: T (text), F (tune), G (channel), N (name).
    private val acks = ArrayDeque<Char>()
    private var chT: Runnable? = null
    private fun updating() = Bridge.otaState == "starting" || Bridge.otaState == "running"
    private fun ready() = link?.ready == true && !updating()
    private fun now() = System.currentTimeMillis()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        cot = CotOut { CotOut.Target(prefs.cotHost, prefs.cotPort, prefs.meshShare) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACT_STOP -> { stopAll(); stopSelf(); return START_NOT_STICKY }
            ACT_OTA -> if (running) otaStart() else stopSelf()
            ACT_OTA_RESUME -> if (running) otaResume() else stopSelf()
            ACT_RAW -> if (running) intent.getStringExtra(EXTRA_TEXT)?.let { command(it.trim()) } else stopSelf()
            ACT_POS -> if (running) sendPosition("on request") else stopSelf()
            ACT_MSG -> if (running) {
                intent.getStringExtra(EXTRA_TEXT)?.let { if (it.isNotBlank()) queueText(Protocol.chatText(call(), it)) }
            } else stopSelf()
            else -> start()
        }
        return START_STICKY
    }

    override fun onDestroy() { stopAll(); super.onDestroy() }

    private fun call() = Protocol.cleanCall(prefs.callsign).ifEmpty { "NOCALL" }

    private fun start() {
        startForegroundNow()
        if (running) return
        running = true
        Bridge.add("Bridge started as ${call()}; ATAK input ${prefs.cotHost}:${prefs.cotPort}" +
            if (prefs.meshShare) " + mesh multicast" else "")
        Bridge.heard = 0; Bridge.sent = 0; Bridge.lastHeard = ""
        link = RadioLink(this, prefs.radioName, ::onLine) {
            val ready = link?.ready == true
            if (!ready) acks.clear()
            Bridge.setStatus(it, if (!running) 0 else if (ready) 2 else 1)
        }.also { it.start() }
        startGps()
        h.postDelayed(beacon, 60_000)
        h.post(txWatch)
    }

    private fun stopAll() {
        if (!running) return
        running = false
        h.removeCallbacksAndMessages(null)
        link?.stop()
        link = null
        lm?.removeUpdates(locL)
        tx.clear()
        Bridge.setStatus("Stopped", 0)
        Bridge.setRadio("")
        Bridge.setRadioStatus(null)
        Bridge.clearLevels()
        Bridge.chanDone()
        if (updating()) Bridge.ota("Bridge stopped during an update. The radio waits in its updater: START again and choose the same file.", true)
        Bridge.otaState = "idle"
        acks.clear()
        Bridge.add("Bridge stopped")
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    private fun startForegroundNow() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("bridge", "Radio bridge", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "bridge")
            .setContentTitle("WaveX TAK Bridge")
            .setContentText("Linking the radio to ATAK")
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentIntent(pi)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else startForeground(1, n)
    }

    // ------------------------------------------------------------------ from the radio
    /** A command typed or tapped on one of the radio pages. */
    private fun command(line: String) {
        val l = link
        if (updating()) { Bridge.add("The radio is updating; command not sent: $line"); return }
        if (line.isEmpty() || l == null || !l.ready) { Bridge.add("Radio not linked yet; command not sent: $line"); return }
        when (line[0]) {
            'T' -> { if (line.length > 1) queueText(line.substring(1).take(50)); return }
            'F', 'G', 'N' -> acks.addLast(line[0])
            'C' -> if (line == "C0") startChannels()
        }
        if (line != "S" && !line.startsWith("C")) Bridge.add("› $line")
        l.send(line)
    }

    private fun startChannels() {
        Bridge.chanStart()
        Bridge.add("Reading the radio's channel list…")
        chWatch()
    }

    /** The list comes 5 channels a page; if the radio goes quiet, stop waiting. */
    private fun chWatch() {
        chT?.let { h.removeCallbacks(it) }
        chT = Runnable { if (Bridge.chLoading) { Bridge.chanDone(); Bridge.add("Channel list: ${Bridge.chanList().size} read") } }
            .also { h.postDelayed(it, 6_000) }
    }

    private fun onLine(line: String) {
        if (otaLine(line)) return
        when {
            line.startsWith("S;") -> status(line)
            line.startsWith("c;") -> channelLine(line)
            line.startsWith("R") -> incoming(line.substring(1))
            line == "OK" || line == "ERR" -> ack(line == "OK")
            line == "K" -> { Bridge.add("✓ Delivered (another WaveX radio confirmed)"); Bridge.markOut("delivered"); tx.done(ready(), now()) }
            line == "X" -> { Bridge.add("Sent, but no WaveX radio confirmed it"); Bridge.markOut("not confirmed"); tx.done(ready(), now()) }
            line.startsWith("#UV32 fw") -> radioVersion(line.removePrefix("#UV32 fw").removeSuffix("Bluetooth").trim())
            line.startsWith("#") -> { }
            else -> Bridge.add("‹ $line")
        }
    }

    private fun ack(ok: Boolean) {
        when (acks.removeFirstOrNull()) {
            'T' -> if (ok) { Bridge.add("Radio is sending…"); Bridge.markOut("sent") }
                   else { Bridge.add("Radio refused the text (busy, or no transmit on this frequency)"); Bridge.markOut("failed"); tx.done(ready(), now()) }
            'F' -> Bridge.add(if (ok) "✓ Tuned" else "The radio couldn't tune there")
            'G' -> Bridge.add(if (ok) "✓ Channel changed" else "The radio couldn't go to that channel")
            'N' -> { }
            'U' -> if (ok) {
                Bridge.otaState = "running"; otaT0 = now(); link?.updating = true
                Bridge.ota("The radio is ready: sending…")
            } else {
                Bridge.otaState = "idle"; link?.updating = false
                Bridge.ota("The radio said no: battery too low, or it's still matching speed. Try again in a moment.", true)
            }
            null -> { }
        }
    }

    private fun channelLine(line: String) {
        val f = line.split(';')
        when (f.getOrNull(1)) {
            "more" -> { f.getOrNull(2)?.toIntOrNull()?.let { link?.send("C$it") }; chWatch() }
            "end" -> { chT?.let { h.removeCallbacks(it) }; Bridge.chanDone(); Bridge.add("Channel list: ${Bridge.chanList().size} channels") }
            else -> Channel.parse(line)?.let { Bridge.chanAdd(it); chWatch() }
        }
    }

    private fun status(line: String) {
        val st = RadioStatus.parse(line) ?: return
        Bridge.setRadioStatus(st)
        freq = st.freq
        radioLat = st.lat
        radioLon = st.lon
        val name = if (st.name.isNotEmpty() && st.name != "VFO") "· ${st.name} " else ""
        Bridge.setRadio("$freq $name· battery ${st.battery ?: "?"}% · " +
            if (st.lat != null) "radio GPS fix" else "radio GPS no fix")
    }

    private fun incoming(text: String) {
        Bridge.heard++
        Bridge.lastHeard = text
        Bridge.addMsg(Bridge.Msg(false, text, now()))
        if (!Bridge.uiVisible) notifyText(text)
        Bridge.add("← RF: $text")
        when (val m = Protocol.parse(text)) {
            is Protocol.In.Pos -> cot.position(m.call, m.lat, m.lon, freq)
            is Protocol.In.Chat -> cot.chat(m.call, m.text)
            Protocol.In.Ping -> { }
        }
    }

    // ------------------------------------------------------------------ firmware update over Bluetooth
    private var otaT0 = 0L
    private var otaFails = 0
    private var otaLastPg = -1
    private var otaRefused = false

    private fun radioVersion(v: String) {
        Bridge.radioVer = v
        if (Bridge.otaState == "done") {
            val want = Bridge.otaImage?.version.orEmpty()
            Bridge.otaState = "idle"
            link?.updating = false
            if (v == want) Bridge.ota("The radio is now on firmware $v ✓") else Bridge.ota("The radio came back with firmware $v.", want.isNotEmpty())
        }
    }

    private fun otaStart() {
        val img = Bridge.otaImage ?: return Bridge.ota("Choose a firmware file first.", true)
        val l = link
        if (l == null || !l.ready) return Bridge.ota("Wait until the radio is linked.", true)
        if (updating()) return
        val bat = Bridge.st?.battery
        if (bat != null && bat in 1..29) return Bridge.ota("The radio battery is at $bat%: charge it above 30% first.", true)
        if (Bridge.radioVer.isNotEmpty() && Ota.versionNumber(Bridge.radioVer) < 6.3)
            return Bridge.ota("The radio has firmware ${Bridge.radioVer}: put 6.3 or later on it once with the cable, then updates can go over Bluetooth.", true)
        prefs.otaLen = img.bytes.size; prefs.otaCrc = img.crc; prefs.otaVer = img.version
        Bridge.otaState = "starting"; Bridge.otaProgress = 0f
        otaFails = 0; otaLastPg = -1; otaRefused = false
        tx.clear()
        acks.addLast('U')
        l.send(img.startCommand)
        Bridge.add("› ${img.startCommand}  (update: ${img.bytes.size} bytes, ${img.pages} pages, firmware ${img.version})")
        Bridge.ota("Asking the radio to get ready…")
        h.postDelayed({
            if (Bridge.otaState == "starting") {
                Bridge.otaState = "idle"; link?.updating = false
                Bridge.ota("No answer from the radio. Check it's linked and try again.", true)
            }
        }, 6_000)
    }

    /** The file the radio's updater is waiting for (it checks against the file it started with). */
    private fun sameAsStarted(img: Ota.Image) = prefs.otaLen == 0 || (prefs.otaLen == img.bytes.size && prefs.otaCrc == img.crc)

    private fun otaResume() {
        val img = Bridge.otaImage ?: return
        val pg = Bridge.otaWaiting ?: return
        if (!sameAsStarted(img)) return otaRefuse()
        Bridge.otaState = "running"; otaT0 = now(); otaFails = 0; link?.updating = true
        Bridge.add("-- the radio is waiting in its updater: carrying on")
        otaServe(pg)
    }

    private fun otaRefuse() {
        Bridge.ota("That's not the file this update started with (" + (if (prefs.otaVer.isNotEmpty()) "firmware ${prefs.otaVer}, " else "") +
            "${prefs.otaLen} bytes). The radio can only finish with that one: choose it again.", true)
    }

    /** Lines that belong to an update. True if handled. */
    private fun otaLine(line: String): Boolean {
        val pg = Ota.pageRequest(line)
        val st = Bridge.otaState
        if (st == "starting" || st == "running") {
            if (pg != null) {
                if (st == "starting") { Bridge.otaState = "running"; otaT0 = now(); link?.updating = true }
                otaServe(pg); return true
            }
            if (line == "D" && st == "running") { otaDone(); return true }
            if (line == "E" && st == "running") {
                if (++otaFails >= 2) {
                    Bridge.otaState = "idle"; link?.updating = false; link?.dropQueued()
                    Bridge.ota("The radio's check failed twice, so the update stopped. The radio is waiting in its updater: start again with the same file, or turn the radio off and use the cable flasher.", true)
                } else Bridge.ota("Check failed: sending again from the start…", true)
                return true
            }
            return false
        }
        if (pg != null) {                                     // a radio left half way through an update
            Bridge.otaWaiting = pg
            val img = Bridge.otaImage
            if (img == null) Bridge.ota("The radio is waiting for the rest of an update: open UPDATE and choose the same firmware file.", true)
            else if (!sameAsStarted(img)) { if (!otaRefused) otaRefuse(); otaRefused = true }
            else otaResume()
            return true
        }
        return false
    }

    private fun otaServe(pg: Int) {
        val img = Bridge.otaImage ?: return
        val l = link ?: return
        if (pg >= img.pages) return
        if (pg == otaLastPg) Bridge.add("-- page $pg again")
        otaLastPg = pg
        l.dropQueued()
        l.sendBytes(Ota.frame(img, pg), Ota.PACE_MS)
        Bridge.otaProgress = pg.toFloat() / img.pages
        val left = if (pg > 2) ((now() - otaT0) / pg * (img.pages - pg) / 1000).toInt() else -1
        Bridge.ota("Page ${pg + 1} of ${img.pages}" + (if (left >= 0) String.format(java.util.Locale.US, " · about %d:%02d left", left / 60, left % 60) else "") +
            ". Keep the radio on and near the phone.")
    }

    private fun otaDone() {
        Bridge.otaState = "done"; Bridge.otaProgress = 1f
        link?.updating = false
        prefs.otaLen = 0; prefs.otaCrc = 0L; prefs.otaVer = ""
        Bridge.otaWaiting = null
        val s = ((now() - otaT0) / 1000).toInt()
        Bridge.add("-- update finished in ${s}s; the radio restarts")
        Bridge.ota(String.format(java.util.Locale.US, "Done in %d:%02d. The radio restarts with the new firmware; reconnecting…", s / 60, s % 60))
    }

    // ------------------------------------------------------------------ new-text alert while the screen is away
    private fun notifyText(text: String) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("texts", "Radio texts", NotificationManager.IMPORTANCE_DEFAULT))
        val open = Intent(this, MainActivity::class.java).putExtra("page", "Messages")
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(this, 2, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, "texts")
            .setContentTitle("Radio text" + if (freq.isNotEmpty()) " · $freq" else "")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        try { nm.notify(2, n) } catch (_: SecurityException) { }
    }

    // ------------------------------------------------------------------ to the radio
    private fun queueText(t: String) = tx.add(t, ready(), now())

    private val txWatch = object : Runnable {
        override fun run() {
            tx.tick(ready(), now())
            h.postDelayed(this, 1_000)
        }
    }

    private fun sendPosition(why: String) {
        val p = phoneLoc
        val fresh = p != null && System.currentTimeMillis() - p.time < 120_000
        val lat = if (fresh) p!!.latitude else radioLat
        val lon = if (fresh) p!!.longitude else radioLon
        if (lat == null || lon == null) { Bridge.add("No GPS fix on the phone or the radio; position not sent"); return }
        Bridge.add("Position ($why) from the ${if (fresh) "phone" else "radio"}")
        queueText(Protocol.posText(call(), lat, lon))
    }

    private val beacon = object : Runnable {
        override fun run() {
            val m = prefs.beaconMin
            if (m > 0) sendPosition("beacon")
            h.postDelayed(this, maxOf(1, if (m > 0) m else 1) * 60_000L)
        }
    }

    // ------------------------------------------------------------------ phone GPS
    @SuppressLint("MissingPermission")
    private fun startGps() {
        val m = getSystemService(LOCATION_SERVICE) as LocationManager
        lm = m
        try {
            m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 10_000L, 10f, locL, Looper.getMainLooper())
        } catch (e: Exception) {
            Bridge.add("Phone GPS unavailable: ${e.message} (the radio's GPS is used instead)")
        }
    }

    private val locL = object : LocationListener {
        override fun onLocationChanged(location: Location) { phoneLoc = location }
        @Deprecated("needed on Android 9 and older")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) { }
        override fun onProviderEnabled(provider: String) { }
        override fun onProviderDisabled(provider: String) { }
    }
}
