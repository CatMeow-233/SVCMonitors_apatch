import json
import select
import socket
import threading
import time

from broadcaster import broadcaster
from config import LAST_SEQ_PATH
from event_store import store
from normalize import normalize_event

_lock = threading.Lock()
_sock = None
_last_seq = 0
_last_seq_dirty = 0


def load_last_seq():
    try:
        with open(LAST_SEQ_PATH, "r") as f:
            return int((f.read() or "0").strip() or "0")
    except Exception:
        return 0


def save_last_seq(v):
    try:
        with open(LAST_SEQ_PATH, "w") as f:
            f.write(str(int(v)))
    except Exception:
        pass


# Restore persisted seq at import time (same behavior as the original module-level load)
_last_seq = load_last_seq()


def send(cmd):
    """Send a command line to the Android app ServerSocket if connected."""
    with _lock:
        s = _sock
        if not s:
            return False
        try:
            if isinstance(cmd, str):
                cmd = cmd.encode("utf-8")
            s.sendall(cmd + b"\n")
            return True
        except Exception:
            return False


def reset_seq():
    """Reset the persisted last-seq; called when UI clears events."""
    global _last_seq, _last_seq_dirty
    _last_seq = 0
    _last_seq_dirty = 0
    save_last_seq(0)


def client(addr):
    """Worker that connects to the Android app ServerSocket (e.g. 127.0.0.1:8080)."""
    def parse_addr(a):
        if not a:
            return None
        if "://" in a:
            a = a.split("://", 1)[1]
        if ":" not in a:
            return None
        host, port_s = a.rsplit(":", 1)
        try:
            return host, int(port_s)
        except Exception:
            return None

    hp = parse_addr(addr)
    if not hp:
        print(f"[app-socket] invalid addr: {addr}")
        return

    global _sock, _last_seq, _last_seq_dirty
    host, port = hp
    while True:
        s = None
        try:
            s = socket.create_connection((host, port), timeout=5)
            s.settimeout(None)
            s.sendall(b"PING\n")
            buf = b""
            while b"\n" not in buf:
                chunk = s.recv(4096)
                if not chunk:
                    raise RuntimeError("eof")
                buf += chunk
            first, buf = buf.split(b"\n", 1)
            pong = first.decode("utf-8", errors="ignore").strip()
            if pong != "PONG":
                raise RuntimeError(f"bad handshake: {pong!r}")
            print(f"[app-socket] connected {host}:{port}")
            with _lock:
                _sock = s
                last = _last_seq
            s.sendall(f"HELLO {last}\n".encode("utf-8"))

            while True:
                r, _, _ = select.select([s], [], [], 10)
                if not r:
                    try:
                        s.sendall(b"PING\n")
                    except Exception:
                        raise RuntimeError("eof")
                    continue
                data = s.recv(4096)
                if not data:
                    raise RuntimeError("eof")
                buf += data
                if b"\n" not in buf:
                    continue
                parts = buf.split(b"\n")
                buf = parts[-1]
                lines = parts[:-1]
                try:
                    for ln in lines:
                        t = ln.decode("utf-8", errors="ignore").strip()
                        if not t:
                            continue
                        if t in ("PONG", "PING", "OK"):
                            continue
                        raw = json.loads(t)
                        ev = normalize_event(raw)
                        if ev is None:
                            continue
                        seq = ev.get("seq", 0)
                        if isinstance(seq, int) and seq > _last_seq:
                            _last_seq = seq
                            _last_seq_dirty += 1
                            if _last_seq_dirty >= 50:
                                _last_seq_dirty = 0
                                save_last_seq(_last_seq)
                        idx = store.add(ev)
                        broadcaster.push(idx, ev)
                except Exception:
                    pass
        except Exception as e:
            try:
                print(f"[app-socket] disconnected: {e}")
            except Exception:
                pass
            time.sleep(1)
        finally:
            with _lock:
                if _sock is s:
                    _sock = None
            try:
                if s:
                    s.close()
            except Exception:
                pass
