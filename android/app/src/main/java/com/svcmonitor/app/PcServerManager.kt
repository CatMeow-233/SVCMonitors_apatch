package com.svcmonitor.app

import android.content.Context
import com.svcmonitor.app.db.SvcEventDb
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket

/**
 * Hosts a line-oriented TCP server that streams SvcEvents to PC-side viewers.
 *
 * Protocol (line based, UTF-8):
 *   client -> "PING"              server -> "PONG"
 *   client -> "HELLO <lastSeq>"   server -> backfill from DB
 *   client -> "CMD <NAME>"        server -> callbacks.onCommand(NAME); reply "OK"
 *   server push: one JSON per line for each live event batch
 */
class PcServerManager(
    private val appContext: Context,
    private val scope: CoroutineScope,
    private val callChain: (Long) -> String?,
    private val callbacks: Callbacks,
) {
    interface Callbacks {
        /** Called on UI thread. Commands: STOP / CLEAR_EVENTS / CLEAR_HISTORY. */
        fun onCommand(cmd: String)
    }

    var port: Int = 8080
    var backlogLimit: Int = 20000
    var enabled: Boolean = false
        private set

    private var job: Job? = null
    private var serverSocket: ServerSocket? = null
    private val clients = ArrayList<BufferedWriter>(4)

    val isRunning: Boolean get() = job != null

    fun start(port: Int) {
        if (job != null) return
        enabled = true
        this.port = if (port in 1..65535) port else 8080
        job = scope.launch(Dispatchers.IO) {
            var ss: ServerSocket? = null
            try {
                ss = ServerSocket(this@PcServerManager.port)
                ss.reuseAddress = true
                serverSocket = ss
                while (enabled) {
                    val sock = try {
                        ss.accept() ?: break
                    } catch (_: Exception) {
                        break
                    }
                    val w = try {
                        BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
                    } catch (_: Exception) {
                        try { sock.close() } catch (_: Exception) {}
                        continue
                    }
                    synchronized(clients) { clients.add(w) }

                    launch(Dispatchers.IO) {
                        val r = try {
                            BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                        } catch (_: Exception) {
                            null
                        }
                        if (r != null) {
                            try {
                                while (enabled && !sock.isClosed) {
                                    val line = r.readLine() ?: break
                                    when {
                                        line == "PING" -> {
                                            try {
                                                w.write("PONG\n"); w.flush()
                                            } catch (_: Exception) { break }
                                        }
                                        line.startsWith("HELLO") -> {
                                            val seq = line.removePrefix("HELLO").trim().toLongOrNull() ?: 0L
                                            sendBacklog(w, seq)
                                        }
                                        line.startsWith("CMD") -> {
                                            val cmd = line.removePrefix("CMD").trim()
                                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                                callbacks.onCommand(cmd)
                                            }
                                            try { w.write("OK\n"); w.flush() } catch (_: Exception) {}
                                        }
                                    }
                                }
                            } catch (_: Exception) {
                            }
                        }
                        synchronized(clients) { clients.remove(w) }
                        try { sock.close() } catch (_: Exception) {}
                    }
                }
            } finally {
                serverSocket = null
                try { ss?.close() } catch (_: Exception) {}
                synchronized(clients) {
                    for (w in clients) {
                        try { w.close() } catch (_: Exception) {}
                    }
                    clients.clear()
                }
                job = null
            }
        }
    }

    fun stop() {
        enabled = false
        job?.cancel()
        job = null
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        synchronized(clients) {
            for (w in clients) {
                try { w.close() } catch (_: Exception) {}
            }
            clients.clear()
        }
    }

    fun broadcast(events: List<StatusParser.SvcEvent>) {
        if (!enabled) return
        if (events.isEmpty()) return
        val lines = ArrayList<String>(events.size)
        for (e in events) {
            lines.add(eventToJsonLine(e, callChain(e.seq)))
        }
        synchronized(clients) {
            val it = clients.iterator()
            while (it.hasNext()) {
                val w = it.next()
                try {
                    for (ln in lines) w.write(ln)
                    w.flush()
                } catch (_: Exception) {
                    try { w.close() } catch (_: Exception) {}
                    it.remove()
                }
            }
        }
    }

    private suspend fun sendBacklog(w: BufferedWriter, afterSeq: Long) {
        val dao = SvcEventDb.get(appContext).dao()
        try {
            if (afterSeq > 0L) {
                var cursor = afterSeq
                var sent = 0
                while (sent < backlogLimit) {
                    val chunkLimit = minOf(2000, backlogLimit - sent)
                    val chunk = try { dao.afterSeq(cursor, chunkLimit) } catch (_: Exception) { emptyList() }
                    if (chunk.isEmpty()) break
                    for (e in chunk) {
                        w.write(entityToJsonLine(e))
                        cursor = e.seq
                    }
                    w.flush()
                    sent += chunk.size
                    if (chunk.size < chunkLimit) break
                }
            } else {
                val list = try { dao.latest(backlogLimit).asReversed() } catch (_: Exception) { emptyList() }
                if (list.isEmpty()) return
                for (e in list) {
                    w.write(entityToJsonLine(e))
                }
                w.flush()
            }
        } catch (_: Exception) {
        }
    }
}
