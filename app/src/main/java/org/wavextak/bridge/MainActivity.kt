package org.wavextak.bridge

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CheckBox
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ProgressBar
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * One screen in the OpenMANET (Outlawlabs) style: navy top bar with a text action, a boxed MENU button,
 * condensed spaced headings, monospace status chips, and dark bordered cards with coloured status dots.
 */
class MainActivity : Activity() {
    // ---------------------------------------------------------------- the OpenMANET look
    private object C {
        const val BG = 0xFF111417.toInt()          // page
        const val BAR = 0xFF15213B.toInt()         // top bar (navy)
        const val STATUS = 0xFF0E1320.toInt()      // phone status bar
        const val CARD = 0xFF171B1F.toInt()
        const val LINE = 0xFF2A3036.toInt()        // card and box borders
        const val BOX = 0xFF1C2024.toInt()         // MENU-style buttons, input fields
        const val BOX_LINE = 0xFF33393F.toInt()
        const val DIVIDER = 0xFF252A2F.toInt()
        const val TEXT = 0xFFE6E8EB.toInt()
        const val HEAD = 0xFFB9C0C8.toInt()        // card headings
        const val DIM = 0xFF8A929B.toInt()
        const val GREEN = 0xFF4CC35E.toInt()
        const val ORANGE = 0xFFE8761E.toInt()
        const val RED = 0xFFE5484D.toInt()
    }
    private val cond by lazy { Typeface.create("sans-serif-condensed", Typeface.BOLD) }
    private val mono = Typeface.MONOSPACE
    private val medium by lazy { Typeface.create("sans-serif-medium", Typeface.NORMAL) }
    private var dp = 1f
    private fun px(v: Int) = (v * dp).toInt()

    private lateinit var prefs: Prefs

    // views that change
    private lateinit var actionBtn: TextView
    private lateinit var titleView: TextView
    private lateinit var radioDot: View
    private lateinit var radioChip: TextView
    private lateinit var atakDot: View
    private lateinit var atakChip: TextView
    private lateinit var menuPanel: LinearLayout
    private lateinit var subtitle: TextView
    private val pages = LinkedHashMap<String, LinearLayout>()
    private val menuButtons = HashMap<String, TextView>()
    private var page = "Status"
    // Remote and Tune
    private lateinit var remoteFreq: TextView
    private lateinit var remoteLine: TextView
    private lateinit var meter: SMeterView
    private lateinit var spark: SparkView
    private lateinit var sUnits: TextView
    private lateinit var dbmText: TextView
    private lateinit var peakText: TextView
    private lateinit var tags: LinearLayout
    private var tagsKey = ""
    private lateinit var favGrid: GridLayout
    private lateinit var starBtn: TextView
    // Update
    private lateinit var updRadio: TextView
    private lateinit var updFile: TextView
    private lateinit var updBar: ProgressBar
    private lateinit var updState: TextView
    private lateinit var updGo: TextView
    private var updArmed = 0L
    private var lastFavHz = -1L
    private lateinit var tuneFreq: TextView
    private lateinit var tuneIn: EditText
    // Channels, Messages, Console
    private lateinit var chanList: LinearLayout
    private lateinit var chanNote: TextView
    private var chanShown = -1
    private lateinit var chatList: LinearLayout
    private var chatShown = -1
    private lateinit var chatIn: EditText
    private lateinit var rawIn: EditText
    private lateinit var linkDot: View
    private lateinit var linkHead: TextView
    private lateinit var linkDetail: TextView
    private lateinit var trafficHead: TextView
    private lateinit var trafficDetail: TextView
    private lateinit var trafficDot: View
    private lateinit var logView: TextView
    private lateinit var msgIn: EditText
    private lateinit var callIn: EditText
    private lateinit var radioIn: EditText
    private lateinit var beaconIn: EditText
    private lateinit var targetIn: EditText
    private lateinit var meshBox: CheckBox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        dp = resources.displayMetrics.density
        window.statusBarColor = C.STATUS
        window.navigationBarColor = C.STATUS

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(C.BG) }
        root.addView(topBar(), LinearLayout.LayoutParams(MATCH_PARENT, px(64)))
        root.addView(header(), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        root.addView(View(this).apply { setBackgroundColor(C.DIVIDER) }, LinearLayout.LayoutParams(MATCH_PARENT, px(1)))

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(16), px(16), px(24)) }
        pages["Status"] = statusPage()
        pages["Remote"] = remotePage()
        pages["Tune"] = tunePage()
        pages["Channels"] = channelsPage()
        pages["Messages"] = messagesPage()
        pages["Console"] = consolePage()
        pages["Update"] = updatePage()
        pages["Settings"] = settingsPage()
        for ((name, v) in pages) { v.visibility = if (name == page) View.VISIBLE else View.GONE; content.addView(v) }
        root.addView(ScrollView(this).apply { isFillViewport = true; addView(content) },
            LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    // ---------------------------------------------------------------- building blocks
    /** Set text only if it differs: setting the same text still re-lays out the whole page. */
    private fun TextView.put(t: CharSequence) { if (text.toString() != t.toString()) text = t }
    private fun TextView.ink(c: Int) { if (currentTextColor != c) setTextColor(c) }

    private fun box(fill: Int, line: Int, radius: Int) = GradientDrawable().apply {
        setColor(fill); setStroke(px(1), line); cornerRadius = px(radius).toFloat()
    }

    private fun dot(color: Int) = View(this).apply {
        background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        layoutParams = LinearLayout.LayoutParams(px(11), px(11)).apply { gravity = Gravity.CENTER_VERTICAL }
    }

    private fun setDot(v: View, color: Int) { (v.background as GradientDrawable).setColor(color) }

    private fun text(t: String, size: Float, color: Int, face: Typeface, spacing: Float = 0f) = TextView(this).apply {
        text = t; textSize = size; setTextColor(color); typeface = face; letterSpacing = spacing
    }

    /** A spaced condensed heading, like RADIO BRIDGE. */
    private fun heading(t: String) = text(t.uppercase(), 17f, C.HEAD, cond, 0.14f)

    /** A boxed button in the style of the MENU button. */
    private fun boxButton(t: String, onClick: () -> Unit) = text(t.uppercase(), 15f, C.TEXT, cond, 0.12f).apply {
        gravity = Gravity.CENTER
        background = box(C.BOX, C.BOX_LINE, 6)
        setPadding(px(16), px(11), px(16), px(11))
        isClickable = true
        setOnClickListener { onClick() }
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = box(C.CARD, C.LINE, 12)
        setPadding(px(18), px(18), px(18), px(18))
    }

    private fun LinearLayout.addSpaced(v: View, top: Int = 0) =
        addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(top) })

    private fun field(hintText: String, value: String, type: Int = InputType.TYPE_CLASS_TEXT) = EditText(this).apply {
        hint = hintText; setText(value); inputType = type; isSingleLine = true
        setTextColor(C.TEXT); setHintTextColor(C.DIM); typeface = mono; textSize = 15f
        background = box(0xFF0F1215.toInt(), C.BOX_LINE, 6)
        setPadding(px(12), px(10), px(12), px(10))
    }

    private fun label(t: String) = text(t.uppercase(), 13f, C.DIM, cond, 0.12f)

    // ---------------------------------------------------------------- top bar: title, START/STOP, ⋮
    private fun topBar(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(C.BAR)
        setPadding(px(20), 0, px(4), 0)
        addView(text("WaveX Bridge", 22f, C.TEXT, medium), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        actionBtn = text("START", 16f, C.TEXT, medium, 0.04f).apply {
            setPadding(px(12), px(12), px(12), px(12)); isClickable = true
            setOnClickListener { if (BridgeService.running) stopBridge() else startBridge() }
        }
        addView(actionBtn)
        val more = text("⋮", 24f, C.TEXT, medium).apply { setPadding(px(14), px(8), px(14), px(8)); isClickable = true }
        more.setOnClickListener {
            PopupMenu(this@MainActivity, more).apply {
                menu.add(0, 1, 0, "Test ATAK (fake marker)")
                menu.add(0, 2, 1, "Send my position over RF")
                menu.add(0, 3, 2, "Settings")
                menu.add(0, 4, 3, "Clear log")
                setOnMenuItemClickListener { item -> menuAction(item.itemId); true }
            }.show()
        }
        addView(more)
    }

    // ---------------------------------------------------------------- header: MENU, title, chips
    private fun header(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(px(16), px(14), px(16), px(14))

        val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val menuBtn = boxButton("Menu") { menuPanel.visibility = if (menuPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE }
        menuBtn.textSize = 17f
        menuBtn.setPadding(px(20), px(14), px(20), px(14))
        row.addView(menuBtn)
        val titles = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), 0, 0, 0) }
        titleView = text("", 25f, C.TEXT, cond)
        titles.addView(titleView)
        subtitle = text("RADIO BRIDGE · STATUS", 14f, C.DIM, cond, 0.16f)
        titles.addView(subtitle)
        row.addView(titles)
        addView(row)

        val chips = LinearLayout(this@MainActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, px(14), 0, 0)
        }
        radioDot = dot(C.RED); chips.addView(radioDot)
        chips.addView(text(" RADIO ", 14f, C.DIM, cond, 0.12f))
        radioChip = text("off", 14f, C.TEXT, mono); chips.addView(radioChip)
        chips.addView(View(this@MainActivity), LinearLayout.LayoutParams(px(22), 1))
        atakDot = dot(C.DIM); chips.addView(atakDot)
        chips.addView(text(" ATAK ", 14f, C.DIM, cond, 0.12f))
        atakChip = text("", 14f, C.TEXT, mono); chips.addView(atakChip)
        addView(chips)

        // The MENU panel: a grid of boxed buttons, one per page, hidden until MENU is pressed.
        menuPanel = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val grid = GridLayout(this@MainActivity).apply { columnCount = 2 }
        for (name in listOf("Status", "Remote", "Tune", "Channels", "Messages", "Console", "Update", "Settings", "Test ATAK", "Send position")) {
            val b = boxButton(name) { when (name) { "Test ATAK" -> menuAction(1); "Send position" -> menuAction(2); else -> show(name) } }
            if (name != "Test ATAK" && name != "Send position") menuButtons[name] = b
            grid.addView(b, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0; setMargins(px(4), px(4), px(4), px(4))
            })
        }
        menuPanel.addSpaced(grid, 10)
        addView(menuPanel)
    }

    /** Switch to a page; the MENU panel closes. */
    private fun show(name: String) {
        page = name
        menuPanel.visibility = View.GONE
        for ((n, v) in pages) v.visibility = if (n == name) View.VISIBLE else View.GONE
        for ((n, b) in menuButtons) b.background = box(C.BOX, if (n == name) C.GREEN else C.BOX_LINE, 6)
        subtitle.text = "RADIO BRIDGE · " + name.uppercase()
        if (name == "Channels" && Bridge.chanList().isEmpty() && !Bridge.chLoading && Bridge.linkState == 2) radio("C0")
        refresh()
    }

    /** Send a radio command through the running bridge. */
    private fun radio(cmd: String) {
        if (!BridgeService.running) { toast("Tap START first"); return }
        if (Bridge.linkState != 2) { toast("The radio isn't linked yet"); return }
        startService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACT_RAW).putExtra(BridgeService.EXTRA_TEXT, cmd))
    }

    private fun menuAction(id: Int) {
        menuPanel.visibility = View.GONE
        when (id) {
            1 -> if (save()) testAtak()
            2 -> sendPosition()
            3 -> show("Settings")
            4 -> { Bridge.clear(); refresh() }
            5 -> show("Status")
        }
    }

    // ---------------------------------------------------------------- status page
    private fun statusPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL

        // RADIO LINK
        val link = card()
        link.addView(heading("Radio link"))
        val linkRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        linkDot = dot(C.RED)
        linkRow.addView(linkDot)
        linkHead = text("", 20f, C.TEXT, medium).apply { setPadding(px(14), 0, 0, 0) }
        linkRow.addView(linkHead, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        link.addSpaced(linkRow, 16)
        linkDetail = text("", 14f, C.DIM, mono)
        link.addSpaced(linkDetail, 10)
        addSpaced(link)

        // RF TRAFFIC: counts, the last text heard, and sending
        val traffic = card()
        traffic.addView(heading("RF ⇄ ATAK"))
        val tRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        trafficDot = dot(C.DIM)
        tRow.addView(trafficDot)
        trafficHead = text("", 20f, C.TEXT, medium).apply { setPadding(px(14), 0, 0, 0) }
        tRow.addView(trafficHead, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        traffic.addSpaced(tRow, 16)
        trafficDetail = text("", 14f, C.DIM, mono)
        traffic.addSpaced(trafficDetail, 10)

        val sendRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        msgIn = field("Message over RF", "")
        sendRow.addView(msgIn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = px(10) })
        sendRow.addView(boxButton("Send") { sendMessage() })
        traffic.addSpaced(sendRow, 18)
        val btnRow = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(boxButton("Send position") { sendPosition() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = px(5) })
        btnRow.addView(boxButton("Test ATAK") { if (save()) testAtak() }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = px(5) })
        traffic.addSpaced(btnRow, 10)
        addSpaced(traffic, 16)

    }

    // ---------------------------------------------------------------- remote page: the radio's keypad
    private fun remotePage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val c = card()
        c.addView(heading("Radio"))
        remoteFreq = text("—.————", 40f, C.TEXT, mono)
        c.addSpaced(remoteFreq, 10)
        remoteLine = text("", 14f, C.DIM, mono)
        c.addSpaced(remoteLine, 4)
        tags = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        c.addSpaced(HorizontalScrollView(this@MainActivity).apply { isHorizontalScrollBarEnabled = false; addView(tags) }, 12)
        addSpaced(c)

        val m = card()
        m.addView(heading("Signal"))
        meter = SMeterView(this@MainActivity)
        m.addSpaced(meter, 8)
        val ml = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER or Gravity.BOTTOM }
        sUnits = text("S0", 26f, C.TEXT, cond)
        dbmText = text("— dBm", 14f, C.DIM, mono).apply { setPadding(px(14), 0, px(14), 0) }
        peakText = text("peak —", 14f, C.DIM, mono)
        ml.addView(sUnits); ml.addView(dbmText); ml.addView(peakText)
        m.addSpaced(ml, 2)
        spark = SparkView(this@MainActivity)
        m.addSpaced(spark, 10)
        m.addSpaced(text("LAST MINUTE · green = receiving · red = sending", 11f, C.DIM, cond, 0.1f), 4)
        addSpaced(m, 16)

        val k = card()
        k.addView(heading("Keypad"))
        val keys = listOf(
            "OK" to Keys.OK, "▲" to Keys.UP, "Back" to Keys.BACK,
            "P1" to Keys.P1, "▼" to Keys.DOWN, "P2" to Keys.P2,
            "1" to Keys.DIGIT['1']!!, "2 abc" to Keys.DIGIT['2']!!, "3 def" to Keys.DIGIT['3']!!,
            "4 ghi" to Keys.DIGIT['4']!!, "5 jkl" to Keys.DIGIT['5']!!, "6 mno" to Keys.DIGIT['6']!!,
            "7 pqrs" to Keys.DIGIT['7']!!, "8 tuv" to Keys.DIGIT['8']!!, "9 wxyz" to Keys.DIGIT['9']!!,
            "✱ A/B" to Keys.STAR, "0" to Keys.DIGIT['0']!!, "# scan" to Keys.HASH,
        )
        k.addSpaced(grid3(keys.map { (t, code) -> t to { radio("K$code") } }, tall = true), 12)
        k.addSpaced(text("Works like the radio's own keys. ✱ switches side A/B, # starts a scan.", 13f, C.DIM, medium), 12)
        addSpaced(k, 16)
    }

    /** Boxed buttons three to a row. */
    private fun grid3(items: List<Pair<String, () -> Unit>>, tall: Boolean = false): GridLayout =
        GridLayout(this).apply {
            columnCount = 3
            for ((t, f) in items) {
                val b = boxButton(t, f).apply { if (tall) { textSize = 18f; setPadding(px(6), px(16), px(6), px(16)) } }
                addView(b, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                    width = 0; setMargins(px(4), px(4), px(4), px(4))
                })
            }
        }

    /** A small pill like the Link page's tags. */
    private fun pill(t: String, fg: Int, bg: Int, onClick: (() -> Unit)? = null) = text(t, 12.5f, fg, cond, 0.08f).apply {
        background = box(bg, bg, 12)
        setPadding(px(10), px(4), px(10), px(4))
        if (onClick != null) { isClickable = true; setOnClickListener { onClick() } }
    }

    private fun drawTags(st: RadioStatus?) {
        val key = st?.let { "${it.tx}${it.open}${it.mode}${it.scan}${it.dual}${it.sql}${it.battery}${it.lat}${it.lon}" } ?: ""
        if (key == tagsKey) return
        tagsKey = key
        tags.removeAllViews()
        if (st == null) return
        fun add(v: View) = tags.addView(v, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = px(6) })
        val fm = st.mode == "F"
        add(when {
            st.tx -> pill("● TRANSMITTING", C.RED, 0x33FF453A)
            st.open && !fm -> pill("● RECEIVING", C.GREEN, 0x2930D158)
            fm -> pill("BROADCAST FM", C.DIM, C.BOX)
            else -> pill("STANDBY", C.DIM, C.BOX)
        })
        if (st.modeText.isNotEmpty()) add(pill(st.modeText.uppercase(), 0xFF5EB0FF.toInt(), 0x2E0A84FF))
        if (st.scan) add(pill("SCANNING", C.ORANGE, 0x2BFF9F0A))
        if (st.dual) add(pill("DUAL WATCH", 0xFF5EB0FF.toInt(), 0x2E0A84FF))
        st.sql?.let { add(pill(if (it == 0) "SQL OPEN" else "SQL $it", C.DIM, C.BOX)) }
        st.battery?.let { add(pill("BAT $it%", if (it <= 20) C.RED else if (it <= 40) C.ORANGE else C.GREEN, C.BOX)) }
        if (st.lat != null && st.lon != null) {
            val la = st.lat; val lo = st.lon
            add(pill(String.format(java.util.Locale.US, "GPS %.4f, %.4f ↗", la, lo), C.TEXT, C.BOX) {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:$la,$lo?q=$la,$lo(Radio)"))) }
                catch (e: Exception) { toast("No map app to open the position") }
            })
        } else add(pill("GPS NO FIX", C.DIM, C.BOX))
    }

    // ---------------------------------------------------------------- tune page

    private fun tunePage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val c = card()
        c.addView(heading("Tune"))
        tuneFreq = text("—.————", 34f, C.TEXT, mono)
        c.addSpaced(tuneFreq, 10)
        val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(boxButton("▼") { radio("K${Keys.DOWN}") })
        tuneIn = field("462.5625", "", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        row.addView(tuneIn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = px(8); rightMargin = px(8) })
        row.addView(boxButton("▲") { radio("K${Keys.UP}") })
        c.addSpaced(row, 14)
        c.addSpaced(boxButton("Tune") { tune(tuneIn.text.toString()) }, 10)
        c.addSpaced(text("Type MHz (462.5625) and tap TUNE. The radio goes to VFO mode. ▲ ▼ step the channel or frequency.", 13f, C.DIM, medium), 12)
        addSpaced(c)

        val f = card()
        val fh = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fh.addView(heading("Favourites"), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        starBtn = boxButton("★ Save current") { starCurrent() }
        fh.addView(starBtn)
        f.addView(fh)
        favGrid = GridLayout(this@MainActivity).apply { columnCount = 2 }
        f.addSpaced(favGrid, 12)
        f.addSpaced(text("Tap to tune · press and hold to remove", 13f, C.DIM, medium), 8)
        addSpaced(f, 16)
        drawFavs()
    }

    private fun drawFavs() {
        favGrid.removeAllViews()
        val cur = Bridge.st?.hz
        for (fav in prefs.favs) {
            val b = boxButton("${fav.label}\n${String.format(java.util.Locale.US, "%.4f", fav.hz / 1e6)}") { radio("F${fav.hz}") }
            b.textSize = 14f
            if (fav.hz == cur) b.background = box(C.BOX, C.GREEN, 6)
            b.setOnLongClickListener {
                prefs.favs = prefs.favs.filterNot { it.hz == fav.hz }
                toast("Removed ${fav.label}")
                drawFavs(); true
            }
            favGrid.addView(b, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                width = 0; setMargins(px(4), px(4), px(4), px(4))
            })
        }
        if (prefs.favs.isEmpty()) favGrid.addView(text("No favourites. Tune somewhere and tap ★ SAVE CURRENT.", 13f, C.DIM, medium))
    }

    /** Like the Link page's star: saves the frequency the radio is on, or removes it if it's already saved. */
    private fun starCurrent() {
        val st = Bridge.st
        if (st == null || st.hz == 0L || st.mode == "F") { toast("Link the radio and tune somewhere first"); return }
        val list = prefs.favs
        if (list.any { it.hz == st.hz }) { prefs.favs = list.filterNot { it.hz == st.hz }; toast("Removed from favourites") }
        else {
            val label = if (st.name.isNotEmpty() && st.name != "VFO") st.name else String.format(java.util.Locale.US, "%.4f", st.hz / 1e6)
            prefs.favs = list + Prefs.Fav(label, st.hz); toast("Saved $label")
        }
        drawFavs()
    }

    private fun tune(s: String) {
        var v = s.trim().replace(',', '.').removeSuffix("MHz").trim().toDoubleOrNull()
        if (v == null) { toast("Type a frequency, e.g. 462.5625"); return }
        if (v < 1000) v *= 1e6 else if (v < 1e6) v *= 1e3
        val hz = Math.round(v)
        if (hz < 18_000_000 || hz > 999_000_000) { toast("Between 18 and 999 MHz"); return }
        radio("F$hz")
        tuneIn.setText("")
    }

    // ---------------------------------------------------------------- channels page
    private fun channelsPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val c = card()
        val head = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(heading("Channels"), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(boxButton("Reload") { radio("C0") })
        c.addView(head)
        chanNote = text("", 13f, C.DIM, medium)
        c.addSpaced(chanNote, 10)
        chanList = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        c.addSpaced(chanList, 8)
        addSpaced(c)
    }

    private fun drawChannels() {
        val list = Bridge.chanList()
        val cur = Bridge.st?.let { if (it.mode == "C") it.chan - 1 else -1 } ?: -1
        val key = Bridge.chVersion * 1000 + cur
        if (key == chanShown) return
        chanShown = key
        chanNote.text = when {
            Bridge.chLoading -> "Reading the radio's channels… (${list.size})"
            list.isEmpty() -> "Tap RELOAD to read the channel list from the radio. Bluetooth can drop a line now and then; reload if some are missing."
            else -> "${list.size} channels · tap one to go there"
        }
        chanList.removeAllViews()
        for (ch in list) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(px(10), px(12), px(10), px(12))
                background = if (ch.idx == cur) box(0xFF1B2A1F.toInt(), C.GREEN, 6) else null
                isClickable = true
                setOnClickListener { radio("G${ch.idx}") }
            }
            row.addView(text(ch.num.toString(), 14f, C.DIM, mono), LinearLayout.LayoutParams(px(44), WRAP_CONTENT))
            row.addView(text(ch.name.ifEmpty { "—" }, 16f, C.TEXT, medium), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (ch.rxOnly) row.addView(text("RX ", 12f, C.ORANGE, cond, 0.1f))
            row.addView(text(String.format(java.util.Locale.US, "%.4f", ch.hz / 1e6), 14f, C.HEAD, mono))
            chanList.addView(row)
            chanList.addView(View(this).apply { setBackgroundColor(C.DIVIDER) }, LinearLayout.LayoutParams(MATCH_PARENT, px(1)))
        }
    }

    // ---------------------------------------------------------------- messages page
    private fun messagesPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val c = card()
        val head = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(heading("Messages"), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(boxButton("Clear") { Bridge.clearMsgs() })
        c.addView(head)
        c.addSpaced(text("Radio texts on the frequency the radio is on. Yours go out as CALLSIGN: text.", 13f, C.DIM, medium), 8)
        chatList = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.VERTICAL }
        c.addSpaced(chatList, 12)
        val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        chatIn = field("Text message", "")
        row.addView(chatIn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = px(10) })
        row.addView(boxButton("Send") {
            val t = chatIn.text.toString().trim()
            if (t.isNotEmpty() && BridgeService.running) { sendText(t); chatIn.setText("") } else if (!BridgeService.running) toast("Tap START first")
        })
        c.addSpaced(row, 14)
        addSpaced(c)
    }

    private fun drawChat() {
        if (Bridge.msgVersion == chatShown) return
        chatShown = Bridge.msgVersion
        chatList.removeAllViews()
        val msgs = Bridge.msgList()
        if (msgs.isEmpty()) {
            chatList.addView(text("No messages yet.", 14f, C.DIM, medium))
            return
        }
        val fmt = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
        for (m in msgs.takeLast(60)) {
            val bubble = text(m.text, 15f, C.TEXT, medium).apply {
                background = if (m.out) box(C.BAR, 0xFF2C4170.toInt(), 14) else box(0xFF22272C.toInt(), C.LINE, 14)
                setPadding(px(13), px(9), px(13), px(9))
                setTextIsSelectable(true)
            }
            val wrap = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = if (m.out) Gravity.END else Gravity.START
            }
            wrap.addView(bubble, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            val cap = fmt.format(java.util.Date(m.t)) + if (m.out) " · " + when (m.state) {
                "delivered" -> "✓ delivered"; "sent" -> "sent"; "sending" -> "sending…"
                "not confirmed" -> "sent, not confirmed"; "failed" -> "! not sent"; else -> m.state
            } else ""
            wrap.addView(text(cap, 11f, if (m.state == "failed") C.RED else C.DIM, mono).apply { setPadding(px(4), px(3), px(4), 0) })
            chatList.addView(wrap, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(8) })
        }
    }

    // ---------------------------------------------------------------- console page: log + raw commands
    private fun consolePage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val c = card()
        val head = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(heading("Console"), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(boxButton("Clear") { Bridge.clear() })
        c.addView(head)
        val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        rawIn = field("Command, e.g. S or K16", "")
        row.addView(rawIn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = px(10) })
        row.addView(boxButton("Send") { val t = rawIn.text.toString().trim(); if (t.isNotEmpty()) { radio(t); rawIn.setText("") } })
        c.addSpaced(row, 14)
        logView = text("", 12f, 0xFFC7CCD1.toInt(), mono).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.15f) }
        c.addSpaced(logView, 14)
        addSpaced(c)
    }

    // ---------------------------------------------------------------- update page: firmware over Bluetooth
    private fun updatePage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val c = card()
        c.addView(heading("Firmware update"))
        fun row(name: String): TextView {
            val r = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                background = box(C.BOX, C.BOX, 8); setPadding(px(12), px(11), px(12), px(11))
            }
            r.addView(text(name.uppercase(), 13f, C.DIM, cond, 0.1f), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val v = text("", 14f, C.TEXT, mono)
            r.addView(v)
            c.addSpaced(r, 10)
            return v
        }
        updRadio = row("On the radio")
        updFile = row("Update file")
        c.addSpaced(boxButton("Choose firmware file…") { pickFirmware() }, 12)
        c.addSpaced(text("Pick the uv32-fw.html file WaveX publishes with each version (a .bin works too). " +
            "It takes about 3 minutes over Bluetooth: keep the phone near the radio and the battery above 30%. " +
            "If it's cut off, the radio waits safely: start again with the same file, or finish with the cable flasher.", 13f, C.DIM, medium), 12)
        updBar = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000; progressTintList = ColorStateList.valueOf(C.GREEN); progressBackgroundTintList = ColorStateList.valueOf(C.BOX_LINE)
        }
        c.addSpaced(updBar, 14)
        updState = text("", 14f, C.TEXT, medium)
        c.addSpaced(updState, 8)
        updGo = boxButton("Start update") { startUpdate() }
        c.addSpaced(updGo, 12)
        addSpaced(c)
    }

    @Suppress("DEPRECATION")
    private fun pickFirmware() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
        try { startActivityForResult(i, 10) } catch (e: Exception) { toast("No file picker on this phone") }
    }

    @Deprecated("Activity result, plain Activity")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 10 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        try {
            var name = "firmware"
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cur ->
                if (cur.moveToFirst()) name = cur.getString(0) ?: name
            }
            val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalArgumentException("Couldn't read that file.")
            if (bytes.size > 8_000_000) throw IllegalArgumentException("That file is far too big to be radio firmware.")
            val img = Ota.load(name, bytes)
            Bridge.otaImage = img
            Bridge.otaFileName = name
            Bridge.ota(if (Bridge.radioVer == img.version) "The radio already has ${img.version} (you can still send it again)."
                       else "Ready: about ${Math.ceil(img.pages * 1.4 / 60).toInt()} minutes.")
            if (Bridge.otaWaiting != null && BridgeService.running)
                startService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACT_OTA_RESUME))
        } catch (e: Exception) {
            Bridge.otaImage = null
            Bridge.ota(e.message ?: "Couldn't use that file.", true)
        }
        refresh()
    }

    /** Two taps within 4 seconds, like the Link page, so it isn't started by accident. */
    private fun startUpdate() {
        val img = Bridge.otaImage ?: return toast("Choose a firmware file first")
        if (!BridgeService.running || Bridge.linkState != 2) return toast("Tap START and wait for RADIO linked first")
        if (Bridge.otaState == "starting" || Bridge.otaState == "running") return
        val now = System.currentTimeMillis()
        if (now - updArmed > 4000) {
            updArmed = now
            toast("Tap again to put firmware ${img.version} on the radio")
            refresh()
            updGo.postDelayed({ refresh() }, 4100)
            return
        }
        updArmed = 0
        startService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACT_OTA))
    }

    private fun drawUpdate() {
        updRadio.put(if (Bridge.linkState == 2 || Bridge.radioVer.isNotEmpty()) (if (Bridge.radioVer.isNotEmpty()) "firmware ${Bridge.radioVer}" else "linked") else "not linked")
        val img = Bridge.otaImage
        updFile.put(img?.let { "firmware ${it.version} · " + String.format(java.util.Locale.US, "%,d", it.bytes.size) + " bytes" } ?: "none chosen")
        updBar.progress = (Bridge.otaProgress * 1000).toInt()
        updState.put(Bridge.otaMsg)
        updState.ink(if (Bridge.otaBad) C.RED else C.TEXT)
        val busy = Bridge.otaState == "starting" || Bridge.otaState == "running"
        val armed = System.currentTimeMillis() - updArmed < 4000
        updGo.put(when { busy -> "UPDATING…"; armed -> "TAP AGAIN TO START"; else -> "START UPDATE" })
        updGo.background = box(if (armed) 0xFF5A1D1D.toInt() else C.BOX, if (armed) C.RED else C.BOX_LINE, 6)
        updGo.alpha = if (img == null || busy || Bridge.linkState != 2) 0.4f else 1f
    }

    // ---------------------------------------------------------------- settings page
    private fun settingsPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val c = card()
        c.addView(heading("Settings"))
        c.addSpaced(label("Your callsign · sent with every text"), 16)
        callIn = field("N0CALL", prefs.callsign, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS)
        c.addSpaced(callIn, 6)
        c.addSpaced(label("Radio Bluetooth name"), 14)
        radioIn = field("walkie-talkie", prefs.radioName); c.addSpaced(radioIn, 6)
        c.addSpaced(label("Position beacon · minutes · 0 = off"), 14)
        beaconIn = field("5", prefs.beaconMin.toString(), InputType.TYPE_CLASS_NUMBER); c.addSpaced(beaconIn, 6)
        c.addSpaced(label("ATAK input · host:port · UDP"), 14)
        targetIn = field("127.0.0.1:4242", "${prefs.cotHost}:${prefs.cotPort}"); c.addSpaced(targetIn, 6)
        meshBox = CheckBox(this@MainActivity).apply {
            text = "Share RF users with the whole mesh (SA 239.2.3.1:6969, chat 224.10.10.1:17012)"
            setTextColor(C.TEXT); textSize = 14f; isChecked = prefs.meshShare
            buttonTintList = ColorStateList.valueOf(C.GREEN)
        }
        c.addSpaced(meshBox, 14)
        val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(boxButton("Save") { if (save()) { toast("Saved"); menuAction(5) } }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { rightMargin = px(5) })
        row.addView(boxButton("Back") { menuAction(5) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { leftMargin = px(5) })
        c.addSpaced(row, 18)
        addSpaced(c)
    }

    // ---------------------------------------------------------------- actions
    /** Settings into storage; false if something is wrong. */
    private fun save(): Boolean {
        val call = Protocol.cleanCall(callIn.text.toString())
        if (call.length < 3) { toast("Enter your callsign in Settings first"); menuAction(3); return false }
        val parts = targetIn.text.toString().trim().split(':')
        val port = parts.getOrNull(1)?.toIntOrNull()
        if (parts.size != 2 || parts[0].isBlank() || port == null || port !in 1..65535) {
            toast("ATAK input must look like 127.0.0.1:4242"); menuAction(3); return false
        }
        val changed = call != prefs.callsign || parts[0].trim() != prefs.cotHost || port != prefs.cotPort ||
            meshBox.isChecked != prefs.meshShare || radioIn.text.toString().trim() != prefs.radioName
        prefs.callsign = call
        callIn.setText(call)
        prefs.radioName = radioIn.text.toString().trim().ifEmpty { "walkie-talkie" }
        prefs.beaconMin = (beaconIn.text.toString().toIntOrNull() ?: 5).coerceIn(0, 120)
        prefs.cotHost = parts[0].trim()
        prefs.cotPort = port
        prefs.meshShare = meshBox.isChecked
        if (changed && BridgeService.running) toast("Saved. Tap STOP then START to use the new settings.")
        refresh()
        return true
    }

    private fun startBridge() {
        if (!save()) return
        val missing = missing(true)
        if (missing.isNotEmpty()) requestPermissions(missing, 1) else launch()
    }

    private fun stopBridge() {
        startService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACT_STOP))
    }

    private fun sendPosition() {
        if (!BridgeService.running) { toast("Tap START first"); return }
        startService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACT_POS))
    }

    private fun sendMessage() {
        val t = msgIn.text.toString().trim()
        if (t.isEmpty()) return
        if (!BridgeService.running) { toast("Tap START first"); return }
        sendText(t)
        msgIn.setText("")
    }

    private fun sendText(t: String) {
        startService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACT_MSG).putExtra(BridgeService.EXTRA_TEXT, t))
    }

    private fun missing(withOptional: Boolean): Array<String> {
        val l = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 31) {
            l += Manifest.permission.BLUETOOTH_SCAN
            l += Manifest.permission.BLUETOOTH_CONNECT
        }
        if (withOptional && Build.VERSION.SDK_INT >= 33) l += Manifest.permission.POST_NOTIFICATIONS
        return l.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }.toTypedArray()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 2) { if (missing(false).none { it == Manifest.permission.ACCESS_FINE_LOCATION }) testAtak(); return }
        if (missing(false).isEmpty()) launch()
        else toast("The bridge needs Bluetooth and location permission")
    }

    /** Puts a fake RF user about 200 m north of the phone, and one chat line, on this phone's ATAK only.
     *  If they show up, ATAK is reading the bridge. */
    @SuppressLint("MissingPermission")
    private fun testAtak() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 2)
            return
        }
        val lm = getSystemService(LOCATION_SERVICE) as LocationManager
        val loc = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (loc == null) {
            toast("The phone has no location yet. Open ATAK or Maps until it shows where you are, then try again.")
            return
        }
        val out = CotOut { CotOut.Target(prefs.cotHost, prefs.cotPort, false) }
        out.position("TEST", loc.latitude + 0.002, loc.longitude, "(test, not from the radio)")
        out.chat("TEST", "Test message from WaveX TAK Bridge")
        Bridge.add("Test sent to ATAK at ${prefs.cotHost}:${prefs.cotPort}: marker TEST (RF) ~200 m north of you, and a chat line")
        toast("Sent. In ATAK look for TEST (RF) just north of you, and a message in All Chat Rooms.")
    }

    private fun launch() {
        startForegroundService(Intent(this, BridgeService::class.java).setAction(BridgeService.ACT_START))
    }

    // ---------------------------------------------------------------- showing the state
    private fun refresh() {
        val running = BridgeService.running
        actionBtn.put(if (running) "STOP" else "START")
        titleView.put(prefs.callsign.ifEmpty { "NO CALLSIGN" })

        val state = if (running) Bridge.linkState else 0
        val color = when (state) { 2 -> C.GREEN; 1 -> C.ORANGE; else -> C.RED }
        setDot(radioDot, color)
        setDot(linkDot, color)
        radioChip.put(when (state) { 2 -> "linked"; 1 -> "searching"; else -> "off" })
        setDot(atakDot, if (running) C.GREEN else C.DIM)
        atakChip.put(if (prefs.meshShare) "udp ${prefs.cotPort} + mesh" else "udp ${prefs.cotPort}")

        if (page == "Status") {
        linkHead.put(when (state) {
            2 -> Bridge.status.replace("Connected · ", "Radio linked — ")
            1 -> Bridge.status
            else -> "Bridge stopped — tap START"
        })
        linkDetail.put(if (running && Bridge.radio.isNotEmpty()) Bridge.radio else "Looks for \"${prefs.radioName}\" over Bluetooth")

        setDot(trafficDot, if (Bridge.heard > 0) C.GREEN else C.DIM)
        trafficHead.put(when {
            !running -> "Not running"
            Bridge.heard == 0 -> "Listening — nothing heard yet"
            else -> "Heard ${Bridge.heard} · sent ${Bridge.sent}"
        })
        trafficDetail.put(if (Bridge.lastHeard.isNotEmpty()) "last: ${Bridge.lastHeard}" else "sent ${Bridge.sent} · beacon every ${prefs.beaconMin} min")
        }

        val st = if (state == 2) Bridge.st else null
        val f = st?.let { if (it.mode == "F") String.format(java.util.Locale.US, "%.1f", it.hz / 1e6) else String.format(java.util.Locale.US, "%.4f", it.hz / 1e6) } ?: "—.————"
        if (page == "Tune") tuneFreq.put(f)
        if (page == "Remote") {
        remoteFreq.put(f)
        remoteFreq.ink(if (st?.tx == true) C.RED else if (st?.open == true) C.GREEN else C.TEXT)
        remoteLine.put(st?.let {
            listOf(it.name.takeIf { n -> n.isNotEmpty() && n != "VFO" }, it.modeText.ifEmpty { null },
                if (it.tx) "TX" else if (it.open) "RX" else null,
                it.sql?.let { q -> if (q == 0) "SQL open" else "SQL $q" },
                it.screenName.takeIf { n -> n.isNotEmpty() }?.let { n -> "screen: $n" }).filterNotNull().joinToString(" · ")
        } ?: if (running) "Waiting for the radio…" else "Tap START to control the radio")

        val lvl = st?.level ?: 0
        meter.setLevel(lvl)
        meter.open = st?.open == true
        spark.update()
        sUnits.put(if (st?.mode == "F") "—" else Meter.sText(lvl))
        dbmText.put(if (st == null) "— dBm" else if (st.mode == "F") "FM broadcast" else "${Meter.dBm(lvl)} dBm")
        peakText.put("peak " + meter.peakText())
        drawTags(st)
        }
        val favKey = st?.hz ?: 0L
        if (page == "Tune" && favKey != lastFavHz) { lastFavHz = favKey; drawFavs() }
        if (page == "Update") drawUpdate()
        if (page == "Channels") drawChannels()
        if (page == "Messages") drawChat()
        if (page == "Console") logView.put(Bridge.text().ifEmpty { "Nothing yet." })
    }

    override fun onResume() {
        super.onResume()
        Bridge.listener = { refresh() }
        Bridge.uiVisible = true
        intent?.getStringExtra("page")?.let { if (pages.containsKey(it)) page = it; intent.removeExtra("page") }
        show(page)
    }

    override fun onPause() {
        Bridge.listener = null
        Bridge.uiVisible = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onBackPressed() {
        if (page != "Status" || menuPanel.visibility == View.VISIBLE) show("Status")
        else super.onBackPressed()
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
