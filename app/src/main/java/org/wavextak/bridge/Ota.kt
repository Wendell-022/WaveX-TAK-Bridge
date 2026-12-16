package org.wavextak.bridge

import java.util.Base64
import java.util.zip.CRC32

/**
 * Firmware update over Bluetooth, the same protocol as the Link page (WaveX docs/BLUETOOTH.md):
 *  1. send U<length>,<CRC32 of the whole image, 8 hex digits>; the radio answers OK
 *  2. the radio asks for pages: N + 3 hex digits
 *  3. each page goes back as A5 5A, page number (2 bytes LE), 1024 bytes (padded with FF), CRC32 of those 1024 (4 bytes LE)
 *  4. after the last page: D = done (it restarts on the new firmware), E = the whole image failed its check (it starts again)
 * The radio's loader is never erased, so a broken update can always be finished with the cable flasher.
 */
object Ota {
    const val PAGE = 1024
    /** ms per 20-byte write: the Bluetooth chip passes about 960 bytes a second on to the radio. */
    const val PACE_MS = 24L

    class Image(val bytes: ByteArray, val version: String) {
        val crc: Long = crc32(bytes, 0, bytes.size)
        val pages: Int = (bytes.size + PAGE - 1) / PAGE
        val startCommand: String get() = "U${bytes.size},${String.format("%08X", crc)}"
    }

    fun crc32(b: ByteArray, from: Int, to: Int): Long = CRC32().apply { update(b, from, to - from) }.value

    /** CRC-16/XMODEM, the check the uv32-fw.html file carries for its program. */
    fun crc16x(b: ByteArray): Int {
        var c = 0
        for (x in b) {
            c = c xor ((x.toInt() and 0xFF) shl 8)
            repeat(8) { c = if (c and 0x8000 != 0) ((c shl 1) xor 0x1021) and 0xFFFF else (c shl 1) and 0xFFFF }
        }
        return c
    }

    private val programRe = Regex("const PROGRAM = \\{ b64: \"([A-Za-z0-9+/=]+)\", len: (\\d+), crc: 0x([0-9A-Fa-f]{4})")
    private val versionRe = Regex("UV-?32 fw (\\d+\\.\\d+[a-z]?)")

    /** A .bin, or the uv32-fw.html WaveX publishes with each version. Throws with a plain message if it isn't UV-32 firmware. */
    fun load(name: String, data: ByteArray): Image {
        val img: ByteArray = if (name.endsWith(".bin", ignoreCase = true)) data else {
            val m = programRe.find(String(data, Charsets.UTF_8)) ?: throw IllegalArgumentException("There is no radio firmware inside that file.")
            val bytes = Base64.getDecoder().decode(m.groupValues[1])
            if (bytes.size != m.groupValues[2].toInt() || crc16x(bytes) != m.groupValues[3].toInt(16))
                throw IllegalArgumentException("The firmware inside that file is damaged.")
            bytes
        }
        val sp = (img.getOrElse(0) { 0 }.toLong() and 0xFF) or ((img.getOrElse(1) { 0 }.toLong() and 0xFF) shl 8) or
            ((img.getOrElse(2) { 0 }.toLong() and 0xFF) shl 16) or ((img.getOrElse(3) { 0 }.toLong() and 0xFF) shl 24)
        val ver = versionRe.find(String(img, 0, minOf(img.size, 200_000), Charsets.ISO_8859_1))?.groupValues?.get(1).orEmpty()
        if (img.size < 4096 || img.size > 0x1E000 || (sp and 0x2FFE0000L) != 0x20000000L || ver.isEmpty())
            throw IllegalArgumentException("That is not UV-32 firmware.")
        return Image(img, ver)
    }

    /** The 1032-byte answer to the radio's request for page pg. */
    fun frame(img: Image, pg: Int): ByteArray {
        val f = ByteArray(PAGE + 8)
        f[0] = 0xA5.toByte(); f[1] = 0x5A
        f[2] = (pg and 0xFF).toByte(); f[3] = (pg shr 8 and 0xFF).toByte()
        java.util.Arrays.fill(f, 4, 4 + PAGE, 0xFF.toByte())
        val from = pg * PAGE
        val n = minOf(PAGE, img.bytes.size - from)
        if (n > 0) System.arraycopy(img.bytes, from, f, 4, n)
        val c = crc32(f, 4, 4 + PAGE)
        for (i in 0 until 4) f[PAGE + 4 + i] = (c shr (8 * i) and 0xFF).toByte()
        return f
    }

    /** "N01F" from the radio: it wants page 0x01F. */
    fun pageRequest(line: String): Int? =
        if (line.length == 4 && line[0] == 'N' && line.substring(1).all { it in '0'..'9' || it in 'A'..'F' }) line.substring(1).toInt(16) else null

    /** "9.0" or "8.5e" as a comparable number; Bluetooth updates need 6.3 or later on the radio. */
    fun versionNumber(v: String): Double = Regex("^(\\d+\\.\\d+)").find(v)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
}
