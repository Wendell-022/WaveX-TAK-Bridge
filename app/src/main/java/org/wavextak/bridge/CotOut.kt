package org.wavextak.bridge

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.Executors

/** Builds the Cursor-on-Target XML that ATAK understands. Plain functions, so they can be tested. */
object CotXml {

    private fun iso(t: Long): String {
        val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        f.timeZone = TimeZone.getTimeZone("UTC")
        return f.format(Date(t))
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    private fun num(v: Double) = String.format(Locale.US, "%.6f", v)

    /** A map marker for a radio user. Same callsign = same marker, so it moves instead of multiplying. */
    fun position(call: String?, lat: Double, lon: Double, freq: String, now: Long = System.currentTimeMillis()): String {
        val uid = "WAVEX-" + (call ?: "UNKNOWN")
        val label = if (call != null) "$call (RF)" else "WaveX radio (RF)"
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<event version=\"2.0\" uid=\"${esc(uid)}\" type=\"a-f-G-U-C\" how=\"m-g\" " +
            "time=\"${iso(now)}\" start=\"${iso(now)}\" stale=\"${iso(now + 15 * 60_000L)}\">" +
            "<point lat=\"${num(lat)}\" lon=\"${num(lon)}\" hae=\"9999999.0\" ce=\"30.0\" le=\"9999999.0\"/>" +
            "<detail><contact callsign=\"${esc(label)}\"/>" +
            "<__group name=\"Cyan\" role=\"Team Member\"/>" +
            "<remarks>${esc("Heard on WaveX RF $freq")}</remarks></detail></event>"
    }

    /** A GeoChat message in All Chat Rooms. The message ID is derived from the text and the half-minute,
     *  so two bridges that hear the same RF text make the same ID and ATAK shows it once. */
    fun chat(call: String?, text: String, now: Long = System.currentTimeMillis()): String {
        val sender = if (call != null) "$call (RF)" else "WaveX RF"
        val uid = "WAVEX-" + (call ?: "UNKNOWN")
        val room = "All Chat Rooms"
        val msgId = UUID.nameUUIDFromBytes("$sender|$text|${now / 30_000L}".toByteArray()).toString()
        return "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
            "<event version=\"2.0\" uid=\"GeoChat.${esc(uid)}.$room.$msgId\" type=\"b-t-f\" how=\"h-g-i-g-o\" " +
            "time=\"${iso(now)}\" start=\"${iso(now)}\" stale=\"${iso(now + 24 * 3_600_000L)}\">" +
            "<point lat=\"0.0\" lon=\"0.0\" hae=\"9999999.0\" ce=\"9999999.0\" le=\"9999999.0\"/>" +
            "<detail><__chat parent=\"RootContactGroup\" groupOwner=\"false\" messageId=\"$msgId\" " +
            "chatroom=\"$room\" id=\"$room\" senderCallsign=\"${esc(sender)}\">" +
            "<chatgrp uid0=\"${esc(uid)}\" uid1=\"$room\" id=\"$room\"/></__chat>" +
            "<link uid=\"${esc(uid)}\" type=\"a-f-G-U-C\" relation=\"p-p\"/>" +
            "<remarks source=\"BAO.F.ATAK.${esc(uid)}\" to=\"$room\" time=\"${iso(now)}\">${esc(text)}</remarks>" +
            "</detail></event>"
    }
}

/** Sends CoT to ATAK over UDP: to the input on this phone, and to the mesh multicast if asked. */
class CotOut(private val target: () -> Target) {
    data class Target(val host: String, val port: Int, val mesh: Boolean)

    private val exec = Executors.newSingleThreadExecutor()

    fun position(call: String?, lat: Double, lon: Double, freq: String) = send(CotXml.position(call, lat, lon, freq), sa = true)

    fun chat(call: String?, text: String) = send(CotXml.chat(call, text), sa = false)

    private fun send(xml: String, sa: Boolean) {
        val (host, port, mesh) = target()
        exec.execute {
            val data = xml.toByteArray(Charsets.UTF_8)
            try {
                DatagramSocket().use { s ->
                    s.send(DatagramPacket(data, data.size, InetAddress.getByName(host), port))
                    if (mesh) {
                        val group = if (sa) "239.2.3.1" else "224.10.10.1"
                        val gport = if (sa) 6969 else 17012
                        s.send(DatagramPacket(data, data.size, InetAddress.getByName(group), gport))
                    }
                }
            } catch (e: Exception) {
                Bridge.add("CoT send failed: ${e.message}")
            }
        }
    }
}
