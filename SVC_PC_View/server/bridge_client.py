import json
import socket
import threading
import time

from broadcaster import broadcaster
from core import socketio
from event_store import store
from normalize import normalize_event

_instance = None


def get():
    """Return the current BridgeClient singleton (or None)."""
    return _instance


def _set(b):
    global _instance
    _instance = b


class BridgeClient:
    """Connects to the Android bridge via TCP (through adb forward)."""

    def __init__(self, host, port):
        self.host = host
        self.port = port
        self.sock = None
        self.running = False
        self.thread = None
        self.connected = False
        self.reconnect_interval = 3
        self._last_stats_emit = 0.0

    def start(self):
        self.running = True
        self.thread = threading.Thread(target=self._run, daemon=True)
        self.thread.start()

    def stop(self):
        self.running = False
        if self.sock:
            try:
                self.sock.close()
            except Exception:
                pass

    def _connect(self):
        while self.running:
            try:
                self.sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
                self.sock.settimeout(5)
                self.sock.connect((self.host, self.port))
                self.sock.settimeout(None)
                self.connected = True
                print(f"[Bridge] Connected to {self.host}:{self.port}")
                socketio.emit("bridge_status", {"connected": True})
                return True
            except Exception as e:
                self.connected = False
                print(f"[Bridge] Connection failed: {e}, retrying in {self.reconnect_interval}s...")
                time.sleep(self.reconnect_interval)
        return False

    def _run(self):
        while self.running:
            if not self._connect():
                break

            buf = b""
            try:
                while self.running:
                    data = self.sock.recv(65536)
                    if not data:
                        break
                    buf += data
                    while b"\n" in buf:
                        line, buf = buf.split(b"\n", 1)
                        line = line.strip()
                        if not line:
                            continue
                        try:
                            event = json.loads(line.decode("utf-8", errors="replace"))
                            event = normalize_event(event)
                            if event is None:
                                continue
                            idx = store.add(event)
                            broadcaster.push(idx, event)
                        except json.JSONDecodeError:
                            pass
            except Exception as e:
                print(f"[Bridge] Disconnected: {e}")

            self.connected = False
            socketio.emit("bridge_status", {"connected": False})
            if self.running:
                print(f"[Bridge] Reconnecting in {self.reconnect_interval}s...")
                time.sleep(self.reconnect_interval)


def start(host, port):
    """Create + start the bridge singleton."""
    b = BridgeClient(host, port)
    _set(b)
    b.start()
    return b


def load_jsonl_file(filepath):
    """Load events from a JSONL file (for offline analysis)."""
    count = 0
    with open(filepath, "r") as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            try:
                event = normalize_event(json.loads(line))
                if event is not None:
                    store.add(event)
                count += 1
            except json.JSONDecodeError:
                pass
    print(f"[File] Loaded {count} events from {filepath}")
    return count
