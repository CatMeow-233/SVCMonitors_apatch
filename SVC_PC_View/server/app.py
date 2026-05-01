#!/usr/bin/env python3
"""
SVC Monitor PC Viewer — Backend Server (entrypoint).

Communication chain:
  KPM module -> JSONL file -> Android bridge (TCP) -> ADB forward
  -> This server -> WebSocket -> Browser

Usage:
  pip install -r SVC_PC_View/requirements.txt
  python app.py [--port N] [--bridge-host H --bridge-port P] [--load file.jsonl]
                [--no-bridge] [--app-socket HOST:PORT]
"""

# eventlet.monkey_patch() must run before any module that imports socket/threading.
try:
    import eventlet
    eventlet.monkey_patch()
    _EVENTLET_OK = True
except Exception:
    _EVENTLET_OK = False

import argparse
import socket
import sys
import threading

from broadcaster import broadcaster
from config import DEFAULT_BRIDGE_HOST, DEFAULT_BRIDGE_PORT, DEFAULT_WEB_PORT
from core import app, socketio
from event_store import store

# Import side-effect modules: route / socket handler registration.
import app_socket  # noqa: F401
import bridge_client
import routes  # noqa: F401
import sockets


def _choose_web_port(preferred):
    if preferred == 0:
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.bind(("127.0.0.1", 0))
        p = s.getsockname()[1]
        s.close()
        return p
    for p in range(preferred, preferred + 20):
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        try:
            s.bind(("0.0.0.0", p))
            s.close()
            return p
        except OSError:
            try:
                s.close()
            except Exception:
                pass
    return preferred


def main():
    parser = argparse.ArgumentParser(description="SVC Monitor PC Viewer")
    parser.add_argument("--port", type=int, default=DEFAULT_WEB_PORT,
                        help=f"Web server port (default: {DEFAULT_WEB_PORT})")
    parser.add_argument("--bridge-host", default=DEFAULT_BRIDGE_HOST,
                        help=f"Bridge host (default: {DEFAULT_BRIDGE_HOST})")
    parser.add_argument("--bridge-port", type=int, default=DEFAULT_BRIDGE_PORT,
                        help=f"Bridge port (default: {DEFAULT_BRIDGE_PORT})")
    parser.add_argument("--load", type=str, default=None,
                        help="Load JSONL file for offline analysis")
    parser.add_argument("--no-bridge", action="store_true",
                        help="Don't connect to bridge (offline mode)")
    parser.add_argument("--app-socket", type=str, default=None,
                        help="Connect to Android App ServerSocket, e.g. 127.0.0.1:8080")
    args = parser.parse_args()

    chosen_port = _choose_web_port(args.port)
    if chosen_port != args.port:
        print(f"[web] port {args.port} unavailable, using {chosen_port}")
        args.port = chosen_port

    if args.load:
        bridge_client.load_jsonl_file(args.load)

    if not _EVENTLET_OK:
        print("ERROR: WebSocket-only mode requires eventlet. "
              "Install: pip install -r SVC_PC_View/requirements.txt")
        sys.exit(2)

    if not args.no_bridge:
        bridge_client.start(args.bridge_host, args.bridge_port)

    if args.app_socket:
        threading.Thread(
            target=app_socket.client, args=(args.app_socket,), daemon=True
        ).start()

    broadcaster.start()
    threading.Thread(target=sockets.stats_broadcaster, daemon=True).start()

    print(f"\n{'=' * 50}")
    print(f"  SVC Monitor PC Viewer")
    print(f"  Web UI: http://localhost:{args.port}")
    if not args.no_bridge:
        print(f"  Bridge: {args.bridge_host}:{args.bridge_port}")
    if args.load:
        print(f"  Loaded: {store.stats['total']} events")
    print(f"{'=' * 50}\n")

    socketio.run(app, host="0.0.0.0", port=args.port,
                 debug=False, allow_unsafe_werkzeug=True)


if __name__ == "__main__":
    main()
