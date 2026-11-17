package com.example.enkelvoudserver

import android.content.Context
import android.net.wifi.WifiManager
import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Sends audio frames as UDP multicast with the 12-byte v2 header:
 *   [magic 2B LE][ver 1B][flags 1B][seq 4B LE][captured_ms 4B LE][opus...]
 */
class MulticastSender(context: Context) {
    private val group: InetAddress = InetAddress.getByName(Protocol.MULTICAST_GROUP)
    private val socket = DatagramSocket()
    private val lock = run {
        val wm = context.applicationContext
            .getSystemService(Context.WIFI_SERVICE) as WifiManager
        wm.createMulticastLock("enkelvoud-mc").apply {
            setReferenceCounted(false); acquire()
        }
    }

    fun send(frame: AudioFrame) {
        val total = Protocol.AUDIO_HDR_LEN + frame.opus.size
        val buf = ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
        buf.putShort(Protocol.AUDIO_MAGIC.toShort())
        buf.put(Protocol.AUDIO_VERSION.toByte())
        buf.put(0)                             // flags
        buf.putInt(frame.seq)
        buf.putInt(frame.capturedMs)
        buf.put(frame.opus)
        val bytes = buf.array()
        socket.send(DatagramPacket(bytes, bytes.size, group, Protocol.AUDIO_PORT))
    }

    fun close() {
        try { socket.close() } catch (_: Throwable) {}
        try { lock.release() } catch (_: Throwable) {}
    }
}