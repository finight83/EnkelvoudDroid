package com.example.enkelvoudserver

import android.os.SystemClock

/** Thread-safe list of clients that have called /api/player/register. */
class NodeRegistry {
    private val map = HashMap<String, RegisteredNode>()

    @Synchronized fun upsert(ip: String, name: String, version: String, proto: Int) {
        map[ip] = RegisteredNode(ip, name, version, proto, SystemClock.elapsedRealtime())
    }

    @Synchronized fun snapshot(): List<RegisteredNode> = map.values.toList()

    @Synchronized fun count(): Int = map.size

    @Synchronized fun evictStale(timeoutMs: Long) {
        val now = SystemClock.elapsedRealtime()
        map.entries.removeIf { now - it.value.lastSeenMs > timeoutMs }
    }
}