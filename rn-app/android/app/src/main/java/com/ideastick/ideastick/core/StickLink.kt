// Keeps the phone paired with the stick and receives audio clips.
//
// The stick sleeps most of the time to save battery, so the link is not a
// permanently open radio connection. Android's "auto connect" waits in the
// background and reconnects within a second or two whenever the stick wakes
// up and advertises. Protocol: firmware/src/main.cpp.
package com.ideastick.ideastick.core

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
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import java.io.ByteArrayOutputStream
import java.util.ArrayDeque
import java.util.UUID

class ReceivedClip(val clipId: Long, val adpcm: ByteArray, val sampleRate: Int, val recordedAt: Long?)

@SuppressLint("MissingPermission")
class StickLink(
    private val ctx: Context,
    /** Saves a complete clip; returns true once it is stored (the stick then deletes its copy). */
    private val onClip: (ReceivedClip) -> Boolean,
    private val onChange: () -> Unit,
) {
    companion object {
        val SERVICE: UUID = UUID.fromString("b5a10000-6a1b-4c8e-9d2f-1d5c0e7a1d00")
        val TX: UUID = UUID.fromString("b5a10001-6a1b-4c8e-9d2f-1d5c0e7a1d00") // stick -> phone
        val RX: UUID = UUID.fromString("b5a10002-6a1b-4c8e-9d2f-1d5c0e7a1d00") // phone -> stick
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        const val PKT_START = 0x01 // u32 clipId, u32 totalBytes, u32 sampleRate, u32 recordedAtUnix
        const val PKT_DATA = 0x02 // u32 offset, bytes...
        const val PKT_END = 0x03 // u32 clipId
        const val PKT_INFO = 0x04 // u8 battery%, u8 charging, u16 pending

        const val CMD_ACK = 0x41 // u32 clipId, u32 nextOffset
        const val CMD_DONE = 0x44 // u32 clipId
        const val CMD_TIME = 0x54 // u32 unix
        const val CMD_STATUS = 0x53 // text

        private const val PREF = "stick_address"

        fun u32(b: ByteArray, o: Int): Long =
            ((b[o].toLong() and 0xff) or ((b[o + 1].toLong() and 0xff) shl 8) or
                ((b[o + 2].toLong() and 0xff) shl 16) or ((b[o + 3].toLong() and 0xff) shl 24))

        fun cmd(c: Int, vararg values: Long): ByteArray {
            val out = ByteArray(1 + 4 * values.size)
            out[0] = c.toByte()
            values.forEachIndexed { i, v ->
                for (k in 0 until 4) out[1 + 4 * i + k] = ((v shr (8 * k)) and 0xff).toByte()
            }
            return out
        }
    }

    // ---- state shown in the app
    @Volatile var state = "off" // off | searching | waiting | connected
    @Volatile var battery: Int? = null
    @Volatile var charging = false
    @Volatile var pendingOnStick = 0
    @Volatile var deviceId: String? = null
    @Volatile var lastError: String? = null
    @Volatile var receivingClipId: Long? = null
    @Volatile var receivingProgress = 0.0

    private val prefs = ctx.getSharedPreferences("idea_stick", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val manager = ctx.getSystemService(BluetoothManager::class.java)
    private val adapter: BluetoothAdapter? get() = manager?.adapter

    private var gatt: BluetoothGatt? = null
    private var rx: BluetoothGattCharacteristic? = null
    private var scanning = false
    private var started = false

    private class Partial(val total: Long, val sampleRate: Int, val recordedAt: Long) {
        val data = ByteArrayOutputStream()
        val received get() = data.size().toLong()
    }

    private val partials = HashMap<Long, Partial>()
    private var currentClip: Long? = null
    private var sinceAck = 0
    private var lastGapAck = 0L

    // GATT operations must not overlap: writes go through this queue.
    private val writes = ArrayDeque<ByteArray>()
    private var writeBusy = false
    private var writeStartedAt = 0L

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val s = i.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
            if (s == BluetoothAdapter.STATE_ON) main.post { restart() }
            if (s == BluetoothAdapter.STATE_OFF) main.post {
                closeGatt()
                set("waiting")
                lastError = "Bluetooth is off"
            }
        }
    }

    fun start() = main.post {
        if (started) return@post
        started = true
        ctx.registerReceiver(btReceiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED))
        restart()
    }

    private fun restart() {
        deviceId = prefs.getString(PREF, null)
        val id = deviceId
        if (id == null) search() else connect(id)
    }

    /** Forgets the paired stick and searches again. */
    fun repair() = main.post {
        prefs.edit().remove(PREF).apply()
        closeGatt()
        deviceId = null
        started = true
        search()
    }

    // ------------------------------------------------------------ scanning
    private val scanCb = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            main.post { found(result.device) }
        }

        override fun onScanFailed(errorCode: Int) {
            main.post {
                scanning = false
                lastError = "Scan failed ($errorCode)"
                onChange()
                main.postDelayed({ if (deviceId == null) search() }, 10_000)
            }
        }
    }

    private fun search() {
        set("searching")
        val a = adapter
        if (a == null || !a.isEnabled) {
            lastError = "Bluetooth is off"
            onChange()
            return
        }
        if (scanning) return
        try {
            val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE)).build()
            val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build()
            a.bluetoothLeScanner?.startScan(listOf(filter), settings, scanCb)
            scanning = true
        } catch (e: Exception) {
            lastError = "Scan failed: ${e.message}"
            onChange()
        }
    }

    private fun stopScan() {
        if (!scanning) return
        scanning = false
        try {
            adapter?.bluetoothLeScanner?.stopScan(scanCb)
        } catch (_: Exception) {
        }
    }

    private fun found(device: BluetoothDevice) {
        if (deviceId != null && gatt != null) return
        stopScan()
        prefs.edit().putString(PREF, device.address).apply()
        deviceId = device.address
        connect(device.address)
    }

    // ------------------------------------------------------------ connection
    private fun connect(address: String) {
        val a = adapter ?: return
        closeGatt()
        set("waiting")
        if (!a.isEnabled) return
        try {
            val dev = a.getRemoteDevice(address)
            // autoConnect = true keeps a low-power background request open:
            // Android reconnects by itself every time the stick wakes up.
            gatt = dev.connectGatt(ctx, true, gattCb, BluetoothDevice.TRANSPORT_LE)
        } catch (e: Exception) {
            lastError = "Connect failed: ${e.message}"
            onChange()
        }
    }

    private fun closeGatt() {
        try {
            gatt?.disconnect()
            gatt?.close()
        } catch (_: Exception) {
        }
        gatt = null
        rx = null
        writes.clear()
        writeBusy = false
    }

    private val gattCb = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            main.post {
                if (g != gatt) return@post
                if (newState == BluetoothProfile.STATE_CONNECTED) {
                    if (!g.requestMtu(247)) g.discoverServices()
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                    rx = null
                    writes.clear()
                    writeBusy = false
                    receivingClipId = null
                    set("waiting")
                    if (status != BluetoothGatt.GATT_SUCCESS && status != 8 && status != 19) {
                        // Errors such as 133: start a fresh background connection.
                        val id = deviceId
                        if (id != null) main.postDelayed({ if (gatt == g) connect(id) }, 2000)
                    } else {
                        // Re-arm the background auto-connect on the same object.
                        try {
                            g.connect()
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            main.post {
                if (g != gatt) return@post
                try {
                    g.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                } catch (_: Exception) {
                }
                g.discoverServices()
            }
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            main.post {
                if (g != gatt) return@post
                val svc = g.getService(SERVICE)
                val tx = svc?.getCharacteristic(TX)
                val r = svc?.getCharacteristic(RX)
                if (tx == null || r == null) {
                    lastError = "Setup failed: stick service not found"
                    onChange()
                    return@post
                }
                g.setCharacteristicNotification(tx, true)
                val d = tx.getDescriptor(CCCD)
                if (d == null) {
                    ready(g, r)
                    return@post
                }
                val v = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                if (Build.VERSION.SDK_INT >= 33) {
                    g.writeDescriptor(d, v)
                } else {
                    @Suppress("DEPRECATION")
                    d.value = v
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(d)
                }
                pendingRx = r
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main.post {
                val r = pendingRx ?: return@post
                pendingRx = null
                if (g == gatt) ready(g, r)
            }
        }

        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) {
            main.post {
                writeBusy = false
                drain()
            }
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) {
            main.post { onPacket(value) }
        }

        @Deprecated("Android 12 and older")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT >= 33) return
            @Suppress("DEPRECATION")
            val v = c.value?.copyOf() ?: return
            main.post { onPacket(v) }
        }
    }

    private var pendingRx: BluetoothGattCharacteristic? = null

    private fun ready(g: BluetoothGatt, r: BluetoothGattCharacteristic) {
        rx = r
        lastError = null
        set("connected")
        write(cmd(CMD_TIME, System.currentTimeMillis() / 1000))
    }

    // ------------------------------------------------------------ writes
    private fun write(bytes: ByteArray) {
        if (rx == null) return
        writes.add(bytes)
        drain()
    }

    private fun drain() {
        val g = gatt ?: return
        val r = rx ?: return
        if (writeBusy && System.currentTimeMillis() - writeStartedAt < 1000) return
        val next = writes.poll() ?: return
        writeBusy = true
        writeStartedAt = System.currentTimeMillis()
        val ok = try {
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(r, next, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE) ==
                    BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                r.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
                @Suppress("DEPRECATION")
                r.value = next
                @Suppress("DEPRECATION")
                g.writeCharacteristic(r)
            }
        } catch (_: Exception) {
            false
        }
        if (!ok) {
            // Stack busy: retry shortly.
            writes.addFirst(next)
            writeBusy = false
            main.postDelayed({ drain() }, 30)
        }
    }

    /** Shows a short message on the stick's screen. Use "Title|details". */
    fun showOnStick(text: String) = main.post {
        val ascii = text.filter { it in ' '..'~' || it == '|' }.take(180)
        write(byteArrayOf(CMD_STATUS.toByte()) + ascii.toByteArray(Charsets.US_ASCII))
    }

    // ------------------------------------------------------------ packets
    private fun onPacket(p: ByteArray) {
        if (p.isEmpty()) return
        when (p[0].toInt() and 0xff) {
            PKT_START -> {
                if (p.size < 17) return
                val id = u32(p, 1)
                val total = u32(p, 5)
                val rate = u32(p, 9).toInt()
                val at = u32(p, 13)
                val existing = partials[id]
                if (existing == null || existing.total != total) partials[id] = Partial(total, rate, at)
                currentClip = id
                receivingClipId = id
                receivingProgress = partials[id]!!.received.toDouble() / maxOf(1L, total)
                onChange()
                ack(id)
            }
            PKT_DATA -> {
                val id = currentClip ?: return
                if (p.size < 6) return
                val part = partials[id] ?: return
                val offset = u32(p, 1)
                if (offset == part.received) {
                    part.data.write(p, 5, p.size - 5)
                    sinceAck++
                    val done = part.received >= part.total
                    if (sinceAck >= 4 || done) ack(id)
                    receivingProgress = part.received.toDouble() / maxOf(1L, part.total)
                    if (sinceAck == 0) onChange()
                } else if (offset > part.received) {
                    // A packet went missing: ask the stick to go back (at most every 150 ms).
                    val now = System.currentTimeMillis()
                    if (now - lastGapAck > 150) {
                        lastGapAck = now
                        ack(id)
                    }
                }
            }
            PKT_END -> {
                if (p.size < 5) return
                finishClip(u32(p, 1))
            }
            PKT_INFO -> {
                if (p.size < 5) return
                battery = p[1].toInt() and 0xff
                charging = p[2].toInt() == 1
                pendingOnStick = (p[3].toInt() and 0xff) or ((p[4].toInt() and 0xff) shl 8)
                onChange()
            }
        }
    }

    private fun ack(id: Long) {
        sinceAck = 0
        val part = partials[id] ?: return
        write(cmd(CMD_ACK, id, part.received))
    }

    private fun finishClip(id: Long) {
        val part = partials[id]
        if (part == null || part.received < part.total) {
            if (part != null) ack(id)
            return
        }
        var bytes = part.data.toByteArray()
        if (bytes.size > part.total) bytes = bytes.copyOf(part.total.toInt())
        val clip = ReceivedClip(
            clipId = id,
            adpcm = bytes,
            sampleRate = part.sampleRate,
            recordedAt = if (part.recordedAt > 1_600_000_000L) part.recordedAt * 1000 else null,
        )
        receivingClipId = null
        onChange()
        Thread {
            val saved = try {
                onClip(clip)
            } catch (e: Exception) {
                lastError = "Could not save clip: ${e.message}"
                false
            }
            main.post {
                if (saved) {
                    partials.remove(id)
                    write(cmd(CMD_DONE, id))
                }
                onChange()
            }
        }.start()
    }

    private fun set(s: String) {
        state = s
        onChange()
    }
}
