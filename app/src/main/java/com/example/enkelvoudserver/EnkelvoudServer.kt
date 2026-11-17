// ... imports unchanged, plus:
import android.media.projection.MediaProjection

class EnkelvoudServer(
    private val context: Context,
    private val projection: MediaProjection,
    private val status: (String) -> Unit
) {
    // ... epoch, registry, http, discovery, clockSync, ctrl unchanged ...

    private var audio: AudioCapture? = null
    private var mcast: MulticastSender? = null

    fun start() {
        // ... Wi-Fi / IP setup unchanged ...

        mcast = MulticastSender(context)

        audio = AudioCapture(
            mediaProjection = projection,
            onFrame = { frame ->
                try { mcast?.send(frame) } catch (t: Throwable) {
                    Log.w("EVD", "mcast send: ${t.message}")
                }
            }
        ).also { it.start() }

        // ... ctrl, discovery, clockSync, HTTP binding, 2 s tick loop unchanged ...
    }

    fun stop() {
        // ... unchanged ...
        audio = null; discovery = null; clockSync = null
        ctrl = null; http = null; mcast = null
    }

    // ... intToIp unchanged ...
}