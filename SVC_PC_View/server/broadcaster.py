"""
Batches incoming events and flushes them to SocketIO on a fixed window.

Per-event socketio.emit() was the hot path when the KPM pushed events faster
than the browser could render. Batching dramatically reduces both the number
of WebSocket frames and the Vue reactive update cycles on the client.

Flush trigger: whichever comes first — FLUSH_INTERVAL_MS elapsed since the
first pending event, or FLUSH_MAX_BATCH pending items.
"""

import threading
import time

from core import socketio
from event_store import store

FLUSH_INTERVAL_MS = 50       # worst-case added latency
FLUSH_MAX_BATCH = 256        # bytes grow linearly with batch; 256 stays small


class EventBroadcaster:
    def __init__(self):
        self._lock = threading.Lock()
        self._pending = []
        self._thread = None
        self._stop = False
        self._first_ts = 0.0
        self._stats_sig = None

    def start(self):
        if self._thread is not None:
            return
        self._thread = threading.Thread(target=self._run, daemon=True)
        self._thread.start()

    def push(self, idx, event):
        """Queue one (idx, event) pair for the next flush window."""
        with self._lock:
            if not self._pending:
                self._first_ts = time.time()
            self._pending.append({"idx": idx, "event": event})
            full = len(self._pending) >= FLUSH_MAX_BATCH
        if full:
            self._flush()

    def _run(self):
        interval = FLUSH_INTERVAL_MS / 1000.0
        while not self._stop:
            time.sleep(interval)
            with self._lock:
                if not self._pending:
                    continue
                elapsed = time.time() - self._first_ts
            if elapsed >= interval:
                self._flush()

    def _flush(self):
        with self._lock:
            if not self._pending:
                return
            batch = self._pending
            self._pending = []
            self._first_ts = 0.0

        socketio.emit("new_events", {"events": batch})

        # Only emit stats_update if something visible actually changed.
        try:
            s = store.get_global_stats()
            sig = (
                s.get("total_events"),
                s.get("unique_pids"),
                s.get("unique_syscalls"),
                s.get("antidebug_count"),
                s.get("last_time"),
            )
            if sig != self._stats_sig:
                self._stats_sig = sig
                socketio.emit("stats_update", s)
        except Exception:
            pass


broadcaster = EventBroadcaster()
