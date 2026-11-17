package com.example.enkelvoudserver

/** Wire constants – mirror EVDConfig.h / EVDPProtocolCompat.h on the ESP32. */
object Protocol {
    const val AUDIO_MAGIC      = 0xE1D0
    const val AUDIO_VERSION    = 2
    const val AUDIO_HDR_LEN    = 12           // 2+1+1+4+4
    const val MAX_OPUS_PACKET  = 1024

    const val MULTICAST_GROUP  = "239.255.42.99"
    const val AUDIO_PORT       = 4202
    const val CTRL_PORT        = 4203
    const val DISCOVERY_PORT   = 4201
    const val CLOCK_SYNC_PORT  = 4204

    const val SAMPLE_RATE      = 48000
    const val CHANNELS         = 2
    const val FRAME_SAMPLES    = 960          // 20 ms @ 48 kHz
    const val FRAME_BYTES_PCM  = FRAME_SAMPLES * CHANNELS * 2

    const val DISCOVERY_REQ         = "ENKELVOUDP/1 DISCOVER"
    const val DISCOVERY_REPLY_PREFIX = "ENKELVOUDP/1 SERVER"

    const val SERVER_NAME = "AndroidEnkelvoudServer"
    const val VERSION      = "3.0.0-android"

    // Diagnostics
    const val DEFAULT_BITRATE   = 96000
    const val DEFAULT_COMPLEXITY = 10
    const val DEFAULT_BUFFER_MS = 120
}

data class AudioFrame(
    val opus: ByteArray,
    val capturedMs: Int,
    val seq: Int
)

data class RegisteredNode(
    val ip: String,
    val name: String,
    val version: String,
    val audioProtocol: Int,
    val lastSeenMs: Long
)