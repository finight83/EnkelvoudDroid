package com.example.enkelvoudserver

import android.util.Log
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * In-memory ring buffer, mirrors logRingPush()/log_message()/log_warn() on
 * the ESP32 side. 160 lines, ~160 bytes each = 25 KB, negligible.
 */
object LogRing {
    private const val MAX_LINES = 160
    private const val MAX_LINE_LEN = 160
    private const val TAG = "EVD"

    private val lines = ArrayDeque<String>(MAX_LINES)
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Synchronized fun push(msg: String) {
        val stamp = fmt.format(Date())
        val line = "$stamp ${msg.take(MAX_LINE_LEN - 14)}"
        if (lines.size >= MAX_LINES) lines.removeFirst()
        lines.addLast(line)
    }

    @Synchronized fun snapshot(): List<String> = lines.toList()

    @Synchronized fun clear() = lines.clear()

    // Drop-in replacements for android.util.Log so call sites read normally.
    fun i(tag: String, msg: String) { Log.i(tag, msg); push("I/$tag $msg") }
    fun w(tag: String, msg: String) { Log.w(tag, msg); push("W/$tag $msg") }
    fun e(tag: String, msg: String) { Log.e(tag, msg); push("E/$tag $msg") }
    fun e(tag: String, msg: String, t: Throwable) {
        Log.e(tag, msg, t); push("E/$tag $msg: ${t.message ?: t::class.simpleName}")
    }
}