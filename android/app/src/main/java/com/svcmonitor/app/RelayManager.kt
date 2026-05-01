package com.svcmonitor.app

import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.io.BufferedOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.ArrayDeque

/**
 * Relays SvcEvents to a PC side via HTTP POST /api/ingest.
 *
 * Ownership of lifecycle (start/stop) and persistent config rests with the caller
 * (usually MainActivity); RelayManager only owns the queue, worker job and HTTP IO.
 */
class RelayManager(
    private val scope: CoroutineScope,
    private val prefs: SharedPreferences,
    private val callChain: (Long) -> String?,
) {
    private val queue = ArrayDeque<StatusParser.SvcEvent>(2048)
    private var job: Job? = null
    private var lastEnqueuedSeq = 0L
    var host: String = "127.0.0.1"
    var port: Int = 5001
    var enabled: Boolean = false
        private set
    var lastError: String = ""
        private set

    val isRunning: Boolean get() = job != null

    fun configure(host: String, port: Int) {
        this.host = host
        this.port = port
    }

    fun start(initialMaxSeq: Long = 0L) {
        if (job != null) return
        enabled = true
        lastEnqueuedSeq = initialMaxSeq
        queue.clear()
        job = scope.launch(Dispatchers.IO) {
            while (enabled) {
                if (queue.isEmpty()) {
                    delay(120)
                    continue
                }

                val batch = ArrayList<StatusParser.SvcEvent>(128)
                while (batch.size < 128 && queue.isNotEmpty()) {
                    batch.add(queue.removeFirst())
                }

                val ok = try {
                    postBatch(batch)
                } catch (_: Exception) {
                    false
                }

                if (!ok) {
                    // Re-queue the batch at the head; keep total size capped at ~5000.
                    for (i in batch.size - 1 downTo 0) {
                        if (queue.size >= 5000) queue.removeFirst()
                        queue.addFirst(batch[i])
                    }
                    delay(600)
                }
            }
        }
    }

    fun stop() {
        enabled = false
        job?.cancel()
        job = null
        queue.clear()
    }

    fun enqueue(events: List<StatusParser.SvcEvent>) {
        if (!enabled) return
        if (events.isEmpty()) return
        val maxSeq = lastEnqueuedSeq
        val newEvents = events.filter { it.seq > maxSeq }.sortedBy { it.seq }
        if (newEvents.isEmpty()) return
        lastEnqueuedSeq = newEvents.last().seq
        for (e in newEvents) {
            if (queue.size >= 5000) queue.removeFirst()
            queue.addLast(e)
        }
    }

    /**
     * Probe the PC side. Automatically tries 5000/5001 fallback when appropriate.
     * Runs blocking HTTP — call from IO dispatcher.
     */
    fun testOnce(): Boolean {
        lastError = ""
        val okStats = getStats()
        if (!okStats && (port == 5000 || port == 5001)) {
            val alt = if (port == 5001) 5000 else 5001
            val old = port
            port = alt
            val okAlt = getStats()
            if (okAlt) {
                prefs.edit().putInt("pc_relay_port", port).apply()
                return postRaw("[]")
            }
            port = old
        }
        if (!okStats) return false
        return postRaw("[]")
    }

    private fun postBatch(events: List<StatusParser.SvcEvent>): Boolean {
        val arr = JSONArray()
        for (e in events) {
            arr.put(eventToJsonObject(e, callChain(e.seq)))
        }
        return postRaw(arr.toString())
    }

    private fun postRaw(body: String): Boolean {
        val h = host.trim().removePrefix("http://").removePrefix("https://")
        if (h.isBlank()) return false
        if (port <= 0 || port > 65535) return false

        var conn: HttpURLConnection? = null
        return try {
            val url = URL("http://$h:$port/api/ingest")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 2500
                readTimeout = 4500
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            BufferedOutputStream(conn!!.outputStream).use { os ->
                os.write(body.toByteArray(Charsets.UTF_8))
                os.flush()
            }
            val code = conn!!.responseCode
            if (code !in 200..299) lastError = "HTTP $code (/api/ingest)"
            code in 200..299
        } catch (_: Exception) {
            lastError = "网络连接失败 (/api/ingest)"
            false
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }

    private fun getStats(): Boolean {
        val h = host.trim().removePrefix("http://").removePrefix("https://")
        if (h.isBlank()) {
            lastError = "Host 为空"
            return false
        }
        if (port <= 0 || port > 65535) {
            lastError = "端口非法"
            return false
        }
        var conn: HttpURLConnection? = null
        return try {
            val url = URL("http://$h:$port/api/stats")
            conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2000
                readTimeout = 3000
            }
            val code = conn!!.responseCode
            if (code !in 200..299) lastError = "HTTP $code (/api/stats)"
            code in 200..299
        } catch (_: Exception) {
            lastError = "网络连接失败 (/api/stats)"
            false
        } finally {
            try { conn?.disconnect() } catch (_: Exception) {}
        }
    }
}
