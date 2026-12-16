package org.wavextak.bridge

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.UUID

/**
 * Bluetooth LE link to a UV-32 running WaveX (HM-10 style module: service FFE0, characteristic FFE1
 * for both directions). Lines of ASCII ending in a newline, written 20 bytes at a time.
 * Everything here runs on the main thread; Bluetooth callbacks are posted onto it.
 */
@SuppressLint("MissingPermission")
class RadioLink(
    private val ctx: Context,
    private val name: String,
    private val onLine: (String) -> Unit,
    private val onState: (String) -> Unit,
) {
    companion object {
        val SERVICE: UUID = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        val CHAR: UUID = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val h = Handler(Looper.getMainLooper())
    private val adapter: BluetoothAdapter? =
        (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
    private var gatt: BluetoothGatt? = null
    private var chr: BluetoothGattCharacteristic? = null
    private class Chunk(val bytes: ByteArray, val paceMs: Long)
    private val q = ArrayDeque<Chunk>()
    private var lastPace = 0L
    private var writing = false
    private val lines = LineBuffer()
    private var wanted = false
    private var scanning = false

    /** While a firmware update runs: no status polling, nothing but update pages on the link. */
    @Volatile var updating = false

    /** True once the radio has answered "?" with its firmware line. */
    var ready = false
        private set

    fun start() { wanted = true; scan() }

    fun stop() {
        wanted = false
        ready = false
        h.removeCallbacksAndMessages(null)
        stopScan()
        gatt?.let { it.disconnect(); it.close() }
        gatt = null
        chr = null
        q.clear()
        onState("Stopped")
    }

    fun send(line: String) {
        if (chr == null) return
        enqueue((line + "\n").toByteArray(Charsets.US_ASCII), 0L)
    }

    /** Raw bytes (firmware pages), 20 at a time with a pause after each so the radio's serial side keeps up. */
    fun sendBytes(data: ByteArray, paceMs: Long) {
        if (chr == null) return
        enqueue(data, paceMs)
    }

    /** Forget anything not yet written (an update page the radio no longer wants). */
    fun dropQueued() = q.clear()

    private fun enqueue(data: ByteArray, paceMs: Long) {
        var i = 0
        while (i < data.size) {
            q.addLast(Chunk(data.copyOfRange(i, minOf(i + 20, data.size)), paceMs))
            i += 20
        }
        pump()
    }

    @Suppress("DEPRECATION")
    private fun pump() {
        val g = gatt ?: return
        val c = chr ?: return
        if (writing || q.isEmpty()) return
        writing = true
        c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        val chunk = q.first()
        c.value = chunk.bytes
        if (g.writeCharacteristic(c)) {
            q.removeFirst()
            lastPace = chunk.paceMs
        } else {
            writing = false
            h.postDelayed({ pump() }, 50)
        }
    }

    // ------------------------------------------------------------------ finding the radio
    private val scanCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            h.post {
                if (!scanning) return@post
                stopScan()
                onState("Connecting to ${result.device.name ?: result.device.address}…")
                connect(result.device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            h.post { scanning = false; onState("Bluetooth scan failed ($errorCode)"); retry() }
        }
    }

    private fun scan() {
        if (!wanted || scanning) return
        val a = adapter
        if (a == null || !a.isEnabled) { onState("Bluetooth is off"); retry(); return }
        val scanner = a.bluetoothLeScanner ?: run { retry(); return }
        onState("Looking for \"$name\"… (radio: Settings → Bluetooth → On)")
        scanning = true
        val filter = ScanFilter.Builder().setDeviceName(name).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        try {
            scanner.startScan(listOf(filter), settings, scanCb)
        } catch (e: Exception) {
            scanning = false
            onState("Scan error: ${e.message}")
            retry()
            return
        }
        h.postDelayed({
            if (scanning) { stopScan(); onState("Radio not found yet; trying again"); retry() }
        }, 15_000)
    }

    private fun stopScan() {
        if (!scanning) return
        scanning = false
        try { adapter?.bluetoothLeScanner?.stopScan(scanCb) } catch (_: Exception) { }
    }

    private fun retry() { if (wanted) h.postDelayed({ scan() }, 5_000) }

    private fun connect(d: BluetoothDevice) {
        gatt?.close()
        gatt = d.connectGatt(ctx, false, gattCb, BluetoothDevice.TRANSPORT_LE)
    }

    // ------------------------------------------------------------------ the connection
    private val gattCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            h.post {
                when (newState) {
                    BluetoothProfile.STATE_CONNECTED -> { onState("Connected; reading the radio…"); g.discoverServices() }
                    BluetoothProfile.STATE_DISCONNECTED -> lost(g)
                }
            }
        }

        @Suppress("DEPRECATION")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            h.post {
                val c = g.getService(SERVICE)?.getCharacteristic(CHAR)
                if (c == null) {
                    onState("That device is not the radio (no FFE0/FFE1)")
                    g.disconnect()
                    return@post
                }
                chr = c
                g.setCharacteristicNotification(c, true)
                val d = c.getDescriptor(CCCD)
                if (d != null) {
                    d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    if (!g.writeDescriptor(d)) startProbe()
                } else startProbe()
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            h.post { startProbe() }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            h.post {
                if (lastPace > 0) h.postDelayed({ writing = false; pump() }, lastPace)
                else { writing = false; pump() }
            }
        }

        // The older callback is still called on every Android version, so only this one is used.
        @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            val v = c.value ?: return
            val s = String(v, Charsets.ISO_8859_1)
            h.post { take(s) }
        }
    }

    private fun lost(g: BluetoothGatt) {
        g.close()
        if (gatt === g) gatt = null
        chr = null
        ready = false
        writing = false
        q.clear()
        lines.clear()
        h.removeCallbacks(probe)
        h.removeCallbacks(poll)
        if (wanted) {
            onState("Radio link lost; reconnecting…")
            h.postDelayed({ scan() }, 3_000)
        }
    }

    // Keep sending "?" until the radio answers: WaveX matches its Bluetooth serial speed meanwhile.
    private val probe = object : Runnable {
        override fun run() {
            if (ready || chr == null) return
            send("?")
            h.postDelayed(this, 400)
        }
    }

    private fun startProbe() {
        onState("Matching speed with the radio…")
        ready = false
        h.removeCallbacks(probe)
        h.post(probe)
    }

    // The radio sends its status by itself about twice a second while linked; ask only if it has gone quiet,
    // so the link isn't kept busy while the radio is transmitting.
    private var lastStatusAt = 0L
    private val poll = object : Runnable {
        override fun run() {
            if (!ready) return
            if (!updating && android.os.SystemClock.uptimeMillis() - lastStatusAt > 2_200) send("S")
            h.postDelayed(this, 1_000)
        }
    }

    private fun take(s: String) {
        for (line in lines.feed(s)) {
            if (line.startsWith("S;")) lastStatusAt = android.os.SystemClock.uptimeMillis()
            if (!ready && Ota.pageRequest(line) != null) h.removeCallbacks(probe)   // a radio waiting in its updater: don't probe
            if (!ready && line.startsWith("#UV32 fw")) {
                ready = true
                h.removeCallbacks(probe)
                onState("Connected · " + line.removePrefix("#UV32 ").removeSuffix(" Bluetooth"))
                h.post(poll)
            }
            onLine(line)
        }
    }
}
