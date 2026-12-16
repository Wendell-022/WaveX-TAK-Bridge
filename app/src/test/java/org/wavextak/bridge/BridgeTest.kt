package org.wavextak.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import javax.xml.parsers.DocumentBuilderFactory

class BridgeTest {

    // ------------------------------------------------------------------ texts on the air
    @Test fun plainWaveXPositionParses() {
        // Exactly what WaveX sends for "where I am" (OK in Messages with nothing typed): 22 characters.
        val t = "@+010.12345,-020.12345"
        assertEquals(22, t.length)
        assertEquals(Protocol.In.Pos(null, 10.12345, -20.12345), Protocol.parse(t))
    }

    @Test fun ourPositionRoundTrips() {
        val t = Protocol.posText("N0CALL", 10.123456, -20.5)
        assertEquals("N0CALL@+010.12346,-020.50000", t)
        assertEquals(Protocol.In.Pos("N0CALL", 10.12346, -20.5), Protocol.parse(t))
    }

    @Test fun positionOtherHemispheresAndThreeDigitLongitude() {
        val t = Protocol.posText("VK2XYZ", -33.8688, 151.2093)
        assertEquals("VK2XYZ@-033.86880,+151.20930", t)
        assertEquals(Protocol.In.Pos("VK2XYZ", -33.8688, 151.2093), Protocol.parse(t))
    }

    @Test fun longestPositionFitsInOneText() {
        val call = Protocol.cleanCall("ABCDEFGHIJKLMNOP")           // cut to 12
        assertEquals(12, call.length)
        assertTrue(Protocol.posText(call, -89.99999, -179.99999).length <= 50)
    }

    @Test fun lowercaseCallsignIsUppercased() {
        assertEquals(Protocol.In.Pos("N0CALL", 1.0, 2.0), Protocol.parse("n0call@+001.00000,+002.00000"))
    }

    @Test fun impossibleCoordinatesAreJustText() {
        assertTrue(Protocol.parse("@+095.00000,+002.00000") is Protocol.In.Chat)
    }

    @Test fun chatFormats() {
        assertEquals(Protocol.In.Chat("N0CALL", "on my way"), Protocol.parse("N0CALL: on my way"))
        assertEquals(Protocol.In.Chat("N0CALL", "no space"), Protocol.parse("N0CALL:no space"))
        assertEquals(Protocol.In.Chat(null, "hello from a plain radio"), Protocol.parse("hello from a plain radio"))
        assertEquals(Protocol.In.Ping, Protocol.parse("PING 007"))
    }

    @Test fun outgoingChatIsCleanAndShort() {
        assertEquals("N0CALL: caf? ok", Protocol.chatText("N0CALL", "  café ok "))
        val long = Protocol.chatText("N0CALL", "x".repeat(80))
        assertEquals(50, long.length)
        assertTrue(long.startsWith("N0CALL: x"))
    }

    @Test fun callsignCleaning() {
        assertEquals("N0CALL/P", Protocol.cleanCall(" n0call/p! "))
        assertEquals("", Protocol.cleanCall("ñ"))
    }

    // ------------------------------------------------------------------ the radio's status line
    @Test fun statusLineCapturedFromARadio() {
        // A real line from the Link console (channel renamed), radio with no GPS fix.
        val st = RadioStatus.parse("S;462625000;GMRS 18;0;0;0;90;;C;53;89;1;0;0;0")!!
        assertEquals(462625000L, st.hz)
        assertEquals("462.6250 MHz", st.freq)
        assertEquals("GMRS 18", st.name)
        assertEquals(90, st.battery)
        assertNull(st.lat)
        assertFalse(st.tx)
    }

    @Test fun statusLineWithGps() {
        val st = RadioStatus.parse("S;146520000;VFO;3;1;1;55;1012345,-2012345;V;0;80;1;0;0;0")!!
        assertEquals(10.12345, st.lat!!, 1e-9)
        assertEquals(-20.12345, st.lon!!, 1e-9)
        assertTrue(st.tx)
    }

    @Test fun statusLineModeChannelAndScreen() {
        val st = RadioStatus.parse("S;462625000;GMRS 18;0;0;0;90;;C;53;89;1;0;0;10")!!
        assertEquals("CH 53", st.modeText)
        assertEquals(1, st.sql)
        assertEquals("Messages", st.screenName)
        assertEquals("", RadioStatus.parse("S;462625000;GMRS 18;0;0;0;90;")!!.screenName)   // older firmware: no screen field
    }

    @Test fun channelLines() {
        assertEquals(Channel(52, 53, 462625000L, "GMRS 18", false), Channel.parse("c;52;53;462625000;GMRS 18;0"))
        assertEquals(true, Channel.parse("c;3;4;162550000;NOAA 1;2")!!.rxOnly)
        assertNull(Channel.parse("c;more;5"))
        assertNull(Channel.parse("cS;462625000;GMRS 18;0;0;0;90"))    // the garbled line seen over Bluetooth
    }

    @Test fun notAStatusLine() {
        assertNull(RadioStatus.parse("#UV32 fw 9.0"))
        assertNull(RadioStatus.parse("S;junk"))
    }

    // ------------------------------------------------------------------ Bluetooth pieces into lines
    @Test fun helloSplitAcrossTwoNotifications() {
        // The exact two pieces in the Link console: "#UV32 fw 9.0 Bluetoo" then "th\r\n".
        val b = LineBuffer()
        assertEquals(emptyList<String>(), b.feed("#UV32 fw 9.0 Bluetoo"))
        assertEquals(listOf("#UV32 fw 9.0 Bluetooth"), b.feed("th\r\n"))
    }

    @Test fun severalLinesInOnePieceAndJunkDropped() {
        val b = LineBuffer()
        val got = b.feed("OK\r\nÿ\u0003junk\r\nRN0CALL: hi\r\nK\r\nS;4626")
        assertEquals(listOf("OK", "RN0CALL: hi", "K"), got)
        assertEquals(listOf("S;462625000;GMRS 18"), b.feed("25000;GMRS 18\n"))
    }

    // ------------------------------------------------------------------ sending one text at a time
    @Test fun txWaitsForLinkThenGoesOneAtATime() {
        val sent = ArrayList<String>()
        val q = TxQueue({ sent += it }, { })
        q.add("A", ready = false, now = 0)
        assertEquals(emptyList<String>(), sent)                // link not ready: held
        q.tick(ready = true, now = 1_000)
        assertEquals(listOf("TA"), sent)
        q.add("B", ready = true, now = 2_000)
        assertEquals(listOf("TA"), sent)                       // radio still busy with A
        q.done(ready = true, now = 3_000)                      // K, X or ERR for A
        assertEquals(listOf("TA", "TB"), sent)
    }

    @Test fun txGivesUpOnSilentRadio() {
        val sent = ArrayList<String>()
        val q = TxQueue({ sent += it }, { })
        q.add("A", true, 0); q.add("B", true, 0)
        q.tick(true, 19_000)
        assertEquals(listOf("TA"), sent)
        q.tick(true, 20_001)
        assertEquals(listOf("TA", "TB"), sent)
    }

    @Test fun txDropsOldestWhenBacklogged() {
        val sent = ArrayList<String>()
        val q = TxQueue({ sent += it }, { })
        for (i in 1..7) q.add("P$i", ready = false, now = 0)
        assertEquals(5, q.size)
        q.tick(true, 0)
        assertEquals(listOf("TP3"), sent)
    }

    // ------------------------------------------------------------------ what ATAK receives
    private fun xml(s: String): Element =
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(ByteArrayInputStream(s.toByteArray())).documentElement

    private fun Element.child(name: String): Element = getElementsByTagName(name).item(0) as Element

    @Test fun positionMarker() {
        val e = xml(CotXml.position("N0CALL", 10.12345, -20.12345, "462.6250 MHz", now = 1_765_900_000_000))
        assertEquals("event", e.tagName)
        assertEquals("a-f-G-U-C", e.getAttribute("type"))
        assertEquals("WAVEX-N0CALL", e.getAttribute("uid"))
        assertEquals("10.123450", e.child("point").getAttribute("lat"))
        assertEquals("-20.123450", e.child("point").getAttribute("lon"))
        assertEquals("N0CALL (RF)", e.child("contact").getAttribute("callsign"))
        assertTrue(e.getAttribute("stale") > e.getAttribute("time"))
    }

    @Test fun anonymousPositionMarker() {
        val e = xml(CotXml.position(null, 1.0, 2.0, ""))
        assertEquals("WAVEX-UNKNOWN", e.getAttribute("uid"))
        assertEquals("WaveX radio (RF)", e.child("contact").getAttribute("callsign"))
    }

    @Test fun geoChatMessageWithAwkwardCharacters() {
        val e = xml(CotXml.chat("N0CALL", "meet <here> & \"now\"", now = 1_765_900_000_000))
        assertEquals("b-t-f", e.getAttribute("type"))
        val chat = e.child("__chat")
        assertEquals("All Chat Rooms", chat.getAttribute("chatroom"))
        assertEquals("N0CALL (RF)", chat.getAttribute("senderCallsign"))
        assertEquals("meet <here> & \"now\"", e.child("remarks").textContent)
        assertEquals(chat.getAttribute("messageId"), e.getAttribute("uid").substringAfterLast('.'))
    }

    @Test fun twoBridgesHearingTheSameTextMakeOneMessage() {
        val a = xml(CotXml.chat("N0CALL", "hi", now = 1_765_900_000_000)).child("__chat").getAttribute("messageId")
        val b = xml(CotXml.chat("N0CALL", "hi", now = 1_765_900_010_000)).child("__chat").getAttribute("messageId")
        val later = xml(CotXml.chat("N0CALL", "hi", now = 1_765_900_090_000)).child("__chat").getAttribute("messageId")
        assertEquals(a, b)                  // same half-minute: same ID, ATAK shows it once
        assertNotEquals(a, later)           // the same words a minute later are a new message
    }

    @Test fun cotReallyArrivesOverUdp() {
        DatagramSocket(0, InetAddress.getByName("127.0.0.1")).use { atak ->
            atak.soTimeout = 3_000
            val out = CotOut { CotOut.Target("127.0.0.1", atak.localPort, false) }
            out.position("N0CALL", 10.0, -20.0, "462.6250 MHz")
            val p = DatagramPacket(ByteArray(4096), 4096)
            atak.receive(p)
            val e = xml(String(p.data, 0, p.length))
            assertEquals("WAVEX-N0CALL", e.getAttribute("uid"))
        }
    }

    // ------------------------------------------------------------------ radio text in, ATAK out
    @Test fun endToEndFromRadioBytesToAtakXml() {
        val b = LineBuffer()
        val lines = b.feed("RN0CALL@+010.1") + b.feed("2345,-020.12345\r\nRN0CALL: on my way\r\n")
        val texts = lines.filter { it.startsWith("R") }.map { it.substring(1) }
        val p = Protocol.parse(texts[0]) as Protocol.In.Pos
        val c = Protocol.parse(texts[1]) as Protocol.In.Chat
        assertEquals("N0CALL (RF)", xml(CotXml.position(p.call, p.lat, p.lon, "")).child("contact").getAttribute("callsign"))
        assertEquals("on my way", xml(CotXml.chat(c.call, c.text)).child("remarks").textContent)
    }

    // ------------------------------------------------------------------ S-meter scale (same as the Link page)
    @Test fun sMeterScale() {
        assertEquals("S0", Meter.sText(30))
        assertEquals("S1", Meter.sText(38))
        assertEquals("S9", Meter.sText(134))
        assertEquals("S9+20", Meter.sText(174))
        assertEquals(-73, Meter.dBm(134))
        assertEquals(140f, Meter.angle(0f), 0.001f)
        assertEquals(80f, Meter.angle(134f), 0.001f)
        assertEquals(40f, Meter.angle(254f), 0.001f)
        assertEquals(40f, Meter.angle(400f), 0.001f)       // pinned at full scale
    }

    @Test fun levelFallsBackToBarsOnOlderFirmware() {
        assertEquals(62, RadioStatus.parse("S;146520000;VFO;3;1;0;80;;V")!!.level)
        assertEquals(89, RadioStatus.parse("S;462625000;GMRS 18;0;0;0;90;;C;53;89;1;0;0;0")!!.level)
        assertEquals(0, RadioStatus.parse("S;101100000;FM radio;5;0;0;80;;F;0;120")!!.level)
    }

    // ------------------------------------------------------------------ firmware update over Bluetooth
    private fun fakeFirmware(size: Int): ByteArray {
        val b = ByteArray(size) { (it * 7).toByte() }
        b[0] = 0x00; b[1] = 0x50; b[2] = 0x00; b[3] = 0x20                 // stack pointer 0x20005000
        "UV32 fw 9.9".toByteArray().copyInto(b, 100)
        return b
    }

    @Test fun checksumsMatchTheStandardVectors() {
        assertEquals(0xCBF43926L, Ota.crc32("123456789".toByteArray(), 0, 9))   // zlib / PNG CRC32
        assertEquals(0x31C3, Ota.crc16x("123456789".toByteArray()))              // CRC-16/XMODEM
    }

    @Test fun binFirmwareLoadsAndFramesLikeLink() {
        val img = Ota.load("wavex.bin", fakeFirmware(5000))
        assertEquals("9.9", img.version)
        assertEquals(5, img.pages)
        assertTrue(img.startCommand.matches(Regex("U5000,[0-9A-F]{8}")))
        val last = Ota.frame(img, 4)
        assertEquals(1032, last.size)
        assertEquals(0xA5.toByte(), last[0]); assertEquals(0x5A.toByte(), last[1])
        assertEquals(4.toByte(), last[2]); assertEquals(0.toByte(), last[3])
        assertEquals(0xFF.toByte(), last[4 + 5000 - 4096])                       // padding after the image
        val c = Ota.crc32(last, 4, 1028)
        assertEquals(c, (last[1028].toLong() and 0xFF) or ((last[1029].toLong() and 0xFF) shl 8) or
            ((last[1030].toLong() and 0xFF) shl 16) or ((last[1031].toLong() and 0xFF) shl 24))
        assertEquals(0x101, Ota.frame(img, 0x101).let { (it[2].toInt() and 0xFF) or ((it[3].toInt() and 0xFF) shl 8) })
    }

    @Test fun htmlFirmwareFileLoads() {
        val bytes = fakeFirmware(6000)
        val b64 = java.util.Base64.getEncoder().encodeToString(bytes)
        val html = "<script>const PROGRAM = { b64: \"$b64\", len: 6000, crc: 0x${"%04X".format(Ota.crc16x(bytes))} };</script>"
        assertEquals("9.9", Ota.load("uv32-fw.html", html.toByteArray()).version)
        val damaged = html.replace("len: 6000", "len: 6001")
        try { Ota.load("uv32-fw.html", damaged.toByteArray()); org.junit.Assert.fail() } catch (e: IllegalArgumentException) {
            assertEquals("The firmware inside that file is damaged.", e.message)
        }
    }

    @Test fun notFirmwareIsRefused() {
        for ((name, data) in listOf("photo.bin" to ByteArray(9000), "notes.html" to "hello".toByteArray(),
                                    "huge.bin" to fakeFirmware(0x1E001))) {
            try { Ota.load(name, data); org.junit.Assert.fail(name) } catch (e: IllegalArgumentException) { }
        }
    }

    @Test fun pageRequestsAndVersions() {
        assertEquals(0x01F, Ota.pageRequest("N01F"))
        assertEquals(0, Ota.pageRequest("N000"))
        assertNull(Ota.pageRequest("N01"))
        assertNull(Ota.pageRequest("Nwalkie"))
        assertNull(Ota.pageRequest("N01g"))
        assertEquals(9.0, Ota.versionNumber("9.0"), 0.0)
        assertEquals(8.5, Ota.versionNumber("8.5e"), 0.0)
        assertTrue(Ota.versionNumber("6.2") < 6.3)
    }
}
