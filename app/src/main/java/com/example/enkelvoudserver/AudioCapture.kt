package com.example.enkelvoudserver

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.SystemClock
import android.util.Log
import org.concentus.OpusApplication
import org.concentus.OpusEncoder

/**
 * Captures internal audio (Spotify, browser, any media app that permits capture)
 * via MediaProjection + AudioPlaybackCaptureConfiguration, encodes it to Opus,
 * and hands each 20 ms frame to [onFrame].
 *
 * Requires: user-granted MediaProjection consent + RECORD_AUDIO permission.
 * Android 10 / API 29+ only.
 *
 * Spotify/Netflix/DRM players opt out of playback capture and will produce
 * silence. Test with a browser or local media first.
 */
class AudioCapture(
    private val mediaProjection: MediaProjection,
    private val bitrate: Int = Protocol.DEFAULT_BITRATE,
    private val complexity: Int = Protocol.DEFAULT_COMPLEXITY,
    private val onFrame: (AudioFrame) -> Unit
) {
    @Volatile private var running = false
    private var thread: Thread? = null
    private var seq: Int = 0
    private var record: AudioRecord? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread(::captureLoop, "InternalAudioCapture").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        // Give the loop a chance to exit cleanly before releasing the record.
        thread?.join(1500)
        thread = null
        try { record?.stop() } catch (_: Throwable) {}
        try { record?.release() } catch (_: Throwable) {}
        record = null
    }

    @SuppressLint("MissingPermission")
    private fun captureLoop() {
        // Build the playback-capture config. USAGE_MEDIA covers music/video;
        // USAGE_GAME and USAGE_UNKNOWN are added so games and misc players
        // are also captured.
        val captureConfig = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
            .addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
            .build()

        val minBuf = AudioRecord.getMinBufferSize(
            Protocol.SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val bufBytes = maxOf(minBuf, Protocol.FRAME_BYTES_PCM * 4)

        val rec = try {
            AudioRecord.Builder()
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(Protocol.SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(bufBytes)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .build()
        } catch (t: Throwable) {
            Log.e("EVD", "AudioPlaybackCapture AudioRecord build failed: ${t.message}")
            return
        }

        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            Log.e("EVD", "AudioRecord not initialized — capture consent missing?")
            rec.release()
            return
        }
        record = rec

        val enc = OpusEncoder.create(
            Protocol.SAMPLE_RATE, Protocol.CHANNELS, OpusApplication.OPUS_APPLICATION_AUDIO
        )
        enc.bitrate = bitrate
        enc.complexity = complexity

        val pcm = ShortArray(Protocol.FRAME_SAMPLES * Protocol.CHANNELS)
        val out = ByteArray(Protocol.MAX_OPUS_PACKET)

        rec.startRecording()
        try {
            while (running) {
                var total = 0
                while (total < pcm.size && running) {
                    val n = rec.read(pcm, total, pcm.size - total)
                    if (n <= 0) break
                    total += n
                }
                if (total != pcm.size) continue

                val bytes = try {
                    enc.encode(pcm, 0, Protocol.FRAME_SAMPLES, out, 0, out.size)
                } catch (_: Exception) { -1 }
                if (bytes <= 0) continue

                val cap = SystemClock.elapsedRealtime().toInt()
                onFrame(AudioFrame(out.copyOf(bytes), cap, seq++))
            }
        } finally {
            try { rec.stop() } catch (_: Throwable) {}
            rec.release()
            record = null
        }
    }
}