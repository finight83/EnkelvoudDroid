package com.example.enkelvoudserver

import android.os.SystemClock
import android.util.Log
import fi.iki.elonen.NanoHTTPD
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress

private const val TAG = "EVD"

/* ─────────────────────────  Discovery (UDP 4201)  ───────────────────── */
class DiscoveryResponder(
    private val serverIp: () -> String,
    private val name: () -> String
) {
    @Volatile private var running = false
    private var thread: Thread? = null
    private var socket: DatagramSocket? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread(::loop, "Discovery").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        try { socket?.close() } catch (_: Throwable) {}
        thread?.join(1000); thread = null
    }

    private fun loop() {
        socket = DatagramSocket(Protocol.DISCOVERY_PORT).apply { broadcast = true }
        val buf = ByteArray(256)
        while (running) {
            try {
                val p = DatagramPacket(buf, buf.size)
                socket!!.receive(p)
                val text = String(buf, 0, p.length)
                if (text.startsWith(Protocol.DISCOVERY_REQ)) {
                    val reply = "${Protocol.DISCOVERY_REPLY_PREFIX} ${name()} ${serverIp()}"
                    val rb = reply.toByteArray()
                    socket!!.send(DatagramPacket(rb, rb.size, p.address, p.port))
                    Log.i(TAG, "DISCOVER from ${p.address} -> replied")
                }
            } catch (t: Throwable) {
                if (!running) break
                Log.w(TAG, "Discovery: ${t.message}")
                Thread.sleep(200)
            }
        }
    }
}

/* ──────────────────────────  Clock sync (UDP 4204)  ──────────────────── */
class ClockSyncServer(private val epoch: Int) {
    @Volatile private var running = false
    private var thread: Thread? = null
    private var socket: DatagramSocket? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread(::loop, "ClockSync").apply { isDaemon = true; start() }
    }

    fun stop() {
        running = false
        try { socket?.close() } catch (_: Throwable) {}
        thread?.join(1000); thread = null
    }

    private fun loop() {
        socket = DatagramSocket(Protocol.CLOCK_SYNC_PORT)
        val buf = ByteArray(512)
        while (running) {
            try {
                val p = DatagramPacket(buf, buf.size)
                socket!!.receive(p)
                val serverRx = SystemClock.elapsedRealtime().toInt()
                val req = JSONObject(String(buf, 0, p.length))
                if (req.optString("type") != "sync_req") continue

                val resp = JSONObject().apply {
                    put("type", "sync_resp")
                    put("clientTxMs", req.optLong("clientTxMs"))
                    put("serverRxMs", serverRx)
                    put("serverTxMs", SystemClock.elapsedRealtime().toInt())
                    put("epoch", epoch)
                    put("protoVersion", Protocol.AUDIO_VERSION)
                }
                val rb = resp.toString().toByteArray()
                socket!!.send(DatagramPacket(rb, rb.size, p.address, p.port))
            } catch (t: Throwable) {
                if (!running) break
                Thread.sleep(100)
            }
        }
    }
}

/* ───────────────────────  HTTP API server (NanoHTTPD)  ───────────────── */
class HttpApiServer(
    port: Int,
    private val registry: NodeRegistry,
    private val epoch: Int,
    private val clockSyncPort: Int,
    private val onPortBound: (Int) -> Unit
) : NanoHTTPD(port) {

    override fun serve(session: IHTTPSession): Response {
        val remote = session.remoteIpAddress ?: "0.0.0.0"
        return when (session.uri) {
            "/api/player/register" -> handleRegister(session, remote)
            "/api/node_stats"      -> handleStats(session)
            "/api/player/ota_result" -> handleOta(session)
            else -> newFixedLengthResponse(
                Response.Status.NOT_FOUND, "text/plain", "not found")
        }
    }

    override fun start(timeout: Int, daemon: Boolean) {
        super.start(timeout, daemon)
        onPortBound(listeningPort)
    }

    private fun readBody(session: IHTTPSession): String {
        return try {
            val f = HashMap<String, String>()
            session.parseBody(f)
            f["postData"] ?: ""
        } catch (_: Throwable) { "" }
    }

    private fun handleRegister(session: IHTTPSession, remoteIp: String): Response {
        val body = readBody(session)
        val obj = try { JSONObject(body) } catch (_: Throwable) { JSONObject() }
        val name = obj.optString("name", "unknown")
        val ver  = obj.optString("version", "unknown")
        val pv   = obj.optInt("audioProtocolVersion", 0)
        registry.upsert(remoteIp, name, ver, pv)
        Log.i(TAG, "REGISTER $name ($ver, proto=$pv) from $remoteIp")

        val resp = JSONObject().apply {
            put("audioProtocolVersion", Protocol.AUDIO_VERSION)
            put("negotiatedAudioProtocolVersion", Protocol.AUDIO_VERSION)
            put("audioCompatible", true)
            put("audioCompatReason", "ok")
            put("epoch", epoch)
            put("clockSyncPort", clockSyncPort)
            put("masterVolume", 1.0)
            put("masterMuted", false)
            put("bufferMs", Protocol.DEFAULT_BUFFER_MS)
            put("mode", "music")
            put("zoneVolume", 1.0)
            put("zoneMuted", false)
            // encoder mirror (matches applyEncoderInfoFromJson on the node)
            put("encBitrate", Protocol.DEFAULT_BITRATE)
            put("encComplexity", Protocol.DEFAULT_COMPLEXITY)
            put("encVbr", false)
            put("encVbrConstraint", false)
            put("encSignal", "music")
            put("encApplication", "audio")
            put("opusSampleRate", 48000)
            put("sourceSampleRate", 48000)
        }
        return newFixedLengthResponse(
            Response.Status.OK, "application/json", resp.toString())
    }

    private fun handleStats(session: IHTTPSession): Response {
        val body = readBody(session)
        Log.i(TAG, "stats: $body")
        return newFixedLengthResponse(Response.Status.OK, "application/json", "{\"ok\":true}")
    }

    private fun handleOta(session: IHTTPSession): Response {
        val body = readBody(session)
        Log.i(TAG, "OTA result: $body")
        return newFixedLengthResponse(Response.Status.OK, "application/json", "{\"ok\":true}")
    }
}

/* ───────────────────────  Control / time_sync sender  ────────────────── */
class ControlSender(
    private val registry: NodeRegistry,
    private val epoch: Int,
    private val clockSyncPort: Int
) {
    private val socket = DatagramSocket()

    /** host_audio_sync — refresh volume/mute/bufferMs on every registered node. */
    fun sendHostAudioSync() {
        val nodes = registry.snapshot()
        if (nodes.isEmpty()) return
        for (n in nodes) {
            val obj = JSONObject().apply {
                put("type", "host_audio_sync")
                put("target", n.ip)
                put("audioProtocolVersion", Protocol.AUDIO_VERSION)
                put("negotiatedAudioProtocolVersion", Protocol.AUDIO_VERSION)
                put("audioCompatible", true)
                put("epoch", epoch)
                put("clockSyncPort", clockSyncPort)
                put("volume", 1.0)
                put("muted", false)
                put("bufferMs", Protocol.DEFAULT_BUFFER_MS)
                put("mode", "music")
                put("zoneVolume", 1.0)
                put("zoneMuted", false)
                put("encBitrate", Protocol.DEFAULT_BITRATE)
                put("encComplexity", Protocol.DEFAULT_COMPLEXITY)
                put("encVbr", false)
                put("encVbrConstraint", false)
                put("encSignal", "music")
                put("encApplication", "audio")
                put("opusSampleRate", 48000)
                put("sourceSampleRate", 48000)
            }
            sendTo(n.ip, obj)
        }
    }

    /** time_sync — every node gets an authoritative clock seed every tick. */
    fun sendTimeSync() {
        val nodes = registry.snapshot()
        if (nodes.isEmpty()) return
        val serverMs = SystemClock.elapsedRealtime().toInt()
        for (n in nodes) {
            val obj = JSONObject().apply {
                put("type", "time_sync")
                put("serverMs", serverMs)
                put("epoch", epoch)
                put("authoritative", true)
            }
            sendTo(n.ip, obj)
        }
    }

    private fun sendTo(ip: String, obj: JSONObject) {
        try {
            val bytes = obj.toString().toByteArray()
            val addr = InetAddress.getByName(ip)
            socket.send(DatagramPacket(bytes, bytes.size, addr, Protocol.CTRL_PORT))
        } catch (t: Throwable) {
            Log.w(TAG, "ctrl send to $ip: ${t.message}")
        }
    }

    fun close() { try { socket.close() } catch (_: Throwable) {} }
}